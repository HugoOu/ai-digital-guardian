package neth.iecal.curbox.guardian.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.policy.AppPolicyRule
import neth.iecal.curbox.guardian.policy.ConstitutionRepository
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.ProposalOutcome
import neth.iecal.curbox.guardian.policy.SleepProtectionRule
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.primaryButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.tonalButton
import neth.iecal.curbox.ui.activity.FragmentActivity
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.AntiUninstallFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.ServiceProtectionFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.SettingsChangeDelayFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker.ReelBlockerFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderFragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GuardianPolicyFragment : Fragment() {

    private lateinit var pendingCard: View
    private lateinit var pendingText: TextView
    private lateinit var sleepStartBtn: com.google.android.material.button.MaterialButton
    private lateinit var sleepEndBtn: com.google.android.material.button.MaterialButton
    private lateinit var allowSleepUnlockSwitch: MaterialSwitch
    private lateinit var appListContainer: LinearLayout

    private var editStartH = 0
    private var editStartM = 30
    private var editEndH = 7
    private var editEndM = 30

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val (scroll, col) = createScrollRoot(ctx)

        val (pCard, pBox) = createCard(ctx, com.google.android.material.R.attr.colorTertiaryContainer)
        pendingCard = pCard
        pBox.addView(titleText(ctx, "⏳ 规则放宽冷静期等待中", 16f))
        pendingText = bodyText(ctx, "", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        }
        pBox.addView(pendingText)
        pBox.addView(outlinedButton(ctx, "撤销待生效修改") {
            ConstitutionRepository(ctx).cancelPending()
            GuardianEnforcementBridge.invalidateConstitutionCache(ctx)
            refreshUi()
            Toast.makeText(ctx, "已取消待生效的放宽修改", Toast.LENGTH_SHORT).show()
        })
        pendingCard.visibility = View.GONE
        col.addView(pCard)

        val (sleepCard, sleepBox) = createCard(ctx)
        sleepBox.addView(titleText(ctx, "🌙 睡眠保护数字宪法", 17f))
        sleepBox.addView(bodyText(ctx, "收紧睡眠时间（或延长冷静期）立即生效；任何放宽行为将自动进入冷静期锁定。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 10))
        })

        val timeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        sleepStartBtn = outlinedButton(ctx, "开始 00:30") {
            TimePickerDialog(ctx, { _, h, m ->
                editStartH = h
                editStartM = m
                updateSleepButtons()
            }, editStartH, editStartM, true).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 6)
            }
        }
        sleepEndBtn = outlinedButton(ctx, "结束 07:30") {
            TimePickerDialog(ctx, { _, h, m ->
                editEndH = h
                editEndM = m
                updateSleepButtons()
            }, editEndH, editEndM, true).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeRow.addView(sleepStartBtn)
        timeRow.addView(sleepEndBtn)
        sleepBox.addView(timeRow)

        allowSleepUnlockSwitch = MaterialSwitch(ctx).apply {
            text = "允许睡眠时段紧急临时解锁（建议保持关闭）"
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
        }
        sleepBox.addView(allowSleepUnlockSwitch)

        sleepBox.addView(primaryButton(ctx, "保存睡眠保护规则") {
            val repo = ConstitutionRepository(ctx)
            val current = repo.loadActive()
            val updated = current.copy(
                sleepProtection = SleepProtectionRule(
                    startHour = editStartH,
                    startMinute = editStartM,
                    endHour = editEndH,
                    endMinute = editEndM,
                    allowTempUnlock = allowSleepUnlockSwitch.isChecked
                )
            )
            handleProposalOutcome(repo.proposeUpdate(updated))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        col.addView(sleepCard)

        val (appsCard, appsBox) = createCard(ctx)
        appsBox.addView(titleText(ctx, "📱 受控应用逐个规则", 17f))
        appsBox.addView(bodyText(ctx, "每个应用独立计数与计时（如 B 站含下饭娱乐配额，抖音/小红书/知乎仅限任务，其余娱乐软件仅睡眠期屏蔽）。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        })
        appListContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        appsBox.addView(appListContainer)
        appsBox.addView(tonalButton(ctx, "＋ 添加新应用到管控列表") {
            showAddAppDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 6) }
        })
        col.addView(appsCard)

        val (toolsCard, toolsBox) = createCard(ctx)
        toolsBox.addView(titleText(ctx, "🛡️ 高级防绕过与辅助边界工具", 16f))
        toolsBox.addView(bodyText(ctx, "复用底层防卸载、后台保活自愈、短视频与信息流隐藏功能。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        })
        val shortcuts = buildList {
            add("后台保活与无障碍自愈（Service Protection）" to ServiceProtectionFragment.FRAGMENT_ID)
            if (BuildConfig.SUPPORTS_ANTI_UNINSTALL) {
                add("防卸载与防篡改保护（Anti-Uninstall）" to AntiUninstallFragment.FRAGMENT_ID)
            }
            add("原生设置修改冷静期（Change Delay）" to SettingsChangeDelayFragment.FRAGMENT_ID)
            add("短视频信息流屏蔽（Reel Blocker）" to ReelBlockerFragment.FRAGMENT_ID)
            if (BuildConfig.SUPPORTS_UI_HIDER) {
                add("界面干扰元素隐藏（UI Hider）" to UiHiderFragment.FRAGMENT_ID)
            }
        }
        for ((label, fragId) in shortcuts) {
            toolsBox.addView(outlinedButton(ctx, label) {
                startActivity(Intent(ctx, FragmentActivity::class.java).apply {
                    putExtra("fragment", fragId)
                })
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 6) }
            })
        }
        col.addView(toolsCard)

        return scroll
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val ctx = context ?: return
        val repo = ConstitutionRepository(ctx)
        val detailed = repo.loadActiveDetailed()
        val constitution = detailed.constitution
        editStartH = constitution.sleepProtection.startHour
        editStartM = constitution.sleepProtection.startMinute
        editEndH = constitution.sleepProtection.endHour
        editEndM = constitution.sleepProtection.endMinute
        updateSleepButtons()
        allowSleepUnlockSwitch.isChecked = constitution.sleepProtection.allowTempUnlock

        val pending = repo.getPending()
        if (pending != null) {
            pendingCard.visibility = View.VISIBLE
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            pendingText.text = "变更类型：${pending.classification.name}\n生效时间：${fmt.format(Date(pending.effectiveAtMs))}"
        } else {
            pendingCard.visibility = View.GONE
        }

        appListContainer.removeAllViews()
        for (rule in constitution.appRules.values) {
            val summary = when (rule.mode) {
                AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT ->
                    "任务+娱乐 · 每日${rule.dailyUnlockLimit}次(单次≤${rule.maxSingleSessionMinutes}分) · 娱乐${rule.dailyEntertainmentQuota}次×${rule.entertainmentMaxMinutes}分 · 冷却${rule.cooldownMinutes}分"
                AppPolicyRule.MODE_TASK_ONLY ->
                    "仅任务 · 每日${rule.dailyUnlockLimit}次(单次≤${rule.maxSingleSessionMinutes}分) · 冷却${rule.cooldownMinutes}分"
                else ->
                    "仅睡眠时段限制（日间不拦截）"
            }
            appListContainer.addView(outlinedButton(ctx, "${rule.appName}\n$summary") {
                showEditRuleDialog(rule)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 6) }
            })
        }
    }

    private fun updateSleepButtons() {
        sleepStartBtn.text = "开始 %02d:%02d".format(editStartH, editStartM)
        sleepEndBtn.text = "结束 %02d:%02d".format(editEndH, editEndM)
    }

    private fun handleProposalOutcome(outcome: ProposalOutcome) {
        val ctx = context ?: return
        GuardianEnforcementBridge.invalidateConstitutionCache(ctx)
        refreshUi()
        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (!outcome.accepted) "修改被拒绝" else if (outcome.appliedImmediately) "已立即生效" else "进入冷静期")
            .setMessage(outcome.message)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun showEditRuleDialog(rule: AppPolicyRule) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(ctx, 16)
            setPadding(p, p, p, p)
        }
        val modes = listOf(
            AppPolicyRule.MODE_TASK_ONLY to "仅限明确任务",
            AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT to "任务 + 限时娱乐配额",
            AppPolicyRule.MODE_SLEEP_ONLY to "仅睡眠时段拦截"
        )
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, modes.map { it.second })
            setSelection(modes.indexOfFirst { it.first == rule.mode }.coerceAtLeast(0))
        }
        box.addView(bodyText(ctx, "管控模式：", 13f))
        box.addView(spinner)

        fun numInput(label: String, value: Int): EditText {
            box.addView(bodyText(ctx, label, 13f).apply { setPadding(0, dp(ctx, 6), 0, 0) })
            return EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                box.addView(this)
            }
        }

        val sessionInput = numInput("单次任务最大分钟数：", rule.maxSingleSessionMinutes)
        val limitInput = numInput("每日总放行次数上限：", rule.dailyUnlockLimit)
        val cooldownInput = numInput("冷却时间（分钟）：", rule.cooldownMinutes)
        val entQuotaInput = numInput("每日有限娱乐次数（仅任务+娱乐生效）：", rule.dailyEntertainmentQuota)
        val entMinsInput = numInput("单次有限娱乐分钟数：", rule.entertainmentMaxMinutes)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("编辑规则：${rule.appName}")
            .setView(box)
            .setPositiveButton("提交变更") { _, _ ->
                val selectedMode = modes[spinner.selectedItemPosition].first
                val intents = if (selectedMode == AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT) {
                    (rule.allowedIntents + "limited_entertainment").distinct()
                } else {
                    rule.allowedIntents.filterNot { it == "limited_entertainment" }
                        .ifEmpty { listOf("purchase", "search_specific", "message", "learning") }
                }
                val newRule = rule.copy(
                    mode = selectedMode,
                    allowedIntents = intents,
                    maxSingleSessionMinutes = sessionInput.text.toString().toIntOrNull()?.coerceAtLeast(1)
                        ?: rule.maxSingleSessionMinutes,
                    dailyUnlockLimit = limitInput.text.toString().toIntOrNull()?.coerceAtLeast(0)
                        ?: rule.dailyUnlockLimit,
                    cooldownMinutes = cooldownInput.text.toString().toIntOrNull()?.coerceAtLeast(0)
                        ?: rule.cooldownMinutes,
                    dailyEntertainmentQuota = entQuotaInput.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    entertainmentMaxMinutes = entMinsInput.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 0
                )
                val repo = ConstitutionRepository(ctx)
                val cur = repo.loadActive()
                handleProposalOutcome(repo.proposeUpdate(cur.copy(appRules = cur.appRules + (rule.packageName to newRule))))
            }
            .setNeutralButton("移出管控") { _, _ ->
                val repo = ConstitutionRepository(ctx)
                val cur = repo.loadActive()
                handleProposalOutcome(repo.proposeUpdate(cur.copy(appRules = cur.appRules - rule.packageName)))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAddAppDialog() {
        val ctx = requireContext()
        val pm = ctx.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launchIntent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { it.first != ctx.packageName }
            .sortedBy { it.second }

        val curKeys = ConstitutionRepository(ctx).loadActive().appRules.keys
        val candidates = resolved.filterNot { it.first in curKeys }
        if (candidates.isEmpty()) {
            Toast.makeText(ctx, "没有可新添加的已安装应用", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = candidates.map { "${it.second} (${it.first})" }.toTypedArray()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("选择要纳管的应用")
            .setItems(labels) { _, idx ->
                val (pkg, appName) = candidates[idx]
                val repo = ConstitutionRepository(ctx)
                val cur = repo.loadActive()
                val added = AppPolicyRule(
                    packageName = pkg,
                    appName = appName,
                    mode = AppPolicyRule.MODE_TASK_ONLY,
                    allowedIntents = listOf("search_specific", "message", "learning", "purchase"),
                    maxSingleSessionMinutes = 8,
                    dailyUnlockLimit = 4,
                    cooldownMinutes = 20
                )
                handleProposalOutcome(repo.proposeUpdate(cur.copy(appRules = cur.appRules + (pkg to added))))
            }
            .setNegativeButton("取消", null)
            .show()
    }

    companion object {
        const val FRAGMENT_ID = "guardian_policy"
    }
}
