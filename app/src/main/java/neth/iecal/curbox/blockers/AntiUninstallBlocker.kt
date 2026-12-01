package neth.iecal.curbox.blockers

import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AntiUninstallConfig
import neth.iecal.curbox.guardian.enforcement.AntiUninstallPolicy
import neth.iecal.curbox.guardian.enforcement.GuardianShieldOverlay
import neth.iecal.curbox.services.AppBlockerService
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.utils.AntiUninstallManager
import neth.iecal.curbox.utils.ServiceProtectionManager
import neth.iecal.curbox.utils.getDefaultLauncherPackageName

/**
 * Keeps AI Digital Guardian installed and running by bouncing the user away from screens that
 * would deactivate Device Admin, disable Accessibility, force-stop/clear data, or uninstall the
 * app on stock AOSP and Xiaomi HyperOS (`com.miui.securitycenter`, `com.miui.packageinstaller`,
 * `com.miui.home`).
 */
class AntiUninstallBlocker : BaseBlocker() {

    private companion object {
        const val SCREEN_SCAN_INTERVAL_MS = 250L
        const val BOUNCE_DEBOUNCE_MS = 300L
        const val MAX_COLLECTED_NODES = 350
    }

    @Volatile
    private var config: AntiUninstallConfig = AntiUninstallConfig()
    private var lastScreenScan = 0L
    private var lastBounceUptimeMs = 0L
    private lateinit var service: AppBlockerService
    private var settingsJob: Job? = null
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var defaultLauncherPackage: String? = null

    @Volatile
    private var cachedIdentifiers: Set<String> = setOf(
        "AI Digital Guardian",
        "AI Digital Guardian 拦截守护",
        "Curbox"
    )

    fun setupBlocker(service: BaseBlockingService) {
        if (service !is AppBlockerService) return
        this.service = service
        defaultLauncherPackage = getDefaultLauncherPackageName(service.packageManager)
        cachedIdentifiers = buildAppIdentifiers(service)
        settingsJob?.cancel()
        settingsJob = CoroutineScope(Dispatchers.IO).launch {
            service.dataStoreManager.settings.collectLatest { config = it.antiUninstallConfig2 }
        }
    }

    fun onDestroy() {
        settingsJob?.cancel()
        handler.removeCallbacksAndMessages(null)
    }

    fun doAntiUninstallCheck(event: AccessibilityEvent?) {
        event ?: return
        val current = config
        if (!current.isEnabled) return

        // A finished timed or cooldown unlock lifts protection for good.
        if (AntiUninstallManager.isUnlockComplete(current)) {
            finishUnlock()
            return
        }

        val eventType = event.eventType
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()
        val onDeviceAdmin = cls?.contains("DeviceAdmin", ignoreCase = true) == true
        if (!onDeviceAdmin && !AntiUninstallPolicy.isProtectedPackage(pkg, defaultLauncherPackage)) {
            return
        }

        if (!AntiUninstallManager.isAdminActive(service)) return

        val isViewClick = eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (!isViewClick && eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val now = SystemClock.uptimeMillis()
            if (now - lastScreenScan < SCREEN_SCAN_INTERVAL_MS) return
            lastScreenScan = now
        }

        val clickedTexts = if (isViewClick) collectClickedTexts(event) else emptyList()
        val windowTexts = collectWindowTexts()

        if (AntiUninstallPolicy.shouldBounce(
                packageName = pkg,
                className = cls,
                isViewClick = isViewClick,
                windowTexts = windowTexts,
                clickedTexts = clickedTexts,
                appIdentifiers = cachedIdentifiers,
                defaultLauncherPackage = defaultLauncherPackage
            )
        ) {
            bounce()
        }
    }

    private fun bounce() {
        val now = SystemClock.uptimeMillis()
        if (now - lastBounceUptimeMs < BOUNCE_DEBOUNCE_MS) return
        lastBounceUptimeMs = now

        GuardianShieldOverlay.show(
            service,
            "AI Digital Guardian",
            title = "🛡️ 防卸载保护生效中",
            subtitlePrefix = "已阻止关闭权限或卸载"
        )
        service.pressHome()
        handler.postDelayed({
            if (config.isEnabled) {
                service.pressHome()
            }
        }, 180L)
    }

    private fun collectClickedTexts(event: AccessibilityEvent): List<String> {
        val texts = mutableListOf<String>()
        event.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { texts.add(it) }
        event.text.forEach { cs ->
            cs?.toString()?.takeIf { it.isNotBlank() }?.let { texts.add(it) }
        }
        val source = runCatching { event.source }.getOrNull() ?: return texts
        try {
            collectNodeTextsBounded(source, maxNodes = 25, out = texts, recycleRoot = true)
        } catch (_: Exception) {
            recycleSafely(source)
        }
        return texts
    }

    private fun collectWindowTexts(): List<String> {
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return emptyList()
        val texts = mutableListOf<String>()
        collectNodeTextsBounded(root, maxNodes = MAX_COLLECTED_NODES, out = texts, recycleRoot = true)
        return texts
    }

    private fun collectNodeTextsBounded(
        root: AccessibilityNodeInfo,
        maxNodes: Int,
        out: MutableList<String>,
        recycleRoot: Boolean
    ) {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < maxNodes) {
            val node = stack.removeLast()
            visited++
            val shouldRecycle = node !== root || recycleRoot
            try {
                node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
                node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
                val count = node.childCount
                for (i in 0 until count) {
                    if (visited + stack.size >= maxNodes) break
                    node.getChild(i)?.let { child -> stack.addLast(child) }
                }
            } finally {
                if (shouldRecycle) {
                    recycleSafely(node)
                }
            }
        }
        while (stack.isNotEmpty()) {
            val leftover = stack.removeLast()
            if (leftover !== root || recycleRoot) {
                recycleSafely(leftover)
            }
        }
    }

    private fun recycleSafely(node: AccessibilityNodeInfo?) {
        if (node == null) return
        @Suppress("DEPRECATION")
        runCatching { node.recycle() }
    }

    private fun buildAppIdentifiers(service: AppBlockerService): Set<String> {
        val ids = linkedSetOf(
            "AI Digital Guardian",
            "AI Digital Guardian 拦截守护",
            "Curbox",
            service.packageName,
            accessibilityServiceLabel()
        )
        runCatching { service.getString(R.string.app_name) }.getOrNull()?.let { ids.add(it) }
        return ids.filter { it.isNotBlank() }.toSet()
    }

    private fun accessibilityServiceLabel(): String {
        return try {
            val component = ComponentName(service, AppBlockerService::class.java)
            service.packageManager.getServiceInfo(component, 0)
                .loadLabel(service.packageManager)
                .toString()
        } catch (_: Exception) {
            "AI Digital Guardian 拦截守护"
        }
    }

    private fun finishUnlock() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                service.dataStoreManager.updateAntiUninstallConfig {
                    it.copy(isEnabled = false, unlockRequestedAtMs = 0L)
                }
                ServiceProtectionManager.removeDeviceAdmin(service)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                CrashLogger(service).logNonFatalError(e)
            }
        }
    }
}
