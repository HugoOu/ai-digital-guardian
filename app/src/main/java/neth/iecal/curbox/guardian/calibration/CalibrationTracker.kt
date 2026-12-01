package neth.iecal.curbox.guardian.calibration

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
 * Only listens to TYPE_WINDOW_STATE_CHANGED (O(1) memory, zero view-hierarchy traversal) and
 * sends a quiet 1-tap ESM notification when exiting sessions longer than the configured threshold.
 */
class CalibrationTracker {

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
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
            if (activePackage != null) {
                finalizeCurrentSession(System.currentTimeMillis(), config)
            }
            return
        }

        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg in ignoredPackages) return

        val cls = event.className?.toString()?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val rules = GuardianEnforcementBridge.getActiveConstitution(appContext, now).appRules
        val rule = rules[pkg]

        if (rule == null) {
            if (activePackage != null) {
                finalizeCurrentSession(now, config)
            }
            return
        }

        if (activePackage != null && activePackage != pkg) {
            finalizeCurrentSession(now, config)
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
            closeCurrentSegment(now)
            activeClassName = cls
            segmentStartMs = now
        }
    }

    fun onDestroy() {
        if (this::appContext.isInitialized && activePackage != null) {
            val config = CalibrationConfigStore.load(appContext)
            finalizeCurrentSession(System.currentTimeMillis(), config)
        }
        ioScope.cancel()
    }

    private fun closeCurrentSegment(nowMs: Long) {
        val pkg = activePackage ?: return
        if (segmentStartMs <= 0L || nowMs <= segmentStartMs) return
        val durSec = ((nowMs - segmentStartMs) / 1000L).toInt().coerceAtLeast(1)
        val info = ChineseFeedSurfaceClassifier.classify(pkg, activeClassName)
        segments.add(ActivitySegment(activeClassName, info.surface, info.label, durSec))
    }

    private fun finalizeCurrentSession(nowMs: Long, config: CalibrationConfig) {
        val pkg = activePackage ?: return
        closeCurrentSegment(nowMs)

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

        if (totalSec < 10 || capturedSegments.isEmpty()) return

        val session = CalibrationAnalyzer.buildSessionFromSegments(
            packageName = pkg,
            appName = capturedAppName,
            startMs = capturedStart,
            endMs = nowMs,
            rawSegments = capturedSegments,
            source = "realtime"
        )

        ioScope.launch {
            val rowId = store.insertSession(session)
            if (rowId > 0L &&
                config.esmNotifyEnabled &&
                session.durationSec >= config.esmMinSessionSeconds &&
                PermissionUtils.isNotificationPermissionGiven(appContext)
            ) {
                postEsmNotification(rowId, session)
            }
        }
    }

    private fun postEsmNotification(sessionId: Long, session: CalibrationSession) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ESM,
            "习惯标定 1 秒打标提醒",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "退出受控应用时轻提示选择本次使用分类（L0/L1/L2）"
        }
        nm.createNotificationChannel(channel)

        val notifId = 4100 + (sessionId % 500).toInt()

        fun buildAction(label: String, title: String, reqOffset: Int): NotificationCompat.Action {
            val intent = Intent(appContext, GuardianActionReceiver::class.java).apply {
                action = GuardianActionReceiver.ACTION_TAG_CALIBRATION
                putExtra(GuardianActionReceiver.EXTRA_SESSION_ID, sessionId)
                putExtra(GuardianActionReceiver.EXTRA_ESM_LABEL, label)
                putExtra(GuardianActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
            }
            val pi = PendingIntent.getBroadcast(
                appContext,
                notifId * 10 + reqOffset,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Action.Builder(0, title, pi).build()
        }

        val durText = CalibrationAnalyzer.formatDurationSec(session.durationSec)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ESM)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle("${session.appName} 刚使用 $durText · 这段算哪类？")
            .setContentText(session.surfaceSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(session.surfaceSummary))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .addAction(buildAction("L0", "✅ L0 必要", 1))
            .addAction(buildAction("L1", "☕ L1 休闲", 2))
            .addAction(buildAction("L2", "🕳️ L2 刷屏", 3))
            .build()

        nm.notify(notifId, notification)
    }

    companion object {
        private const val CHANNEL_ESM = "guardian_calibration_esm"
    }
}
