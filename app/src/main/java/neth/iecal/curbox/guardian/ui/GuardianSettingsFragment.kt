package neth.iecal.curbox.guardian.ui

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.guardian.audit.GuardianEventStore
import neth.iecal.curbox.guardian.llm.IntentParser
import neth.iecal.curbox.guardian.llm.LlmConfig
import neth.iecal.curbox.guardian.llm.LlmConfigStore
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

class GuardianSettingsFragment : Fragment() {

    private lateinit var baseUrlInput: TextInputEditText
    private lateinit var modelInput: TextInputEditText
    private lateinit var apiKeyInput: TextInputEditText
    private lateinit var fallbackSwitch: MaterialSwitch
    private lateinit var testResultText: TextView
    private lateinit var logsText: TextView

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val (scroll, col) = createScrollRoot(ctx)
        val store = LlmConfigStore(ctx)
        val cfg = store.load()

        val (llmCard, llmBox) = createCard(ctx)
        llmBox.addView(titleText(ctx, "🤖 模型与意图解析配置（OpenCode Go）", 17f))
        llmBox.addView(bodyText(ctx, "大模型仅负责提取意图 JSON，放行与冷却时长仍由本地数字宪法强制仲裁。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 10))
        })

        fun addField(hintText: String, value: String, password: Boolean = false): TextInputEditText {
            val til = TextInputLayout(ctx).apply {
                hint = hintText
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                if (password) {
                    endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 8) }
            }
            val edit = TextInputEditText(til.context).apply {
                setText(value)
                inputType = if (password) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                }
            }
            til.addView(edit)
            llmBox.addView(til)
            return edit
        }

        baseUrlInput = addField("Base URL", cfg.baseUrl)
        modelInput = addField("Model（默认 glm-5.3-flash）", cfg.model)
        apiKeyInput = addField("API Key（OpenCode Go Key）", cfg.apiKey, password = true)

        fallbackSwitch = MaterialSwitch(ctx).apply {
            text = "允许离线关键词回退（调试用；生产建议保持关闭以执行 Fail-Closed）"
            isChecked = cfg.allowLocalRuleFallback
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 8))
        }
        llmBox.addView(fallbackSwitch)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val saveBtn = primaryButton(ctx, "保存模型配置") {
            store.save(readUiConfig())
            Toast.makeText(ctx, "已保存 OpenCode Go 配置", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 8)
            }
        }
        val testBtn = tonalButton(ctx, "测试连通性") {
            store.save(readUiConfig())
            testResultText.text = "正在请求模型…"
            viewLifecycleOwner.lifecycleScope.launch {
                val (ok, msg) = IntentParser(store).testConnection()
                testResultText.text = if (ok) "✅ 连接成功：$msg" else "❌ $msg"
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnRow.addView(saveBtn)
        btnRow.addView(testBtn)
        llmBox.addView(btnRow)

        testResultText = bodyText(ctx, "会话 ID：${store.getOrCreateSessionId()}", 12.5f).apply {
            setPadding(0, dp(ctx, 8), 0, 0)
        }
        llmBox.addView(testResultText)
        col.addView(llmCard)

        val (logCard, logBox) = createCard(ctx)
        logBox.addView(titleText(ctx, "📜 近期审计日志", 17f))
        val logBtnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(ctx, 8)
                bottomMargin = dp(ctx, 8)
            }
        }
        logBtnRow.addView(outlinedButton(ctx, "刷新日志") { renderLogs() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 8)
            }
        })
        logBtnRow.addView(tonalButton(ctx, "导出 JSONL") {
            val outFile = GuardianEventStore(ctx).exportJsonl()
            Toast.makeText(ctx, "已导出：${outFile.absolutePath}", Toast.LENGTH_LONG).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        logBox.addView(logBtnRow)

        logsText = bodyText(ctx, "", 12.5f)
        logBox.addView(logsText)
        col.addView(logCard)

        val (aboutCard, aboutBox) = createCard(ctx)
        aboutBox.addView(titleText(ctx, "ℹ️ 关于 AI Digital Guardian v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", 16f))
        aboutBox.addView(bodyText(ctx, "基于开源项目 Curbox (nethical6/curbox, GPL-3.0) 深度融合改造。\n单进程实时守卫、可验证健康自检、防午夜跨日冷却漏洞、严格政策比较器与结构化意图拦截。", 13f).apply {
            setPadding(0, dp(ctx, 4), 0, 0)
        })
        col.addView(aboutCard)

        return scroll
    }

    override fun onResume() {
        super.onResume()
        renderLogs()
    }

    private fun readUiConfig(): LlmConfig = LlmConfig(
        baseUrl = baseUrlInput.text?.toString()?.trim().orEmpty().ifBlank { LlmConfig.DEFAULT_BASE_URL },
        apiKey = apiKeyInput.text?.toString()?.trim().orEmpty(),
        model = modelInput.text?.toString()?.trim().orEmpty().ifBlank { LlmConfig.DEFAULT_MODEL },
        allowLocalRuleFallback = fallbackSwitch.isChecked
    )

    private fun renderLogs() {
        val ctx = context ?: return
        val events = GuardianEventStore(ctx).listRecent(30)
        if (events.isEmpty()) {
            logsText.text = "暂无拦截/放行审计记录。"
            return
        }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        logsText.text = events.joinToString("\n\n") { e ->
            val mark = if (e.approved) "✅ 放行 ${e.grantedMinutes}m" else "⛔ ${e.policyRuleHit}"
            "[${fmt.format(Date(e.timestampMs))}] ${e.packageName} · $mark\n" +
                "理由：${e.userReason}\n" +
                "摘要：${e.taskSummary} (${e.intent} / ${e.parserMode})"
        }
    }

    companion object {
        const val FRAGMENT_ID = "guardian_settings"
    }
}
