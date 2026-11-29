package neth.iecal.curbox.guardian.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import neth.iecal.curbox.guardian.focus.GuardianFocusManager
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.primaryButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.tonalButton
import neth.iecal.curbox.utils.DndHelper

class GuardianFocusFragment : Fragment() {

    private lateinit var heroTitle: TextView
    private lateinit var countdownView: TextView
    private lateinit var statusBody: TextView
    private lateinit var setupContainer: LinearLayout
    private lateinit var durationInput: TextInputEditText
    private lateinit var dndSwitch: MaterialSwitch
    private lateinit var wechatSwitch: MaterialSwitch
    private lateinit var actionBtn: MaterialButton

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (!isAdded) return
            renderFocusState()
            tickerHandler.postDelayed(this, 1000L)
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
        heroTitle = titleText(ctx, "专注锁屏模式", 20f)
        heroBox.addView(heroTitle)

        countdownView = titleText(ctx, "25 分钟", 38f).apply {
            gravity = Gravity.START
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 4))
        }
        heroBox.addView(countdownView)

        statusBody = bodyText(ctx, "", 13.5f)
        heroBox.addView(statusBody)
        col.addView(heroCard)

        val (ctrlCard, ctrlBox) = createCard(ctx)
        setupContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        setupContainer.addView(titleText(ctx, "快速选择专注时长", 16f))

        val chips = ChipGroup(ctx).apply {
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
        }
        val presets = listOf(15, 25, 45, 60, 90)
        for (m in presets) {
            chips.addView(Chip(ctx).apply {
                text = "${m}分钟"
                isCheckable = false
                setOnClickListener {
                    durationInput.setText(m.toString())
                    durationInput.setSelection(durationInput.text?.length ?: 0)
                    countdownView.text = "$m 分钟"
                }
            })
        }
        setupContainer.addView(chips)

        val til = TextInputLayout(ctx).apply {
            hint = "自定义分钟数（1~240）"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        durationInput = TextInputEditText(til.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("25")
        }
        til.addView(durationInput)
        setupContainer.addView(til)

        dndSwitch = MaterialSwitch(ctx).apply {
            text = "专注期间自动开启系统「勿扰模式」"
            isChecked = DndHelper.hasDndAccess(ctx)
            setPadding(0, dp(ctx, 10), 0, dp(ctx, 4))
            setOnCheckedChangeListener { buttonView, isChecked ->
                if (isChecked && !DndHelper.hasDndAccess(ctx)) {
                    buttonView.isChecked = false
                    DndHelper.ensureDndAccess(ctx)
                }
            }
        }
        setupContainer.addView(dndSwitch)

        wechatSwitch = MaterialSwitch(ctx).apply {
            text = "专注期间允许使用「微信」（方便接收重要消息）"
            isChecked = true
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        }
        setupContainer.addView(wechatSwitch)

        ctrlBox.addView(setupContainer)

        actionBtn = primaryButton(ctx, "一键开启专注锁屏") {
            val active = GuardianFocusManager.getActiveSession(ctx)
            if (active != null) {
                MaterialAlertDialogBuilder(ctx)
                    .setTitle("结束当前专注？")
                    .setMessage("提前结束将解除专注锁屏并关闭勿扰。")
                    .setPositiveButton("确定结束") { _, _ ->
                        GuardianFocusManager.stopFocusEarly(ctx)
                        renderFocusState()
                    }
                    .setNegativeButton("继续专注", null)
                    .show()
            } else {
                val mins = durationInput.text?.toString()?.trim()?.toIntOrNull()
                if (mins == null || mins !in 1..240) {
                    Toast.makeText(ctx, "请输入 1 到 240 之间的分钟数", Toast.LENGTH_SHORT).show()
                    return@primaryButton
                }
                GuardianFocusManager.startFocus(
                    context = ctx,
                    durationMinutes = mins,
                    enableDnd = dndSwitch.isChecked,
                    allowWechat = wechatSwitch.isChecked
                )
                Toast.makeText(ctx, "已开启 $mins 分钟专注锁屏，结束时将响铃并推送通知", Toast.LENGTH_SHORT).show()
                renderFocusState()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 6) }
        }
        ctrlBox.addView(actionBtn)
        col.addView(ctrlCard)

        val (sysCard, sysBox) = createCard(ctx)
        sysBox.addView(titleText(ctx, "小米系统原生联动入口", 16f))
        sysBox.addView(
            bodyText(
                ctx,
                "提示：实测 HyperOS 4 已隐藏旧版「小米专注模式」入口并限制系统签名调用；下方可直达系统原生的「勿扰模式」与「设备使用限制」。",
                12.5f
            ).apply { setPadding(0, dp(ctx, 4), 0, dp(ctx, 10)) }
        )
        sysBox.addView(tonalButton(ctx, "打开系统「勿扰模式」设置") {
            launchAction("android.settings.ZEN_MODE_SETTINGS", "无法打开系统勿扰设置")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 6) }
        })
        sysBox.addView(outlinedButton(ctx, "打开小米「设备使用限制」") {
            launchAction("com.xiaomi.misettings.screentime.device.limit", "无法打开小米设备使用限制")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 6) }
        })
        sysBox.addView(outlinedButton(ctx, "打开小米「健康使用手机」主页") {
            launchAction("com.xiaomi.misettings.healthy.home", "无法打开小米健康使用手机")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        col.addView(sysCard)

        return scroll
    }

    override fun onResume() {
        super.onResume()
        renderFocusState()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.postDelayed(tickerRunnable, 1000L)
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
    }

    private fun renderFocusState() {
        val ctx = context ?: return
        val now = System.currentTimeMillis()
        val session = GuardianFocusManager.getActiveSession(ctx, now)
        if (session != null) {
            val leftSec = ((session.endsAtMs - now) / 1000L).coerceAtLeast(0L)
            heroTitle.text = "🔥 正在专注锁屏中"
            countdownView.text = "%02d:%02d".format(leftSec / 60L, leftSec % 60L)
            val dndNote = if (session.enableDnd) "已联动勿扰" else "未开勿扰"
            val wcNote = if (session.allowWechat) "允许微信" else "微信也锁定"
            statusBody.text = "目标时长：${session.durationMinutes} 分钟 · $dndNote · $wcNote\n到期将响铃、震动并发送高优先级完成提醒。"
            setupContainer.visibility = View.GONE
            actionBtn.text = "提前结束本次专注"
        } else {
            val mins = durationInput.text?.toString()?.trim()?.toIntOrNull() ?: 25
            heroTitle.text = "🎯 极简专注锁屏（替代 Curbox 专注）"
            countdownView.text = "$mins 分钟"
            statusBody.text = "开启后除电话、相机、设置${if (wechatSwitch.isChecked) "、微信" else ""}等必要功能外，其余娱乐/社交 App 将被立即锁屏。"
            setupContainer.visibility = View.VISIBLE
            actionBtn.text = "一键开启专注锁屏"
        }
    }

    private fun launchAction(action: String, failMsg: String) {
        val ctx = context ?: return
        runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(ctx, failMsg, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val FRAGMENT_ID = "guardian_focus"
    }
}
