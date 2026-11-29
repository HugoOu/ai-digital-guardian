package neth.iecal.curbox.guardian.focus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import neth.iecal.curbox.R
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.utils.DndHelper
import neth.iecal.curbox.utils.FocusModeSoundPlayer
import neth.iecal.curbox.utils.getCurrentKeyboardPackageName
import neth.iecal.curbox.utils.getDefaultLauncherPackageName

data class ActiveFocusSession(
    val startedAtMs: Long,
    val endsAtMs: Long,
    val durationMinutes: Int,
    val enableDnd: Boolean,
    val allowWechat: Boolean
)

/**
 * Pure JVM-testable evaluator for minimalist Guardian Focus Mode sessions.
 */
object FocusSessionEvaluator {

    val SYSTEM_ESSENTIAL_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.incallui",
        "com.android.phone",
        "com.android.contacts",
        "com.android.camera",
        "com.android.settings",
        "com.miui.securitycenter",
        "com.xiaomi.misettings",
        "com.android.permissioncontroller",
        "com.android.dialer"
    )

    const val PKG_WECHAT = "com.tencent.mm"

    fun isWhitelisted(
        packageName: String,
        guardianPackage: String,
        defaultLauncher: String?,
        currentIme: String?,
        allowWechat: Boolean
    ): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == guardianPackage) return true
        if (defaultLauncher != null && packageName == defaultLauncher) return true
        if (currentIme != null && packageName == currentIme) return true
        if (packageName in SYSTEM_ESSENTIAL_PACKAGES) return true
        if (allowWechat && packageName == PKG_WECHAT) return true
        return false
    }

    fun shouldBlock(
        session: ActiveFocusSession?,
        packageName: String,
        nowMs: Long,
        guardianPackage: String,
        defaultLauncher: String?,
        currentIme: String?
    ): Boolean {
        if (session == null || nowMs >= session.endsAtMs) return false
        return !isWhitelisted(
            packageName = packageName,
            guardianPackage = guardianPackage,
            defaultLauncher = defaultLauncher,
            currentIme = currentIme,
            allowWechat = session.allowWechat
        )
    }
}

object GuardianFocusManager {

    private const val PREFS_NAME = "guardian_focus_prefs"
    private const val KEY_SESSION_JSON = "active_focus_session"
    private const val CHANNEL_FOCUS_ALERTS = "guardian_focus_alerts"
    private const val NOTIF_ID_FOCUS_COMPLETE = 3005

    private val gson = Gson()
    @Volatile private var loaded = false
    @Volatile private var cachedSession: ActiveFocusSession? = null
    @Volatile private var lastCompletedStartMs: Long = -1L

    fun getActiveSession(context: Context, nowMs: Long = System.currentTimeMillis()): ActiveFocusSession? {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val cur = cachedSession ?: return null
        if (nowMs >= cur.endsAtMs) {
            return null
        }
        return cur
    }

    fun startFocus(
        context: Context,
        durationMinutes: Int,
        enableDnd: Boolean,
        allowWechat: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveFocusSession {
        val appCtx = context.applicationContext
        val safeMinutes = durationMinutes.coerceIn(1, 240)
        val session = ActiveFocusSession(
            startedAtMs = nowMs,
            endsAtMs = nowMs + safeMinutes * 60_000L,
            durationMinutes = safeMinutes,
            enableDnd = enableDnd,
            allowWechat = allowWechat
        )
        synchronized(this) {
            cachedSession = session
            loaded = true
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SESSION_JSON, gson.toJson(session))
                .apply()
        }
        if (enableDnd) {
            runCatching { DndHelper.applyDndState(appCtx, true) }
        }
        broadcastRefresh(appCtx)
        return session
    }

    fun stopFocusEarly(context: Context) {
        val appCtx = context.applicationContext
        val previous: ActiveFocusSession?
        synchronized(this) {
            ensureLoaded(appCtx)
            previous = cachedSession
            cachedSession = null
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SESSION_JSON)
                .apply()
        }
        if (previous?.enableDnd == true) {
            runCatching { DndHelper.applyDndState(appCtx, false) }
        }
        broadcastRefresh(appCtx)
    }

    /**
     * Completes an expired focus session once, restoring DND and alerting via sound + vibration + notification.
     */
    fun completeFocusNaturally(
        context: Context,
        soundPlayer: FocusModeSoundPlayer?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val appCtx = context.applicationContext
        val finished: ActiveFocusSession?
        synchronized(this) {
            ensureLoaded(appCtx)
            val cur = cachedSession ?: return false
            if (nowMs < cur.endsAtMs) return false
            if (lastCompletedStartMs == cur.startedAtMs) return false
            lastCompletedStartMs = cur.startedAtMs
            finished = cur
            cachedSession = null
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SESSION_JSON)
                .apply()
        }

        if (finished?.enableDnd == true) {
            runCatching { DndHelper.applyDndState(appCtx, false) }
        }
        runCatching { soundPlayer?.play(FocusModeSoundPlayer.Effect.FOCUS_COMPLETE) }
        vibrateTwice(appCtx)
        postCompleteNotification(appCtx, finished?.durationMinutes ?: 0)
        broadcastRefresh(appCtx)
        return true
    }

    fun shouldBlock(
        context: Context,
        packageName: String,
        nowMs: Long = System.currentTimeMillis()
    ): ActiveFocusSession? {
        val session = getActiveSession(context, nowMs) ?: return null
        val launcher = getDefaultLauncherPackageName(context.packageManager)
        val ime = getCurrentKeyboardPackageName(context)
        val blocked = FocusSessionEvaluator.shouldBlock(
            session = session,
            packageName = packageName,
            nowMs = nowMs,
            guardianPackage = context.packageName,
            defaultLauncher = launcher,
            currentIme = ime
        )
        return if (blocked) session else null
    }

    private fun vibrateTwice(context: Context) {
        runCatching {
            val pattern = longArrayOf(0, 350, 150, 350)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            }
        }
    }

    private fun postCompleteNotification(context: Context, minutes: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_FOCUS_ALERTS,
            "专注结束提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Guardian 专注计时结束响铃与横幅提醒"
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
        val body = "本次 $minutes 分钟专注已顺利完成，已恢复所有应用正常访问。"
        val notif = NotificationCompat.Builder(context, CHANNEL_FOCUS_ALERTS)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle("🎉 专注时段已完成")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_ID_FOCUS_COMPLETE, notif) }
    }

    private fun broadcastRefresh(context: Context) {
        val intent = Intent(GuardianEnforcementBridge.ACTION_GUARDIAN_REFRESH).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SESSION_JSON, null)
            if (!raw.isNullOrBlank()) {
                runCatching {
                    cachedSession = gson.fromJson(raw, ActiveFocusSession::class.java)
                }
            }
            loaded = true
        }
    }
}
