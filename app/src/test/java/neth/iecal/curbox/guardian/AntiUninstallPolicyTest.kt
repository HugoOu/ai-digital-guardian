package neth.iecal.curbox.guardian

import neth.iecal.curbox.guardian.enforcement.AntiUninstallPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AntiUninstallPolicyTest {

    private val identifiers = setOf(
        "AI Digital Guardian",
        "AI Digital Guardian 拦截守护",
        "com.guardian.app",
        "Curbox"
    )

    @Test
    fun bouncesOnDeviceAdminDeactivateScreenForGuardian() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
                isViewClick = false,
                windowTexts = listOf("设备管理应用", "AI Digital Guardian", "取消激活此设备管理应用"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun bouncesOnEmptyDeviceAdminTransitionScreen() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
                isViewClick = false,
                windowTexts = emptyList(),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun bouncesOnChineseAccessibilityServiceDetailAndRowClick() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "com.android.settings.accessibility.MiuiAccessibilitySettingsActivity",
                isViewClick = false,
                windowTexts = listOf("无障碍", "AI Digital Guardian 拦截守护", "使用服务"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )

        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "android.widget.LinearLayout",
                isViewClick = true,
                windowTexts = listOf("已下载的应用"),
                clickedTexts = listOf("AI Digital Guardian 拦截守护", "开启"),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun bouncesOnMiuiPackageInstallerForGuardian() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_INSTALLER,
                className = "com.android.packageinstaller.UninstallStart",
                isViewClick = false,
                windowTexts = listOf("是否卸载此应用？", "AI Digital Guardian", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun allowsPermissionScreensAndBouncesOnlyOnDangerousMiuiSecurityActions() {
        // Viewing Guardian's App Info screen (to change battery, permissions, notifications) must NOT bounce
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_SECURITY,
                className = "com.miui.appmanager.ApplicationsDetailsActivity",
                isViewClick = false,
                windowTexts = listOf("应用信息", "AI Digital Guardian", "权限管理", "通知管理", "电量消耗", "强行停止", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )

        // Clicking Uninstall / Force Stop inside Guardian's App Info MUST bounce
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_SECURITY,
                className = "android.widget.TextView",
                isViewClick = true,
                windowTexts = listOf("应用信息", "AI Digital Guardian", "权限管理", "通知管理", "电量消耗"),
                clickedTexts = listOf("卸载"),
                appIdentifiers = identifiers
            )
        )

        // Uninstall confirmation dialog in MIUI Security Center MUST bounce
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_SECURITY,
                className = "miuix.appcompat.app.AlertDialog",
                isViewClick = false,
                windowTexts = listOf("是否卸载 AI Digital Guardian？", "确定", "取消", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun allowsUsageAccessAndOverlayClicksInSettingsButBlocksAccessibilityRowClick() {
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "androidx.recyclerview.widget.RecyclerView",
                isViewClick = true,
                windowTexts = listOf("有权查看使用情况的应用", "AI Digital Guardian", "允许访问使用记录"),
                clickedTexts = listOf("AI Digital Guardian"),
                appIdentifiers = identifiers
            )
        )

        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "com.android.settings.SubSettings",
                isViewClick = false,
                windowTexts = listOf("显示在其他应用的上层", "AI Digital Guardian", "允许显示在其他应用的上层"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )

        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "android.widget.LinearLayout",
                isViewClick = true,
                windowTexts = listOf("无障碍", "已下载的应用"),
                clickedTexts = listOf("AI Digital Guardian 拦截守护"),
                appIdentifiers = identifiers
            )
        )
    }

    @Test
    fun bouncesOnLauncherUninstallConfirmAndClickForGuardian() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_HOME,
                className = "miuix.appcompat.app.AlertDialog",
                isViewClick = false,
                windowTexts = listOf("卸载“AI Digital Guardian”？", "应用及相关数据将被删除", "取消", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers,
                defaultLauncherPackage = AntiUninstallPolicy.PKG_MIUI_HOME
            )
        )

        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_HOME,
                className = "android.widget.TextView",
                isViewClick = true,
                windowTexts = listOf("AI Digital Guardian"),
                clickedTexts = listOf("卸载"),
                appIdentifiers = identifiers,
                defaultLauncherPackage = AntiUninstallPolicy.PKG_MIUI_HOME
            )
        )
    }

    @Test
    fun bouncesOnHyperOs4FlutterLauncherUninstallDialogAndLongPressMenu() {
        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_HOME,
                className = "io.flutter.embedding.android.FlutterActivity",
                isViewClick = false,
                windowTexts = listOf("卸载“AI Digital Guardian”？", "将清除应用数据", "取消", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers,
                defaultLauncherPackage = AntiUninstallPolicy.PKG_MIUI_HOME
            )
        )

        assertTrue(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_HOME,
                className = "io.flutter.embedding.android.FlutterView",
                isViewClick = false,
                windowTexts = listOf("AI Digital Guardian", "应用信息", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers,
                defaultLauncherPackage = AntiUninstallPolicy.PKG_MIUI_HOME
            )
        )
    }

    @Test
    fun doesNotBounceOnNormalHomeScreenOrUnrelatedApps() {
        // Normal home screen showing Guardian icon
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_HOME,
                className = "com.miui.home.launcher.Launcher",
                isViewClick = false,
                windowTexts = listOf("AI Digital Guardian", "微信", "知乎", "设置"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers,
                defaultLauncherPackage = AntiUninstallPolicy.PKG_MIUI_HOME
            )
        )

        // Uninstalling another app in MIUI package installer
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_INSTALLER,
                className = "com.android.packageinstaller.UninstallStart",
                isViewClick = false,
                windowTexts = listOf("是否卸载此应用？", "知乎", "卸载"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )

        // Viewing another app in MIUI Security Center
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_MIUI_SECURITY,
                className = "com.miui.appmanager.ApplicationsDetailsActivity",
                isViewClick = false,
                windowTexts = listOf("应用信息", "知乎", "强行停止", "卸载", "清除数据"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )

        // Normal Settings browsing
        assertFalse(
            AntiUninstallPolicy.shouldBounce(
                packageName = AntiUninstallPolicy.PKG_SETTINGS,
                className = "com.android.settings.MiuiSettings",
                isViewClick = false,
                windowTexts = listOf("设置", "WLAN", "蓝牙", "电池"),
                clickedTexts = emptyList(),
                appIdentifiers = identifiers
            )
        )
    }
}
