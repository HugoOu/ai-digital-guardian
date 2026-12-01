package neth.iecal.curbox.guardian.calibration

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.guardian.enforcement.GuardianActionReceiver
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.utils.PermissionUtils

/**
 * Lightweight passive Activity trajectory collector wired into AppBlockerService.
 * Listens to TYPE_WINDOW_STATE_CHANGED (plus IO foreground package hints when HyperOS
 * Launcher skips accessibility window transitions) and posts a visible high-priority
 * 1-tap ESM notification when exiting sessions longer than the configured threshold.
 */
class CalibrationTracker {

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val sessionLock = Any()
    private lateinit var appContext: Context
    private lateinit var store: CalibrationStore
    private val ignoredPackages = mutableSetOf("com.android.systemui")

    private var activePackage: String? = null
    private var activeAppName: String = ""
    private var sessionStartMs: Long = 0L
    private var activeClassName: String = ""
    private var segmentStartMs: Long = 0L
    private var segments = mutableListOf<ActivitySegment>()

    fun setup(context: Context) {
        appContext = context.applicationContext
        store = CalibrationStore(appContext)
        ignoredPackages.add("com.android.systemui")
        (appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.enabledInputMethodList
            ?.forEach { info ->
                info.packageName?.let { ignoredPackages.add(it) }
            }
    }

    fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!this::appContext.isInitialized) return

        val config = CalibrationConfigStore.load(appContext)
        if (!config.enabled) {
            synchronized(sessionLock) {
                if (activePackage != null) {
                    finalizeCurrentSessionLocked(System.currentTimeMillis(), config)
                }
            }
            return
        }

        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg in ignoredPackages) return

        val cls = event.className?.toString()?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val rules = GuardianEnforcementBridge.getActiveConstitution(appContext, now).appRules
        val rule = rules[pkg]

        synchronized(sessionLock) {
            if (rule == null) {
                if (activePackage != null) {
                    finalizeCurrentSessionLocked(now, config)
                }
                return
            }

            if (activePackage != null && activePackage != pkg) {
                finalizeCurrentSessionLocked(now, config)
            }

            if (activePackage == null) {
                activePackage = pkg
                activeAppName = rule.appName
                sessionStartMs = now
                activeClassName = cls
                segmentStartMs = now
                segments = mutableListOf()
                return
            }

            if (cls.isNotEmpty() && cls != activeClassName) {
                closeCurrentSegmentLocked(now)
                activeClassName = cls
                segmentStartMs = now
            }
        }
    }

    /**
     * Called by AppBlocker's IO watchdog when UsageStats reports a foreground package switch
     * (catches Xiaomi HyperOS transitions where Launcher doesn't emit TYPE_WINDOW_STATE_CHANGED).
     */
    fun onForegroundPackageHint(packageName: String?) {
        if (!this::appContext.isInitialized || packageName.isNullOrBlank()) return
        if (packageName in ignoredPackages) return
        val config = CalibrationConfigStore.load(appContext)
        synchronized(sessionLock) {
            val current = activePackage ?: return
            if (packageName != current) {
                finalizeCurrentSessionLocked(System.currentTimeMillis(), config)
            }
        }
    }

    fun onDestroy() {
        if (this::appContext.isInitialized) {
            val config = CalibrationConfigStore.load(appContext)
            synchronized(sessionLock) {
                if (activePackage != null) {
                    finalizeCurrentSessionLocked(System.currentTimeMillis(), config)
                }
            }
        }
        ioScope.cancel()
    }

    private fun closeCurrentSegmentLocked(nowMs: Long) {
        val pkg = activePackage ?: return
        if (segmentStartMs <= 0L || nowMs <= segmentStartMs) return
        val durSec = ((nowMs - segmentStartMs) / 1000L).toInt().coerceAtLeast(1)
        val info = ChineseFeedSurfaceClassifier.classify(pkg, activeClassName)
        segments.add(ActivitySegment(activeClassName, info.surface, info.label, durSec))
    }

    private fun finalizeCurrentSessionLocked(nowMs: Long, config: CalibrationConfig) {
        val pkg = activePackage ?: return
        closeCurrentSegmentLocked(nowMs)

        val totalSec = ((nowMs - sessionStartMs) / 1000L).toInt()
        val capturedAppName = activeAppName
        val capturedStart = sessionStartMs
        val capturedSegments = segments.toList()

        activePackage = null
        activeAppName = ""
        sessionStartMs = 0L
        activeClassName = ""
        segmentStartMs = 0L
        segments = mutableListOf()

        if (totalSec < MIN_RECORD_SEC || capturedSegments.isEmpty()) return

        val session = CalibrationAnalyzer.buildSessionFromSegments(
            packageName = pkg,
            appName = capturedAppName,
            startMs = capturedStart,
            endMs = nowMs,
            rawSegments = capturedSegments,
            source = "realtime"
        )
        Log.d(TAG, "Finalized calibration session pkg=$pkg durationSec=${session.durationSec}")

        ioScope.launch {
            val rowId = store.insertSession(session)
            if (rowId > 0L &&
                config.esmNotifyEnabled &&
                session.durationSec >= config.esmMinSessionSeconds &&
                PermissionUtils.isNotificationPermissionGiven(appContext)
            ) {
                postEsmNotification(appContext, rowId, session)
            }
        }
    }

    companion object {
        private const val TAG = "CalibrationTracker"
        private const val MIN_RECORD_SEC = 5
        const val CHANNEL_ESM = "guardian_calibration_esm_v2"

        fun ensureEsmChannel(context: Context): NotificationManager? {
            val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return null
            val channel = NotificationChannel(
                CHANNEL_ESM,
                "习惯标定 1 秒打标提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "退出受控应用时弹出快捷选择本次使用分类（L0/L1/L2）"
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
            return nm
        }

        fun postEsmNotification(context: Context, sessionId: Long, session: CalibrationSession) {
            val appCtx = context.applicationContext
            val nm = ensureEsmChannel(appCtx) ?: return
            val notifId = 4100 + (sessionId % 500).toInt()

            fun buildAction(label: String, title: String, reqOffset: Int): NotificationCompat.Action {
                val intent = Intent(appCtx, GuardianActionReceiver::class.java).apply {
                    action = GuardianActionReceiver.ACTION_TAG_CALIBRATION
                    putExtra(GuardianActionReceiver.EXTRA_SESSION_ID, sessionId)
                    putExtra(GuardianActionReceiver.EXTRA_ESM_LABEL, label)
                    putExtra(GuardianActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
                }
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    notifId * 10 + reqOffset,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                return NotificationCompat.Action.Builder(0, title, pi).build()
            }

            val durText = CalibrationAnalyzer.formatDurationSec(session.durationSec)
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ESM)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("${session.appName} 刚使用 $durText · 这段算哪类？")
                .setContentText(session.surfaceSummary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(session.surfaceSummary))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .setAutoCancel(true)
                .addAction(buildAction("L0", "✅ L0 必要", 1))
                .addAction(buildAction("L1", "☕ L1 休闲", 2))
                .addAction(buildAction("L2", "🕳️ L2 刷屏", 3))
                .build()

            nm.notify(notifId, notification)
            Log.d(TAG, "Posted ESM notification id=$notifId sessionId=$sessionId app=${session.appName}")
        }

        fun sendTestEsmNotification(context: Context) {
            val appCtx = context.applicationContext
            val nm = ensureEsmChannel(appCtx) ?: return
            val notifId = 4099
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ESM)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("测试：小红书 刚使用 25秒 · 这段算哪类？")
                .setContentText("🌊 小红书首页瀑布流 10秒 → 🔍 小红书搜索 15秒")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .setAutoCancel(true)
                .addAction(0, "✅ L0 必要", PendingIntent.getBroadcast(
                    appCtx, 40991, Intent(GuardianActionReceiver.ACTION_TAG_CALIBRATION),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ))
                .addAction(0, "☕ L1 休闲", PendingIntent.getBroadcast(
                    appCtx, 40992, Intent(GuardianActionReceiver.ACTION_TAG_CALIBRATION),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ))
                .addAction(0, "🕳️ L2 刷屏", PendingIntent.getBroadcast(
                    appCtx, 40993, Intent(GuardianActionReceiver.ACTION_TAG_CALIBRATION),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ))
                .build()
            nm.notify(notifId, notification)
        }
    }
}
