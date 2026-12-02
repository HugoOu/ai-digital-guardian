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
import neth.iecal.curbox.guardian.calibration.CalibrationConfigStore
import neth.iecal.curbox.guardian.calibration.CalibrationSession
import neth.iecal.curbox.guardian.calibration.CalibrationStore
import neth.iecal.curbox.guardian.calibration.CalibrationTracker
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.policy.CalibrationPeriodRule
import neth.iecal.curbox.guardian.policy.ConstitutionRepository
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

    private lateinit var periodContainer: LinearLayout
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

        val (periodCard, periodBox) = createCard(ctx)
        periodBox.addView(titleText(ctx, "🔒 标定观察期（受数字宪法保护）", 16f))
        periodContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        periodBox.addView(periodContainer)
        col.addView(periodCard)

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
        renderPeriodSection(ctx)
        viewLifecycleOwner.lifecycleScope.launch {
            val sessions = withContext(Dispatchers.IO) {
                CalibrationStore(ctx).listRecentSessions(40)
            }
            if (!isAdded) return@launch
            renderProfile(sessions)
            renderSessionList(ctx, sessions)
        }
    }

    private fun renderPeriodSection(ctx: android.content.Context) {
        val now = System.currentTimeMillis()
        val repo = ConstitutionRepository(ctx)
        val constitution = repo.loadActive(now)
        val pending = repo.getPending()
        val calPeriod = constitution.calibrationPeriod
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

        periodContainer.removeAllViews()

        if (pending != null) {
            periodContainer.addView(
                bodyText(
                    ctx,
                    "⏳ 待生效变更（${pending.classification.name}）：将于 ${fmt.format(Date(pending.effectiveAtMs))} 自动生效",
                    12.5f
                ).apply { setPadding(0, 0, 0, dp(ctx, 6)) }
            )
            periodContainer.addView(
                outlinedButton(ctx, "撤销待生效修改") {
                    repo.cancelPending()
                    GuardianEnforcementBridge.invalidateConstitutionCache(ctx)
                    Toast.makeText(ctx, "已撤销待生效修改", Toast.LENGTH_SHORT).show()
                    renderPeriodSection(ctx)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(ctx, 10) }
                }
            )
        }

        fun applyProposal(updatedCal: CalibrationPeriodRule) {
            val outcome = repo.proposeUpdate(constitution.copy(calibrationPeriod = updatedCal), System.currentTimeMillis())
            GuardianEnforcementBridge.invalidateConstitutionCache(ctx)
            Toast.makeText(ctx, outcome.message, Toast.LENGTH_LONG).show()
            renderPeriodSection(ctx)
        }

        fun buildDaysChips(options: List<Pair<Int, String>>, defaultDays: Int, onPick: (Int) -> Unit): ChipGroup {
            return ChipGroup(ctx).apply {
                isSingleSelection = true
                isSelectionRequired = true
                for ((days, label) in options) {
                    addView(Chip(ctx).apply {
                        text = label
                        isCheckable = true
                        isChecked = days == defaultDays
                        setOnClickListener { onPick(days) }
                    })
                }
            }
        }

        if (!calPeriod.setupLocked) {
            periodContainer.addView(
                bodyText(
                    ctx,
                    "请设定初次使用的数据标定观察期与夜间策略。锁定后，延长观察期或关闭睡眠拦截将参照宪法规则进入 ${constitution.ruleChangeCooldownHours} 小时冷静期。",
                    13f
                ).apply { setPadding(0, 0, 0, dp(ctx, 8)) }
            )
            var selectedDays = 3
            periodContainer.addView(
                buildDaysChips(
                    listOf(0 to "0天（立即全天拦截）", 3 to "3天", 5 to "5天", 7 to "7天", 14 to "14天"),
                    selectedDays
                ) { selectedDays = it }
            )
            val sleepSwitch = MaterialSwitch(ctx).apply {
                text = "标定期内睡眠时段仍强制拦截（推荐）"
                isChecked = true
                setPadding(0, dp(ctx, 6), 0, dp(ctx, 8))
            }
            periodContainer.addView(sleepSwitch)
            periodContainer.addView(
                primaryButton(ctx, "确认并锁定初始标定计划") {
                    val t = System.currentTimeMillis()
                    val enabled = selectedDays > 0
                    applyProposal(
                        CalibrationPeriodRule(
                            enabled = enabled,
                            durationDays = selectedDays.coerceAtLeast(1),
                            startedAtMs = if (enabled) t else 0L,
                            endsAtMs = if (enabled) t + selectedDays * 86_400_000L else 0L,
                            enforceSleepProtection = sleepSwitch.isChecked,
                            setupLocked = true
                        )
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
            )
            return
        }

        val statusLine = when {
            calPeriod.isActiveAt(now) ->
                "当前处于标定观察期：剩余 ${calPeriod.remainingDaysRoundedUp(now)} 天（至 ${fmt.format(Date(calPeriod.endsAtMs))}），" +
                    "睡眠时段${if (calPeriod.enforceSleepProtection) "照常强制拦截" else "暂不拦截"}。"
            calPeriod.enabled && calPeriod.endsAtMs > 0L ->
                "标定观察期已于 ${fmt.format(Date(calPeriod.endsAtMs))} 结束，当前已恢复全天候严格拦截。"
            else ->
                "已锁定为全天候严格拦截（无标定免拦截期）。"
        }
        periodContainer.addView(bodyText(ctx, statusLine, 13f).apply {
            setPadding(0, 0, 0, dp(ctx, 8))
        })

        if (calPeriod.isActiveAt(now)) {
            periodContainer.addView(
                tonalButton(ctx, "提前结束标定并恢复全天候拦截") {
                    val t = System.currentTimeMillis()
                    applyProposal(
                        calPeriod.copy(
                            enabled = false,
                            endsAtMs = t,
                            enforceSleepProtection = true,
                            setupLocked = true
                        )
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(ctx, 6) }
                }
            )
            if (!calPeriod.enforceSleepProtection) {
                periodContainer.addView(
                    outlinedButton(ctx, "立即开启标定期睡眠拦截") {
                        applyProposal(calPeriod.copy(enforceSleepProtection = true))
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(ctx, 8) }
                    }
                )
            }
        }

        periodContainer.addView(
            bodyText(
                ctx,
                "调整标定观察期（收紧立即生效；延长天数或放宽夜间拦截将进入 ${constitution.ruleChangeCooldownHours} 小时冷静期）：",
                12.5f
            ).apply { setPadding(0, dp(ctx, 4), 0, dp(ctx, 4)) }
        )
        var editDays = if (calPeriod.durationDays in setOf(3, 5, 7, 14)) calPeriod.durationDays else 3
        periodContainer.addView(
            buildDaysChips(
                listOf(3 to "3天", 5 to "5天", 7 to "7天", 14 to "14天"),
                editDays
            ) { editDays = it }
        )
        val editSleepSwitch = MaterialSwitch(ctx).apply {
            text = "标定期内睡眠时段仍强制拦截（推荐）"
            isChecked = calPeriod.enforceSleepProtection
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 8))
        }
        periodContainer.addView(editSleepSwitch)
        periodContainer.addView(
            outlinedButton(ctx, "申请修改标定观察期（放宽需等 24h 冷静期）") {
                val t = System.currentTimeMillis()
                val baseStart = if (calPeriod.isActiveAt(t)) calPeriod.startedAtMs else t
                applyProposal(
                    CalibrationPeriodRule(
                        enabled = true,
                        durationDays = editDays,
                        startedAtMs = baseStart,
                        endsAtMs = baseStart + editDays * 86_400_000L,
                        enforceSleepProtection = editSleepSwitch.isChecked,
                        setupLocked = true
                    )
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
        )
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
