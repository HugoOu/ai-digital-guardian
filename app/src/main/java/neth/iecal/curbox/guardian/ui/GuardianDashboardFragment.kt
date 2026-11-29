package neth.iecal.curbox.guardian.ui

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import neth.iecal.curbox.guardian.audit.GuardianEventStore
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.PolicyEngine
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.tonalButton

class GuardianDashboardFragment : Fragment() {

    private lateinit var heroTitle: TextView
    private lateinit var heroSummary: TextView
    private lateinit var activeGrantsContainer: LinearLayout
    private lateinit var preLaunchContainer: LinearLayout
    private lateinit var healthItemsContainer: LinearLayout
    private lateinit var nativeUsageSummaryText: TextView

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (!isAdded) return
            renderActiveGrants()
            tickerHandler.postDelayed(this, 5000L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val (scroll, col) = createScrollRoot(ctx)

        val (heroCard, heroBox) = createCard(ctx, com.google.android.material.R.attr.colorPrimaryContainer)
        heroTitle = titleText(ctx, "正在检查守卫状态…", 19f)
        heroSummary = bodyText(ctx, "", 13.5f).apply {
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        heroBox.addView(heroTitle)
        heroBox.addView(heroSummary)
        col.addView(heroCard)

        val (grantsCard, grantsBox) = createCard(ctx, com.google.android.material.R.attr.colorSecondaryContainer)
        grantsBox.addView(titleText(ctx, "正在进行的临时放行", 16f))
        activeGrantsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        grantsBox.addView(activeGrantsContainer)
        col.addView(grantsCard)

        val (routeCard, routeBox) = createCard(ctx)
        routeBox.addView(titleText(ctx, "先声明目的再打开（推荐）", 16f))
        routeBox.addView(bodyText(ctx, "点击下面受控应用先由 AI 守门人确认本次目的与时长，避免直接滑入信息流。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 10))
        })
        preLaunchContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        routeBox.addView(preLaunchContainer)
        col.addView(routeCard)

        val (healthCard, healthBox) = createCard(ctx)
        healthBox.addView(titleText(ctx, "可验证实时保护自检（5 项）", 16f))
        healthBox.addView(bodyText(ctx, "只有前 4 项核心权限全部正常生效，系统才会显示「Guardian 生效中」。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        })
        healthItemsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        healthBox.addView(healthItemsContainer)
        healthBox.addView(
            outlinedButton(ctx, "重新检测保护状态") { refreshAll() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(ctx, 6) }
            }
        )
        col.addView(healthCard)

        val (usageCard, usageBox) = createCard(ctx)
        usageBox.addView(titleText(ctx, "📊 小米屏幕使用时长统计（系统同源）", 16f))
        nativeUsageSummaryText = bodyText(ctx, "正在读取系统使用记录…", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 10))
        }
        usageBox.addView(nativeUsageSummaryText)
        usageBox.addView(tonalButton(ctx, "打开小米屏幕使用时长统计") {
            val primary = Intent("miui.action.usagestas.MAIN").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(primary) }.onFailure {
                val fallback = Intent("com.xiaomi.misettings.healthy.home").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(fallback) }.onFailure {
                    Toast.makeText(ctx, "无法打开小米屏幕使用时长统计", Toast.LENGTH_SHORT).show()
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 6) }
        })
        usageBox.addView(outlinedButton(ctx, "打开小米「健康使用手机」主页") {
            val i = Intent("com.xiaomi.misettings.healthy.home").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(i) }.onFailure {
                Toast.makeText(ctx, "无法打开小米健康使用手机", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        col.addView(usageCard)

        return scroll
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.postDelayed(tickerRunnable, 5000L)
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
    }

    private fun refreshAll() {
        val ctx = context ?: return
        val now = System.currentTimeMillis()
        val snapshot = GuardianHealthChecker.inspect(ctx)
        val constitution = GuardianEnforcementBridge.getActiveConstitution(ctx, now)
        val (todayGranted, todayDenied) = GuardianEventStore(ctx).getTodayStats(now)
        val inSleep = PolicyEngine().isInsideSleepWindow(constitution.sleepProtection, now)

        heroTitle.text = if (snapshot.isProtected) {
            "✅ Guardian 守卫生效中"
        } else {
            "⚠️ 守卫未完全就绪（${snapshot.coreReadyCount}/${snapshot.coreTotalCount} 核心就绪）"
        }
        val sleepLabel = if (inSleep) "🌙 当前处于睡眠保护期" else "☀️ 日间守护模式"
        heroSummary.text = "$sleepLabel（睡眠时段 ${constitution.sleepProtection.formatWindow()}）\n" +
            "今日放行：$todayGranted 次 · 今日拒绝：$todayDenied 次 · 纳管应用：${constitution.appRules.size} 款"

        renderActiveGrants()
        renderPreLaunchButtons(constitution)
        renderHealthItems(snapshot)
        renderNativeUsageSummary(ctx, constitution, now)
    }

    private fun renderNativeUsageSummary(
        ctx: Context,
        constitution: DigitalConstitution,
        nowMs: Long
    ) {
        if (!GuardianHealthChecker.hasUsageStatsPermission(ctx)) {
            nativeUsageSummaryText.text = "尚未授予「系统使用情况访问」权限，点击下方按钮仍可直达小米原生「屏幕使用时长统计」。"
            return
        }
        val mainPkgs = listOf(
            DigitalConstitution.PKG_BILIBILI,
            DigitalConstitution.PKG_XIAOHONGSHU,
            DigitalConstitution.PKG_DOUYIN,
            DigitalConstitution.PKG_ZHIHU
        )
        val totals = querySystemUsageTodayMs(ctx, mainPkgs.toSet(), nowMs)
        val lines = mainPkgs.mapNotNull { pkg ->
            val name = constitution.appRules[pkg]?.appName ?: pkg
            val ms = totals[pkg] ?: 0L
            "$name：${formatDurationShort(ms)}"
        }
        nativeUsageSummaryText.text = "今日系统级使用时长（与小米健康统计同源）：\n" + lines.joinToString("  ·  ")
    }

    private fun querySystemUsageTodayMs(
        ctx: Context,
        targetPackages: Set<String>,
        nowMs: Long
    ): Map<String, Long> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyMap()
        val startOfDay = GuardianEventStore.computeStartOfDayMs(nowMs)
        val events = runCatching { usm.queryEvents(startOfDay, nowMs) }.getOrNull() ?: return emptyMap()
        val activeStart = mutableMapOf<String, Long>()
        val totals = mutableMapOf<String, Long>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            if (pkg !in targetPackages) continue
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    activeStart.putIfAbsent(pkg, event.timeStamp)
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val started = activeStart.remove(pkg) ?: continue
                    if (event.timeStamp > started) {
                        totals[pkg] = (totals[pkg] ?: 0L) + (event.timeStamp - started)
                    }
                }
            }
        }
        activeStart.forEach { (pkg, started) ->
            if (nowMs > started) {
                totals[pkg] = (totals[pkg] ?: 0L) + (nowMs - started)
            }
        }
        return totals
    }

    private fun formatDurationShort(ms: Long): String {
        val totalMinutes = ms / 60_000L
        if (totalMinutes <= 0L) {
            val secs = (ms / 1000L).coerceAtLeast(0L)
            return if (secs == 0L) "0分钟" else "${secs}秒"
        }
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return if (hours > 0L) "${hours}小时${mins}分钟" else "${mins}分钟"
    }

    private fun renderActiveGrants() {
        val ctx = context ?: return
        activeGrantsContainer.removeAllViews()
        val now = System.currentTimeMillis()
        val grants = GuardianEnforcementBridge.getAllActiveGrants(ctx, now)
        if (grants.isEmpty()) {
            activeGrantsContainer.addView(bodyText(ctx, "当前没有正在放行的临时授权。", 13f))
            return
        }
        for (g in grants) {
            val leftSec = ((g.expiresAtMs - now) / 1000L).coerceAtLeast(1L)
            val mins = leftSec / 60L
            val secs = leftSec % 60L
            activeGrantsContainer.addView(
                bodyText(ctx, "• ${g.appName}：${g.taskSummary}（剩余 %02d:%02d）".format(mins, secs), 13.5f).apply {
                    setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
                }
            )
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 8) }
            }
            val openBtn = tonalButton(ctx, "打开应用") {
                val launch = ctx.packageManager.getLaunchIntentForPackage(g.packageName)
                if (launch != null) startActivity(launch)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 6)
                }
            }
            val revokeBtn = outlinedButton(ctx, "提前结束并锁定") {
                GuardianEnforcementBridge.revokeGrant(ctx, g.packageName)
                Toast.makeText(ctx, "已锁定 ${g.appName}", Toast.LENGTH_SHORT).show()
                refreshAll()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(openBtn)
            row.addView(revokeBtn)
            activeGrantsContainer.addView(row)
        }
    }

    private fun renderPreLaunchButtons(constitution: DigitalConstitution) {
        val ctx = context ?: return
        preLaunchContainer.removeAllViews()
        val mainPkgs = listOf(
            DigitalConstitution.PKG_BILIBILI,
            DigitalConstitution.PKG_DOUYIN,
            DigitalConstitution.PKG_XIAOHONGSHU,
            DigitalConstitution.PKG_ZHIHU
        )
        for (pkg in mainPkgs) {
            val rule = constitution.appRules[pkg] ?: continue
            val modeTag = if (rule.allowsEntertainmentQuota()) {
                "任务 + 每日${rule.dailyEntertainmentQuota}次下饭娱乐"
            } else {
                "仅明确任务（≤${rule.maxSingleSessionMinutes}分）"
            }
            val btn = tonalButton(ctx, "${rule.appName} · $modeTag") {
                startActivity(
                    Intent(ctx, GuardianGateActivity::class.java).apply {
                        putExtra(GuardianGateActivity.EXTRA_PACKAGE_NAME, rule.packageName)
                        putExtra(GuardianGateActivity.EXTRA_APP_NAME, rule.appName)
                        putExtra(GuardianGateActivity.EXTRA_PRE_LAUNCH, true)
                    }
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 6) }
            }
            preLaunchContainer.addView(btn)
        }
    }

    private fun renderHealthItems(snapshot: HealthSnapshot) {
        val ctx = context ?: return
        healthItemsContainer.removeAllViews()
        for (item in snapshot.items) {
            val icon = if (item.ok) "✅" else "❌"
            val coreTag = if (item.requiredForProtection) "" else " [可选]"
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(ctx, 6), 0, dp(ctx, 6))
            }
            row.addView(titleText(ctx, "$icon ${item.title}$coreTag", 14.5f))
            row.addView(bodyText(ctx, item.detail, 12.5f))
            if (!item.ok) {
                row.addView(
                    outlinedButton(ctx, item.actionLabel) {
                        GuardianHealthChecker.openFixScreen(ctx, item.id)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(ctx, 4) }
                    }
                )
            }
            healthItemsContainer.addView(row)
        }
    }

    companion object {
        const val FRAGMENT_ID = "guardian_dashboard"
    }
}
