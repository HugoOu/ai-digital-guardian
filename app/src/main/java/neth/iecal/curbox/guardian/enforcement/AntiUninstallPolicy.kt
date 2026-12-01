package neth.iecal.curbox.guardian.enforcement

/**
 * Pure JVM decision policy for [neth.iecal.curbox.blockers.AntiUninstallBlocker].
 * Covers stock AOSP Settings as well as Xiaomi HyperOS/MIUI system UI flows
 * (`com.miui.securitycenter`, `com.miui.packageinstaller`, `com.miui.home`).
 */
object AntiUninstallPolicy {

    const val PKG_SETTINGS = "com.android.settings"
    const val PKG_MIUI_SECURITY = "com.miui.securitycenter"
    const val PKG_MIUI_INSTALLER = "com.miui.packageinstaller"
    const val PKG_GOOGLE_INSTALLER = "com.google.android.packageinstaller"
    const val PKG_AOSP_INSTALLER = "com.android.packageinstaller"
    const val PKG_MIUI_HOME = "com.miui.home"

    private val INSTALLER_PACKAGES = setOf(
        PKG_MIUI_INSTALLER,
        PKG_GOOGLE_INSTALLER,
        PKG_AOSP_INSTALLER
    )

    private val LAUNCHER_PACKAGES = setOf(
        PKG_MIUI_HOME
    )

    private val SETTINGS_DANGEROUS_KEYWORDS = listOf(
        "设备管理",
        "取消激活",
        "停用",
        "无障碍",
        "使用服务",
        "快捷方式",
        "停止",
        "卸载",
        "强行停止",
        "结束运行",
        "清除数据",
        "清除全部数据",
        "device admin",
        "deactivate",
        "accessibility",
        "shortcut",
        "uninstall",
        "force stop",
        "clear data"
    )

    private val SECURITY_DANGEROUS_KEYWORDS = listOf(
        "卸载",
        "强行停止",
        "结束运行",
        "清除数据",
        "清除全部数据",
        "停用",
        "取消激活",
        "设备管理",
        "uninstall",
        "force stop",
        "clear data",
        "deactivate"
    )

    private val LAUNCHER_UNINSTALL_KEYWORDS = listOf(
        "卸载",
        "uninstall"
    )

    private val LAUNCHER_CONFIRM_MARKERS = listOf(
        "确定",
        "删除",
        "所有数据",
        "设备管理",
        "取消激活",
        "取消",
        "清除",
        "确认",
        "停用",
        "应用数据",
        "应用信息",
        "ok",
        "delete",
        "cancel",
        "clear",
        "confirm",
        "app info"
    )

    fun isProtectedPackage(
        packageName: String?,
        defaultLauncherPackage: String? = null
    ): Boolean {
        val pkg = packageName?.trim()?.lowercase() ?: return false
        if (pkg.isEmpty()) return false
        if (pkg == PKG_SETTINGS || pkg == PKG_MIUI_SECURITY || pkg in INSTALLER_PACKAGES || pkg in LAUNCHER_PACKAGES) {
            return true
        }
        val launcher = defaultLauncherPackage?.trim()?.lowercase()
        return !launcher.isNullOrEmpty() && pkg == launcher
    }

    fun shouldBounce(
        packageName: String?,
        className: String?,
        isViewClick: Boolean,
        windowTexts: Collection<String>,
        clickedTexts: Collection<String>,
        appIdentifiers: Set<String>,
        defaultLauncherPackage: String? = null
    ): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        val cls = className?.trim()?.lowercase().orEmpty()

        val normIds = appIdentifiers.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }
        if (normIds.isEmpty()) return false

        val normWindow = windowTexts.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }
        val normClicked = clickedTexts.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }

        fun matchesApp(texts: List<String>): Boolean =
            texts.any { text -> normIds.any { id -> text.contains(id) } }

        fun containsAny(texts: List<String>, keywords: List<String>): Boolean =
            texts.any { text -> keywords.any { kw -> text.contains(kw) } }

        // Case 1: Device Admin activation/deactivation screens (AOSP / HyperOS).
        if (cls.contains("deviceadminadd") || cls.contains("deviceadminsettings")) {
            return matchesApp(normWindow) || normWindow.isEmpty()
        }

        // Case 2: Package installer uninstall screens.
        if (pkg in INSTALLER_PACKAGES) {
            return matchesApp(normWindow) || matchesApp(normClicked)
        }

        // Case 3: System Settings (Accessibility / Device Admin / App Details).
        if (pkg == PKG_SETTINGS) {
            if (isViewClick && matchesApp(normClicked)) {
                return true
            }
            if (matchesApp(normWindow) && containsAny(normWindow, SETTINGS_DANGEROUS_KEYWORDS)) {
                return true
            }
            return false
        }

        // Case 4: Xiaomi Security Center App Info / Uninstaller entry.
        if (pkg == PKG_MIUI_SECURITY) {
            return matchesApp(normWindow) && containsAny(normWindow, SECURITY_DANGEROUS_KEYWORDS)
        }

        // Case 5: Launcher (only bounce inside uninstall confirmation, never on normal home screen).
        val normLauncher = defaultLauncherPackage?.trim()?.lowercase()
        val isLauncher = pkg in LAUNCHER_PACKAGES || (!normLauncher.isNullOrEmpty() && pkg == normLauncher)
        if (isLauncher) {
            if (isViewClick &&
                containsAny(normClicked, LAUNCHER_UNINSTALL_KEYWORDS) &&
                matchesApp(normWindow)
            ) {
                return true
            }
            if (matchesApp(normWindow) &&
                containsAny(normWindow, LAUNCHER_UNINSTALL_KEYWORDS) &&
                containsAny(normWindow, LAUNCHER_CONFIRM_MARKERS)
            ) {
                return true
            }
            return false
        }

        return false
    }
}
