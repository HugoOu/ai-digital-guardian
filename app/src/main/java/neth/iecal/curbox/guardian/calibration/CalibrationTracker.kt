package neth.iecal.curbox.guardian.calibration

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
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
    private val ignoredPackages = DEFAULT_IGNORED_PACKAGES.toMutableSet()

    private var activePackage: String? = null
    private var activeAppName: String = ""
    private var sessionStartMs: Long = 0L
    private var activeClassName: String = ""
    private var segmentStartMs: Long = 0L
    private var segments = mutableListOf<ActivitySegment>()

    fun setup(context: Context) {
        appContext = context.applicationContext
        store = CalibrationStore(appContext)
        ignoredPackages.addAll(DEFAULT_IGNORED_PACKAGES)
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
                if (shouldIgnoreNonTrackedWindow(pkg, cls, event.isFullScreen, ignoredPackages)) {
                    return
                }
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
        if (isSystemUiOrIgnoredPackage(packageName, ignoredPackages)) return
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
            CalibrationFloatingBanner.dismiss(appContext)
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
                session.durationSec >= config.esmMinSessionSeconds
            ) {
                if (config.useFloatingOverlay && Settings.canDrawOverlays(appContext)) {
                    CalibrationFloatingBanner.show(appContext, rowId, session)
                } else if (PermissionUtils.isNotificationPermissionGiven(appContext)) {
                    postEsmNotification(appContext, rowId, session)
                } else if (Settings.canDrawOverlays(appContext)) {
                    CalibrationFloatingBanner.show(appContext, rowId, session)
                }
            }
        }
    }

    companion object {
        private const val TAG = "CalibrationTracker"
        private const val MIN_RECORD_SEC = 5
        const val CHANNEL_ESM = "guardian_calibration_esm_v2"

        internal val DEFAULT_IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "miui.systemui.plugin",
            "android",
            "com.miui.notification",
            "com.miui.freeform",
            "com.xiaomi.xmsf",
            "com.lbe.security.miui",
            "com.miui.audiomonitor",
            "com.xiaomi.mi_connect_service"
        )

        private fun isSystemUiOrIgnoredPackage(packageName: String, ignoredPackages: Set<String>): Boolean {
            return packageName in ignoredPackages ||
                packageName.startsWith("miui.systemui") ||
                packageName.startsWith("com.miui.systemui") ||
                packageName.startsWith("com.android.systemui")
        }

        internal fun shouldIgnoreNonTrackedWindow(
            packageName: String,
            className: String,
            isFullScreen: Boolean,
            ignoredPackages: Set<String> = DEFAULT_IGNORED_PACKAGES
        ): Boolean {
            if (packageName.isBlank()) return true
            if (isSystemUiOrIgnoredPackage(packageName, ignoredPackages)) return true
            val clsLower = className.lowercase()
            if (clsLower.contains("volume") ||
                clsLower.contains("toast") ||
                clsLower.contains("snackbar") ||
                clsLower.contains("popupwindow") ||
                clsLower.contains("inputmethod") ||
                clsLower.contains("statusbar") ||
                clsLower.contains("status_bar") ||
                clsLower.contains("floating")
            ) {
                return true
            }
            // Non-fullscreen overlays (volume panels, floating banners, permission popups) must not
            // finalize an active app session; real app switches are fullscreen or Activity/Launcher transitions.
            if (!isFullScreen && !clsLower.contains("activity") && !clsLower.contains("launcher")) {
                return true
            }
            return false
        }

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
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
            return nm
        }

        private fun buildTagAction(
            appCtx: Context,
            notifId: Int,
            sessionId: Long,
            label: String,
            title: String,
            reqOffset: Int
        ): NotificationCompat.Action {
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

        private fun notifyCompactEsm(
            appCtx: Context,
            notifId: Int,
            sessionId: Long,
            title: String,
            compactText: String
        ): Boolean {
            val nm = ensureEsmChannel(appCtx) ?: return false
            val notification = NotificationCompat.Builder(appCtx, CHANNEL_ESM)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle(title)
                .setContentText(compactText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .addAction(buildTagAction(appCtx, notifId, sessionId, "L0", "必要 L0", 1))
                .addAction(buildTagAction(appCtx, notifId, sessionId, "L1", "休闲 L1", 2))
                .addAction(buildTagAction(appCtx, notifId, sessionId, "L2", "刷屏 L2", 3))
                .build()
            nm.notify(notifId, notification)
            return true
        }

        fun postEsmNotification(context: Context, sessionId: Long, session: CalibrationSession) {
            val appCtx = context.applicationContext
            val notifId = 4100 + (sessionId % 500).toInt()
            val durText = CalibrationAnalyzer.formatDurationSec(session.durationSec)
            val compactText = session.surfaceSummary.trim()
                .let { if (it.length > 26) it.take(25) + "…" else it }
                .ifBlank { "刚退出，这段算哪类？" }
            if (notifyCompactEsm(appCtx, notifId, sessionId, "${session.appName} · $durText", compactText)) {
                Log.d(TAG, "Posted ESM notification id=$notifId sessionId=$sessionId app=${session.appName}")
            }
        }

        fun triggerTestEsmPrompt(context: Context): Boolean {
            val appCtx = context.applicationContext
            val cfg = CalibrationConfigStore.load(appCtx)
            if (cfg.useFloatingOverlay && Settings.canDrawOverlays(appCtx)) {
                CalibrationFloatingBanner.showTest(appCtx)
                return true
            }
            sendTestEsmNotification(appCtx)
            return false
        }

        fun sendTestEsmNotification(context: Context) {
            val appCtx = context.applicationContext
            notifyCompactEsm(
                appCtx = appCtx,
                notifId = 4099,
                sessionId = 0L,
                title = "测试：小红书 · 25秒",
                compactText = "首页瀑布流 10秒 → 搜索 15秒"
            )
        }
    }
}
