package neth.iecal.curbox.guardian.ui

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import neth.iecal.curbox.services.AppBlockerService
import neth.iecal.curbox.utils.PermissionUtils
import neth.iecal.curbox.utils.ServiceProtectionManager

data class HealthCheckItem(
    val id: String,
    val title: String,
    val detail: String,
    val ok: Boolean,
    val requiredForProtection: Boolean,
    val actionLabel: String
)

data class HealthSnapshot(
    val items: List<HealthCheckItem>,
    val coreReadyCount: Int,
    val coreTotalCount: Int,
    val isProtected: Boolean
)

object GuardianHealthChecker {

    const val ID_ACCESSIBILITY = "accessibility"
    const val ID_OVERLAY = "overlay"
    const val ID_USAGE_STATS = "usage_stats"
    const val ID_BATTERY = "battery"
    const val ID_NOTIFICATION = "notification"

    fun inspect(context: Context): HealthSnapshot {
        val accSettingOn = PermissionUtils.isAccessibilityServiceEnabled(context, AppBlockerService::class.java)
        val accRunning = AppBlockerService.isServiceConnected
        val accOk = accSettingOn && accRunning
        val overlayOk = PermissionUtils.hasOverlayPermission(context)
        val usageOk = hasUsageStatsPermission(context)
        val batteryOk = ServiceProtectionManager.isIgnoringBatteryOptimizations(context)
        val notifyOk = PermissionUtils.isNotificationPermissionGiven(context)

        val items = listOf(
            HealthCheckItem(
                id = ID_ACCESSIBILITY,
                title = "无障碍守卫服务",
                detail = when {
                    accOk -> "AppBlockerService 正在运行"
                    accSettingOn -> "无障碍开关虽开，但已被系统后台杀掉（异常断开），请关闭后重新开启"
                    else -> "未开启无障碍服务，无法拦截受控应用或触发标定提醒"
                },
                ok = accOk,
                requiredForProtection = true,
                actionLabel = if (accSettingOn) "去重启无障碍" else "去开启"
            ),
            HealthCheckItem(
                id = ID_OVERLAY,
                title = "悬浮窗 / 后台弹出授权",
                detail = if (overlayOk) "已允许上层显示拦截界面" else "未授权悬浮窗，HyperOS 可能拦截弹窗",
                ok = overlayOk,
                requiredForProtection = true,
                actionLabel = "去授权"
            ),
            HealthCheckItem(
                id = ID_BATTERY,
                title = "电池优化白名单",
                detail = if (batteryOk) "已加入无限制省电白名单" else "系统省电策略可能会杀掉守卫后台",
                ok = batteryOk,
                requiredForProtection = true,
                actionLabel = "去豁免"
            ),
            HealthCheckItem(
                id = ID_NOTIFICATION,
                title = "通知栏倒计时与到期提醒",
                detail = if (notifyOk) "可正常显示剩余时间与到期提醒" else "未开启通知权限，无法接收 1 分钟到期与专注结束提醒",
                ok = notifyOk,
                requiredForProtection = true,
                actionLabel = "去允许"
            ),
            HealthCheckItem(
                id = ID_USAGE_STATS,
                title = "系统使用情况访问（辅助）",
                detail = if (usageOk) "已额外授予系统级使用情况读取权限" else "应用已通过无障碍实时统计使用时间；可选授予系统 UsageStats",
                ok = usageOk,
                requiredForProtection = false,
                actionLabel = "去开启"
            )
        )

        val coreItems = items.filter { it.requiredForProtection }
        val coreReady = coreItems.count { it.ok }
        val coreTotal = coreItems.size
        return HealthSnapshot(
            items = items,
            coreReadyCount = coreReady,
            coreTotalCount = coreTotal,
            isProtected = (coreReady == coreTotal)
        )
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun openFixScreen(context: Context, itemId: String) {
        when (itemId) {
            ID_ACCESSIBILITY -> PermissionUtils.openAccessibilityServiceScreen(context, AppBlockerService::class.java)
            ID_OVERLAY -> runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            ID_USAGE_STATS -> runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            ID_BATTERY -> runCatching {
                context.startActivity(
                    ServiceProtectionManager.ignoreBatteryOptimizationsIntent(context)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            ID_NOTIFICATION -> runCatching {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }
}
