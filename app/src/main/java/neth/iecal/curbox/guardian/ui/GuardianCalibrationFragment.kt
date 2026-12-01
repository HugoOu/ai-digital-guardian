package neth.iecal.curbox.guardian.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.guardian.calibration.CalibrationAnalyzer
import neth.iecal.curbox.guardian.calibration.CalibrationConfig
import neth.iecal.curbox.guardian.calibration.CalibrationConfigStore
import neth.iecal.curbox.guardian.calibration.CalibrationSession
import neth.iecal.curbox.guardian.calibration.CalibrationStore
import neth.iecal.curbox.guardian.calibration.CalibrationTracker
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.primaryButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.tonalButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GuardianCalibrationFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "guardian_calibration"
    }

    private lateinit var profileBodyText: TextView
    private lateinit var sessionsContainer: LinearLayout

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val (scroll, col) = createScrollRoot(ctx, bottomInsetDp = 24)

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 10) }
        }
        topRow.addView(outlinedButton(ctx, "← 返回") {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(ctx, 10) }
        })
        topRow.addView(titleText(ctx, "🧪 个人习惯标定（Activity 轨迹）", 18f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.addView(topRow)

        val (cfgCard, cfgBox) = createCard(ctx)
        cfgBox.addView(titleText(ctx, "标定采集与体验采样（ESM）设置", 16f))
        cfgBox.addView(bodyText(ctx, "无需录屏，通过无障碍页面切换与系统 UsageEvents 识别你在信息流 App 内的真实行为轨迹，配合 1 秒打标校准 L0/L1/L2 边界。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        })

        var currentCfg = CalibrationConfigStore.load(ctx)

        val enabledSwitch = MaterialSwitch(ctx).apply {
            text = "开启 Activity 轨迹自动采集"
            isChecked = currentCfg.enabled
            setOnCheckedChangeListener { _, isChecked ->
                currentCfg = currentCfg.copy(enabled = isChecked)
                CalibrationConfigStore.save(ctx, currentCfg)
            }
        }
        cfgBox.addView(enabledSwitch)

        val esmSwitch = MaterialSwitch(ctx).apply {
            text = "退出受控应用时弹 1 秒打标通知（系统悬浮通知）"
            isChecked = currentCfg.esmNotifyEnabled
            setOnCheckedChangeListener { _, isChecked ->
                currentCfg = currentCfg.copy(esmNotifyEnabled = isChecked)
                CalibrationConfigStore.save(ctx, currentCfg)
            }
        }
        cfgBox.addView(esmSwitch)

        val overlayModeSwitch = MaterialSwitch(ctx).apply {
            text = "改用自定义顶部悬浮条（若系统横幅折叠按钮可开启）"
            isChecked = currentCfg.useFloatingOverlay
            setOnCheckedChangeListener { _, isChecked ->
                currentCfg = currentCfg.copy(useFloatingOverlay = isChecked)
                CalibrationConfigStore.save(ctx, currentCfg)
            }
        }
        cfgBox.addView(overlayModeSwitch)

        cfgBox.addView(bodyText(ctx, "触发打标提醒的最短单次停留时长：", 13f).apply {
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 4))
        })
        val thresholdGroup = ChipGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val thresholds = listOf(5 to "5秒", 10 to "10秒", 30 to "30秒", 60 to "1分钟", 120 to "2分钟")
        for ((sec, label) in thresholds) {
            val chip = Chip(ctx).apply {
                text = label
                isCheckable = true
                isChecked = currentCfg.esmMinSessionSeconds == sec
                setOnClickListener {
                    currentCfg = currentCfg.copy(esmMinSessionSeconds = sec)
                    CalibrationConfigStore.save(ctx, currentCfg)
                }
            }
            thresholdGroup.addView(chip)
        }
        cfgBox.addView(thresholdGroup)

        val observeSwitch = MaterialSwitch(ctx).apply {
            text = "仅采集标定，暂不强制拦截（新用户前 3 天推荐）"
            isChecked = currentCfg.observeOnlyMode
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 8))
            setOnCheckedChangeListener { _, isChecked ->
                currentCfg = currentCfg.copy(observeOnlyMode = isChecked)
                CalibrationConfigStore.save(ctx, currentCfg)
                GuardianEnforcementBridge.broadcastRefresh(ctx)
                Toast.makeText(
                    ctx,
                    if (isChecked) "已切换为「仅标定观察模式」" else "已恢复实时拦截执行",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        cfgBox.addView(observeSwitch)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 4) }
        }
        btnRow.addView(primaryButton(ctx, "导入系统近 24h 轨迹") {
            if (!GuardianHealthChecker.hasUsageStatsPermission(ctx)) {
                Toast.makeText(ctx, "请先授予「使用情况访问权限」以导入系统轨迹", Toast.LENGTH_LONG).show()
                GuardianHealthChecker.openFixScreen(ctx, GuardianHealthChecker.ID_USAGE_STATS)
                return@primaryButton
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val imported = withContext(Dispatchers.IO) {
                    CalibrationStore(ctx).importFromSystemUsageEvents(24)
                }
                Toast.makeText(
                    ctx,
                    if (imported > 0) "已导入 $imported 条系统页面轨迹" else "近 24h 暂无新的受控应用轨迹",
                    Toast.LENGTH_SHORT
                ).show()
                refreshData()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 8)
            }
        })
        btnRow.addView(tonalButton(ctx, "导出标定 JSONL") {
            viewLifecycleOwner.lifecycleScope.launch {
                val outFile = withContext(Dispatchers.IO) { CalibrationStore(ctx).exportJsonl() }
                Toast.makeText(ctx, "已导出：${outFile.absolutePath}", Toast.LENGTH_LONG).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        cfgBox.addView(btnRow)
        val esmActionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 8) }
        }
        esmActionRow.addView(outlinedButton(ctx, "开启系统悬浮通知") {
            CalibrationTracker.ensureEsmChannel(ctx)
            val channelIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, CalibrationTracker.CHANNEL_ESM)
            }
            try {
                startActivity(channelIntent)
            } catch (_: Exception) {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    }
                )
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 8)
            }
        })
        esmActionRow.addView(outlinedButton(ctx, "发送测试打标提醒") {
            val showedBanner = CalibrationTracker.triggerTestEsmPrompt(ctx)
            val msg = if (showedBanner) {
                "已在顶部弹出自定义悬浮打标条"
            } else {
                "已发送系统测试悬浮通知（如未弹出请点左侧开启悬浮通知）"
            }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        cfgBox.addView(esmActionRow)
        col.addView(cfgCard)

        val (profileCard, profileBox) = createCard(ctx, com.google.android.material.R.attr.colorPrimaryContainer)
        profileBox.addView(titleText(ctx, "📊 个人行为画像与 L1 边界洞察", 16f))
        profileBodyText = bodyText(ctx, "正在分析行为轨迹…", 13.5f).apply {
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        profileBox.addView(profileBodyText)
        col.addView(profileCard)

        val (listCard, listBox) = createCard(ctx)
        listBox.addView(titleText(ctx, "🧭 近期 Activity 轨迹与一键打标", 16f))
        listBox.addView(bodyText(ctx, "每段会话已按国内信息流页面自动拆解，点击下方标签即可补充或修正分类。", 12.5f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        })
        sessionsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        listBox.addView(sessionsContainer)
        col.addView(listCard)

        return scroll
    }

    override fun onResume() {
        super.onResume()
        refreshData()
    }

    private fun refreshData() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val sessions = withContext(Dispatchers.IO) {
                CalibrationStore(ctx).listRecentSessions(40)
            }
            if (!isAdded) return@launch
            renderProfile(sessions)
            renderSessionList(ctx, sessions)
        }
    }

    private fun renderProfile(sessions: List<CalibrationSession>) {
        val summary = CalibrationAnalyzer.summarize(sessions)
        val lines = buildList {
            add("累计会话：${summary.totalSessions} 条 · 已标注：${summary.labeledSessions} 条")
            add(
                "已标分类：L0 必要 ${summary.l0Count}（均 ${CalibrationAnalyzer.formatDurationSec(summary.avgL0Sec)}）" +
                    " · L1 休闲 ${summary.l1Count}（均 ${CalibrationAnalyzer.formatDurationSec(summary.avgL1Sec)}）" +
                    " · L2 刷屏 ${summary.l2Count}（均 ${CalibrationAnalyzer.formatDurationSec(summary.avgL2Sec)}）"
            )
            add(
                "页面时长分布：工具/搜索/私信 ${CalibrationAnalyzer.formatDurationSec(summary.totalToolSec)}" +
                    " · 图文/正片详情 ${CalibrationAnalyzer.formatDurationSec(summary.totalDetailSec)}" +
                    " · 首页流 ${CalibrationAnalyzer.formatDurationSec(summary.totalFeedSec)}" +
                    " · 竖屏短视频 ${CalibrationAnalyzer.formatDurationSec(summary.totalShortVideoSec)}"
            )
            if (summary.topDriftApps.isNotEmpty()) {
                add("易滑向 L2 应用：${summary.topDriftApps.joinToString("、")}")
            }
            summary.recommendations.forEach { rec ->
                add("• $rec")
            }
        }
        profileBodyText.text = lines.joinToString("\n")
    }

    private fun renderSessionList(ctx: android.content.Context, sessions: List<CalibrationSession>) {
        sessionsContainer.removeAllViews()
        if (sessions.isEmpty()) {
            sessionsContainer.addView(bodyText(ctx, "暂无会话轨迹记录。", 13f))
            return
        }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        for (session in sessions) {
            val rowBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(ctx, 8), 0, dp(ctx, 10))
            }
            val srcBadge = if (session.source == "system_import") "系统导入" else "实时采集"
            val tagBadge = when (session.esmLabel) {
                "L0" -> "✅ L0必要"
                "L1" -> "☕ L1休闲"
                "L2" -> "🕳️ L2刷屏"
                else -> "待标注"
            }
            rowBox.addView(
                titleText(
                    ctx,
                    "${fmt.format(Date(session.startMs))} · ${session.appName}（${CalibrationAnalyzer.formatDurationSec(session.durationSec)}）[$srcBadge · $tagBadge]",
                    13.5f
                )
            )
            rowBox.addView(
                bodyText(ctx, session.surfaceSummary, 12.5f).apply {
                    setPadding(0, dp(ctx, 3), 0, dp(ctx, 6))
                }
            )

            val chipGroup = ChipGroup(ctx).apply {
                isSingleSelection = true
            }
            val tagOptions = listOf(
                "L0" to "✅ L0 必要",
                "L1" to "☕ L1 休闲",
                "L2" to "🕳️ L2 刷屏"
            )
            for ((code, title) in tagOptions) {
                val chip = Chip(ctx).apply {
                    text = title
                    isCheckable = true
                    isChecked = session.esmLabel == code
                    setOnClickListener {
                        viewLifecycleOwner.lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                CalibrationStore(ctx).updateEsmLabel(session.id, code)
                            }
                            refreshData()
                        }
                    }
                }
                chipGroup.addView(chip)
            }
            rowBox.addView(chipGroup)
            sessionsContainer.addView(rowBox)
        }
    }
}
