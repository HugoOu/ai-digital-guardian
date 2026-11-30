package neth.iecal.curbox.guardian.ui

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import neth.iecal.curbox.guardian.audit.GuardianEventStore
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.llm.IntentParser
import neth.iecal.curbox.guardian.llm.LlmConfigStore
import neth.iecal.curbox.guardian.policy.AppPolicyRule
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.PolicyEngine
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.primaryButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.wrapWithWindowInsets

class GuardianGateActivity : AppCompatActivity() {

    private var targetPackage: String = ""
    private var targetAppName: String = ""
    private var insideSleep: Boolean = false
    private var expired: Boolean = false
    private var isPreLaunch: Boolean = false

    private lateinit var headerBadgeView: TextView
    private lateinit var quotaInfoView: TextView
    private lateinit var alertBannerView: TextView
    private lateinit var activeGrantCard: View
    private lateinit var activeGrantText: TextView
    private lateinit var openNowBtn: MaterialButton
    private lateinit var reasonInput: TextInputEditText
    private lateinit var chipGroup: ChipGroup
    private lateinit var submitBtn: MaterialButton
    private lateinit var homeBtn: MaterialButton
    private lateinit var progressBar: ProgressBar
    private lateinit var decisionCard: View
    private lateinit var decisionTitle: TextView
    private lateinit var decisionBody: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) {
            goHomeOrFinish()
        }
        buildUi()
        applyIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        neth.iecal.curbox.guardian.enforcement.GuardianShieldOverlay.dismiss(this)
        isResumed = true
        activePackage = targetPackage
        refreshRuleAndQuota()
    }

    override fun onPause() {
        super.onPause()
        isResumed = false
        if (activePackage == targetPackage) {
            activePackage = null
        }
    }

    private fun buildUi() {
        val (scroll, col) = createScrollRoot(this, bottomInsetDp = 16)

        val (_, headerBox) = createCard(this, com.google.android.material.R.attr.colorPrimaryContainer).also { (c, _) ->
            col.addView(c)
        }
        val title = titleText(this, "AI Digital Guardian 守门人", 20f)
        headerBox.addView(title)

        headerBadgeView = bodyText(this, "", 14f).apply {
            setPadding(0, dp(this@GuardianGateActivity, 6), 0, 0)
        }
        headerBox.addView(headerBadgeView)

        quotaInfoView = bodyText(this, "", 13f).apply {
            setPadding(0, dp(this@GuardianGateActivity, 6), 0, 0)
        }
        headerBox.addView(quotaInfoView)

        val (alertCard, alertBox) = createCard(this, com.google.android.material.R.attr.colorErrorContainer)
        alertBannerView = bodyText(this, "", 13.5f)
        alertBox.addView(alertBannerView)
        alertCard.visibility = View.GONE
        alertBannerView.tag = alertCard
        col.addView(alertCard)

        val (grantCard, grantBox) = createCard(this, com.google.android.material.R.attr.colorSecondaryContainer)
        activeGrantCard = grantCard
        activeGrantText = bodyText(this, "", 14f)
        openNowBtn = primaryButton(this, "立即打开应用") {
            launchTargetAppAndFinish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@GuardianGateActivity, 8) }
        }
        grantBox.addView(activeGrantText)
        grantBox.addView(openNowBtn)
        activeGrantCard.visibility = View.GONE
        col.addView(grantCard)

        val (formCard, formBox) = createCard(this)
        col.addView(formCard)

        formBox.addView(titleText(this, "本次打开的具体用途是什么？", 16f))
        formBox.addView(bodyText(this, "有具体目的（购物、搜索、学习、联系）或允许娱乐配额时可获限时放行；漫无目的刷视频将被拦截。", 13f).apply {
            setPadding(0, dp(this@GuardianGateActivity, 4), 0, dp(this@GuardianGateActivity, 10))
        })

        chipGroup = ChipGroup(this).apply {
            isSingleLine = false
            setPadding(0, 0, 0, dp(this@GuardianGateActivity, 8))
        }
        formBox.addView(chipGroup)

        val til = TextInputLayout(this).apply {
            hint = "例如：买附近餐厅的团购券 / 吃饭看一期下饭视频 / 搜索教程"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        reasonInput = TextInputEditText(til.context).apply {
            minLines = 2
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        til.addView(reasonInput)
        formBox.addView(til)

        progressBar = ProgressBar(this).apply {
            visibility = View.GONE
            setPadding(0, dp(this@GuardianGateActivity, 10), 0, 0)
        }
        formBox.addView(progressBar)

        submitBtn = primaryButton(this, "提交给 AI 守门人评估") {
            submitReason()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@GuardianGateActivity, 12) }
        }
        formBox.addView(submitBtn)

        homeBtn = outlinedButton(this, "放弃并回到桌面") {
            goHomeOrFinish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@GuardianGateActivity, 8) }
        }
        formBox.addView(homeBtn)

        val (resCard, resBox) = createCard(this, com.google.android.material.R.attr.colorTertiaryContainer)
        decisionCard = resCard
        decisionTitle = titleText(this, "", 16f)
        decisionBody = bodyText(this, "", 13.5f).apply {
            setPadding(0, dp(this@GuardianGateActivity, 6), 0, 0)
        }
        resBox.addView(decisionTitle)
        resBox.addView(decisionBody)
        decisionCard.visibility = View.GONE
        col.addView(resCard)

        val scrollToSubmit = Runnable {
            scroll.postDelayed({
                scroll.smoothScrollTo(0, submitBtn.bottom)
            }, 180L)
        }
        reasonInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) scrollToSubmit.run()
        }
        reasonInput.setOnClickListener {
            scrollToSubmit.run()
        }

        setContentView(wrapWithWindowInsets(scroll))
    }

    private fun applyIntent(i: Intent) {
        targetPackage = i.getStringExtra(EXTRA_PACKAGE_NAME) ?: DigitalConstitution.PKG_BILIBILI
        targetAppName = i.getStringExtra(EXTRA_APP_NAME) ?: resolveAppLabel(targetPackage)
        insideSleep = i.getBooleanExtra(EXTRA_INSIDE_SLEEP, false)
        expired = i.getBooleanExtra(EXTRA_EXPIRED, false)
        isPreLaunch = i.getBooleanExtra(EXTRA_PRE_LAUNCH, false)
        homeBtn.text = if (isPreLaunch) "暂不打开，返回" else "放弃并回到桌面"
        decisionCard.visibility = View.GONE
        reasonInput.setText("")
        refreshRuleAndQuota()
    }

    private fun refreshRuleAndQuota() {
        val now = System.currentTimeMillis()
        val constitution = GuardianEnforcementBridge.getActiveConstitution(this, now)
        val rule = constitution.appRules[targetPackage]
        val displayName = rule?.appName ?: targetAppName.ifBlank { resolveAppLabel(targetPackage) }
        targetAppName = displayName

        val modeText = when (rule?.mode) {
            AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT -> "任务 + 有限下饭/娱乐配额"
            AppPolicyRule.MODE_TASK_ONLY -> "仅允许明确任务（无娱乐配额）"
            AppPolicyRule.MODE_SLEEP_ONLY -> "睡眠保护期限制应用"
            else -> "未纳管应用"
        }
        headerBadgeView.text = "目标应用：$displayName（$targetPackage）\n当前模式：$modeText"

        if (rule != null) {
            val history = GuardianEventStore(this).getGrantHistory(targetPackage, now)
            val totalRem = (rule.dailyUnlockLimit - history.todayTotalGrants).coerceAtLeast(0)
            val entPart = if (rule.allowsEntertainmentQuota()) {
                val entRem = (rule.dailyEntertainmentQuota - history.todayEntertainmentGrants).coerceAtLeast(0)
                " | 今日娱乐配额：$entRem/${rule.dailyEntertainmentQuota}（每次≤${rule.entertainmentMaxMinutes}分钟）"
            } else {
                ""
            }
            quotaInfoView.text =
                "今日任务放行剩余：$totalRem/${rule.dailyUnlockLimit}（单次≤${rule.maxSingleSessionMinutes}分钟，冷却${rule.cooldownMinutes}分钟）$entPart\n" +
                    "睡眠保护窗口：${constitution.sleepProtection.formatWindow()}"
            populateQuickChips(rule)
        } else {
            quotaInfoView.text = "当前宪法未限制此应用，可直接打开。"
            chipGroup.removeAllViews()
        }

        val alertCard = alertBannerView.tag as View
        val insideNow = PolicyEngine().isInsideSleepWindow(constitution.sleepProtection, now)
        when {
            expired -> {
                alertCard.visibility = View.VISIBLE
                alertBannerView.text = "⏰ 本次临时放行时间已到，已自动恢复锁定。如仍未完成任务，请重新说明进展或等待冷却结束。"
            }
            insideNow && !constitution.sleepProtection.allowTempUnlock -> {
                alertCard.visibility = View.VISIBLE
                alertBannerView.text = "🌙 当前处于睡眠保护时段（${constitution.sleepProtection.formatWindow()}），所有娱乐与信息流应用禁止临时放行，请放下手机休息。"
            }
            else -> {
                alertCard.visibility = View.GONE
            }
        }

        val activeGrant = GuardianEnforcementBridge.getActiveGrant(this, targetPackage, now)
        if (activeGrant != null && !insideNow) {
            val leftSec = ((activeGrant.expiresAtMs - now) / 1000L).coerceAtLeast(1L)
            val leftMin = (leftSec + 59L) / 60L
            activeGrantCard.visibility = View.VISIBLE
            activeGrantText.text = "✅ 当前已有生效中的放行（剩余约 $leftMin 分钟）：${activeGrant.taskSummary}"
        } else {
            activeGrantCard.visibility = View.GONE
        }
    }

    private fun populateQuickChips(rule: AppPolicyRule) {
        chipGroup.removeAllViews()
        val presets = buildList {
            if (rule.allowsEntertainmentQuota()) {
                add("正在吃饭，想看 ${rule.entertainmentMaxMinutes.coerceAtMost(20)} 分钟下饭视频")
            }
            if ("purchase" in rule.allowedIntents) {
                add("购买团购/点餐核销")
            }
            if ("search_specific" in rule.allowedIntents) {
                add("搜索一条指定攻略/资料")
            }
            if ("learning" in rule.allowedIntents) {
                add("查学习教程/看网课内容")
            }
            if ("message" in rule.allowedIntents) {
                add("回复重要私信消息")
            }
        }
        for (text in presets) {
            val chip = Chip(this).apply {
                this.text = text
                isCheckable = false
                setOnClickListener {
                    reasonInput.setText(text)
                    reasonInput.setSelection(text.length)
                }
            }
            chipGroup.addView(chip)
        }
    }

    private fun submitReason() {
        val reason = reasonInput.text?.toString()?.trim().orEmpty()
        if (reason.length < 2) {
            Toast.makeText(this, "请至少输入几个字说明具体用途", Toast.LENGTH_SHORT).show()
            return
        }

        val constitution = GuardianEnforcementBridge.getActiveConstitution(this)
        val rule = constitution.appRules[targetPackage]
        if (rule == null) {
            launchTargetAppAndFinish()
            return
        }

        submitBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        decisionCard.visibility = View.GONE

        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val parser = IntentParser(LlmConfigStore(this@GuardianGateActivity))
            val parsed = parser.parse(
                userReason = reason,
                targetAppName = targetAppName,
                failClosedOnError = constitution.failClosedOnLlmError
            )
            val history = GuardianEventStore(this@GuardianGateActivity).getGrantHistory(targetPackage, now)
            val decision = PolicyEngine().evaluate(
                packageName = targetPackage,
                parsedIntent = parsed,
                constitution = constitution,
                history = history,
                nowMs = now
            )

            submitBtn.isEnabled = true
            progressBar.visibility = View.GONE
            decisionCard.visibility = View.VISIBLE

            if (decision.approved) {
                GuardianEnforcementBridge.activateGrant(
                    context = this@GuardianGateActivity,
                    decision = decision,
                    parsedIntent = parsed,
                    packageName = targetPackage,
                    appName = targetAppName,
                    userReason = reason,
                    nowMs = now
                )
                decisionTitle.text = "✅ 已放行 ${decision.grantedMinutes} 分钟"
                decisionBody.text = "${decision.reason}\n识别意图：${parsed.intent}（${parsed.parserMode}）"
                Toast.makeText(
                    this@GuardianGateActivity,
                    "已授权 $targetAppName ${decision.grantedMinutes} 分钟",
                    Toast.LENGTH_SHORT
                ).show()
                launchTargetAppAndFinish()
            } else {
                GuardianEnforcementBridge.recordDeniedEvent(
                    context = this@GuardianGateActivity,
                    packageName = targetPackage,
                    userReason = reason,
                    parsedIntent = parsed,
                    decision = decision,
                    nowMs = now
                )
                decisionTitle.text = "❌ 已拒绝（${decision.ruleHit}）"
                decisionBody.text = "${decision.reason}\n解析方式：${parsed.parserMode} | 识别意图：${parsed.intent}"
            }
        }
    }

    private fun launchTargetAppAndFinish() {
        val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            Toast.makeText(this, "未找到该应用的启动入口：$targetPackage", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun goHomeOrFinish() {
        isResumed = false
        if (activePackage == targetPackage) activePackage = null
        if (!isPreLaunch) {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(home)
        }
        finish()
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "guardian_package_name"
        const val EXTRA_APP_NAME = "guardian_app_name"
        const val EXTRA_INSIDE_SLEEP = "guardian_inside_sleep"
        const val EXTRA_EXPIRED = "guardian_expired"
        const val EXTRA_PRE_LAUNCH = "guardian_pre_launch"

        @Volatile
        var activePackage: String? = null
            private set

        @Volatile
        var isResumed: Boolean = false
            private set
    }
}
