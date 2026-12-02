package neth.iecal.curbox.guardian.enforcement

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import neth.iecal.curbox.R
import neth.iecal.curbox.guardian.audit.GuardianEvent
import neth.iecal.curbox.guardian.audit.GuardianEventStore
import neth.iecal.curbox.guardian.llm.ParsedIntent
import neth.iecal.curbox.guardian.policy.AppPolicyRule
import neth.iecal.curbox.guardian.policy.ConstitutionRepository
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.PolicyDecision
import neth.iecal.curbox.guardian.policy.PolicyEngine
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ActiveGrant(
    val packageName: String,
    val appName: String,
    val grantedAtMs: Long,
    val expiresAtMs: Long,
    val grantedMinutes: Int,
    val intent: String,
    val taskSummary: String
)

sealed interface InterceptDecision {
    object Allow : InterceptDecision
    data class AllowWithGrant(val grant: ActiveGrant) : InterceptDecision
    data class Block(val rule: AppPolicyRule, val insideSleep: Boolean) : InterceptDecision
}

/**
 * Single-process bridge between AI Digital Guardian policies/grants and Curbox AppBlockerService.
 * Uses in-memory cache + SharedPreferences persistence for O(1) accessibility-thread checks.
 */
object GuardianEnforcementBridge {

    const val ACTION_GUARDIAN_REFRESH = "com.guardian.app.GUARDIAN_REFRESH"
    private const val PREFS_GRANTS = "guardian_active_grants"
    private const val KEY_GRANTS_JSON = "grants_map"
    private const val ALERT_CHANNEL_ID = "guardian_alerts"

    private val gson = Gson()
    private val policyEngine = PolicyEngine()
    private val activeGrants = ConcurrentHashMap<String, ActiveGrant>()
    @Volatile private var grantsLoaded = false

    @Volatile private var cachedConstitution: DigitalConstitution? = null
    @Volatile private var cachedActiveFileMod: Long = -1L
    @Volatile private var cachedPendingEffectiveAt: Long = Long.MAX_VALUE
    private val cacheLock = Any()

    fun invalidateConstitutionCache(context: Context? = null) {
        synchronized(cacheLock) {
            cachedConstitution = null
            cachedActiveFileMod = -1L
            cachedPendingEffectiveAt = Long.MAX_VALUE
        }
        context?.let { broadcastRefresh(it) }
    }

    fun getActiveConstitution(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): DigitalConstitution {
        val appCtx = context.applicationContext
        val activeFile = File(appCtx.filesDir, "constitution.json")
        val fileMod = activeFile.lastModified()

        cachedConstitution?.let { cached ->
            if (fileMod == cachedActiveFileMod && nowMs < cachedPendingEffectiveAt) {
                return cached
            }
        }

        synchronized(cacheLock) {
            val repo = ConstitutionRepository(appCtx)
            val loaded = repo.loadActive(nowMs)
            val pending = repo.getPending()
            cachedConstitution = loaded
            cachedActiveFileMod = activeFile.lastModified()
            cachedPendingEffectiveAt = pending?.effectiveAtMs ?: Long.MAX_VALUE
            return loaded
        }
    }

    internal fun evaluateCalibrationBypass(
        constitution: DigitalConstitution,
        insideSleep: Boolean,
        nowMs: Long
    ): Boolean {
        if (!constitution.calibrationPeriod.isActiveAt(nowMs)) return false
        if (insideSleep && constitution.calibrationPeriod.enforceSleepProtection) return false
        return true
    }

    fun shouldIntercept(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
    ): InterceptDecision {
        val constitution = getActiveConstitution(context, nowMs)
        if (!policyEngine.shouldGuardNow(packageName, constitution, nowMs)) {
            return InterceptDecision.Allow
        }

        val rule = constitution.appRules[packageName] ?: return InterceptDecision.Allow
        val insideSleep = policyEngine.isInsideSleepWindow(constitution.sleepProtection, nowMs)

        if (evaluateCalibrationBypass(constitution, insideSleep, nowMs)) {
            return InterceptDecision.Allow
        }

        // Sleep hard lock immediately invalidates any daytime temporary grant.
        if (insideSleep && !constitution.sleepProtection.allowTempUnlock) {
            removeExpiredGrant(context, packageName)
            return InterceptDecision.Block(rule, insideSleep = true)
        }

        val active = getActiveGrant(context, packageName, nowMs)
        if (active != null) {
            return InterceptDecision.AllowWithGrant(active)
        }
        return InterceptDecision.Block(rule, insideSleep = insideSleep)
    }

    fun activateGrant(
        context: Context,
        decision: PolicyDecision,
        parsedIntent: ParsedIntent,
        packageName: String,
        appName: String,
        userReason: String,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveGrant {
        require(decision.approved && decision.grantedMinutes > 0) {
            "Cannot activate unapproved or zero-minute grant"
        }
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val grant = ActiveGrant(
            packageName = packageName,
            appName = appName,
            grantedAtMs = nowMs,
            expiresAtMs = nowMs + decision.grantedMinutes * 60_000L,
            grantedMinutes = decision.grantedMinutes,
            intent = parsedIntent.intent,
            taskSummary = parsedIntent.taskSummary
        )
        activeGrants[packageName] = grant
        persistGrants(appCtx)

        GuardianEventStore(appCtx).insert(
            GuardianEvent(
                eventType = "guardian.access.granted",
                timestampMs = nowMs,
                packageName = packageName,
                conditionId = packageName,
                userReason = userReason,
                intent = parsedIntent.intent,
                taskSummary = parsedIntent.taskSummary,
                parserMode = parsedIntent.parserMode,
                policyRuleHit = decision.ruleHit,
                approved = true,
                grantedMinutes = decision.grantedMinutes
            )
        )
        broadcastRefresh(appCtx)
        return grant
    }

    fun recordDeniedEvent(
        context: Context,
        packageName: String,
        userReason: String,
        parsedIntent: ParsedIntent,
        decision: PolicyDecision,
        nowMs: Long = System.currentTimeMillis()
    ) {
        GuardianEventStore(context.applicationContext).insert(
            GuardianEvent(
                eventType = "guardian.access.denied",
                timestampMs = nowMs,
                packageName = packageName,
                conditionId = packageName,
                userReason = userReason,
                intent = parsedIntent.intent,
                taskSummary = parsedIntent.taskSummary,
                parserMode = parsedIntent.parserMode,
                policyRuleHit = decision.ruleHit,
                approved = false,
                grantedMinutes = 0
            )
        )
    }

    fun revokeGrant(context: Context, packageName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val removed = activeGrants.remove(packageName) ?: return false
        persistGrants(appCtx)
        GuardianEventStore(appCtx).insert(
            GuardianEvent(
                eventType = "guardian.session.revoked",
                timestampMs = nowMs,
                packageName = packageName,
                conditionId = packageName,
                userReason = "用户手动提前锁定",
                intent = removed.intent,
                taskSummary = removed.taskSummary,
                parserMode = "manual",
                policyRuleHit = "MANUAL_REVOKE",
                approved = false,
                grantedMinutes = 0
            )
        )
        broadcastRefresh(appCtx)
        return true
    }

    fun removeExpiredGrant(context: Context, packageName: String): ActiveGrant? {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val removed = activeGrants.remove(packageName) ?: return null
        persistGrants(appCtx)
        return removed
    }

    fun getActiveGrant(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveGrant? {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val grant = activeGrants[packageName] ?: return null
        if (grant.expiresAtMs <= nowMs) {
            activeGrants.remove(packageName)
            persistGrants(appCtx)
            return null
        }
        return grant
    }

    fun getAllActiveGrants(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): List<ActiveGrant> {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        var modified = false
        val list = mutableListOf<ActiveGrant>()
        val iter = activeGrants.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.expiresAtMs <= nowMs) {
                iter.remove()
                modified = true
            } else {
                list.add(entry.value)
            }
        }
        if (modified) persistGrants(appCtx)
        return list.sortedBy { it.expiresAtMs }
    }

    fun postAlertNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String
    ) {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            ALERT_CHANNEL_ID,
            "Guardian 守卫提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "临时放行即将到期或已恢复锁定提醒"
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)

        val notif = NotificationCompat.Builder(appCtx, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(notificationId, notif) }
    }

    fun broadcastRefresh(context: Context) {
        val intent = Intent(ACTION_GUARDIAN_REFRESH).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    private fun ensureLoaded(context: Context) {
        if (grantsLoaded) return
        synchronized(this) {
            if (grantsLoaded) return
            val prefs = context.getSharedPreferences(PREFS_GRANTS, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_GRANTS_JSON, null)
            if (!raw.isNullOrBlank()) {
                runCatching {
                    val obj = JsonParser.parseString(raw).asJsonObject
                    val now = System.currentTimeMillis()
                    for (entry in obj.entrySet()) {
                        val g = gson.fromJson(entry.value, ActiveGrant::class.java)
                        if (g != null && g.expiresAtMs > now) {
                            activeGrants[entry.key] = g
                        }
                    }
                }
            }
            grantsLoaded = true
        }
    }

    private fun persistGrants(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_GRANTS, Context.MODE_PRIVATE)
        val root = JsonObject()
        activeGrants.forEach { (pkg, grant) ->
            root.add(pkg, gson.toJsonTree(grant))
        }
        prefs.edit().putString(KEY_GRANTS_JSON, gson.toJson(root)).apply()
    }
}
