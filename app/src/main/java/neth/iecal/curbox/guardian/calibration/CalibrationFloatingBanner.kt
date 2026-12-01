package neth.iecal.curbox.guardian.calibration

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Compact top-of-screen floating overlay banner with 3 one-tap ESM rating buttons
 * (`✅ 必要 L0`, `☕ 休闲 L1`, `🕳️ 刷屏 L2`) shown when the user exits a tracked app.
 * Avoids HyperOS system notification shade collapsing action buttons.
 */
object CalibrationFloatingBanner {
    private const val TAG = "CalibrationFloatingBanner"
    private const val AUTO_DISMISS_MS = 12_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var dismissRunnable: Runnable? = null

    private data class TagChoice(
        val code: String,
        val label: String,
        val bgColor: Int,
        val strokeColor: Int,
        val textColor: Int
    )

    private val tagChoices = listOf(
        TagChoice("L0", "✅ 必要 L0", 0xFF1D3B2A.toInt(), 0xFF4CAF50.toInt(), 0xFFD9FFE4.toInt()),
        TagChoice("L1", "☕ 休闲 L1", 0xFF3E3018.toInt(), 0xFFFFB74D.toInt(), 0xFFFFE7C2.toInt()),
        TagChoice("L2", "🕳️ 刷屏 L2", 0xFF452024.toInt(), 0xFFEF5350.toInt(), 0xFFFFD6D9.toInt())
    )

    fun show(context: Context, sessionId: Long, session: CalibrationSession) {
        val appCtx = context.applicationContext
        if (!Settings.canDrawOverlays(appCtx)) return
        mainHandler.post { showOnMain(appCtx, sessionId, session) }
    }

    fun showTest(context: Context) {
        val sample = CalibrationSession(
            id = 0L,
            packageName = "com.xingin.xhs",
            appName = "测试 · 小红书",
            startMs = System.currentTimeMillis() - 25_000L,
            endMs = System.currentTimeMillis(),
            durationSec = 25,
            toolSec = 15,
            detailSec = 0,
            feedSec = 10,
            shortVideoSec = 0,
            surfaceSummary = "🌊 小红书首页瀑布流 10秒 → 🔍 小红书搜索 15秒",
            segments = emptyList(),
            esmLabel = "",
            source = "test"
        )
        show(context, 0L, sample)
    }

    @Suppress("UNUSED_PARAMETER")
    fun dismiss(context: Context? = null) {
        mainHandler.post { dismissOnMain() }
    }

    private fun showOnMain(appCtx: Context, sessionId: Long, session: CalibrationSession) {
        dismissOnMain()
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm

        val outer = FrameLayout(appCtx).apply {
            setPadding(dp(appCtx, 12), dp(appCtx, 8), dp(appCtx, 12), dp(appCtx, 4))
        }

        val card = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(appCtx, 14), dp(appCtx, 12), dp(appCtx, 14), dp(appCtx, 12))
            elevation = dp(appCtx, 10).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(appCtx, 18).toFloat()
                setColor(0xF2162220.toInt())
                setStroke(dp(appCtx, 1), 0xFF2C443F.toInt())
            }
        }

        val headerRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val durText = CalibrationAnalyzer.formatDurationSec(session.durationSec)
        val titleView = TextView(appCtx).apply {
            text = "🧪 ${session.appName} · $durText"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val closeBtn = TextView(appCtx).apply {
            text = "✕"
            setTextColor(0xFFB5C7C3.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            contentDescription = "关闭打标悬浮条"
            setPadding(dp(appCtx, 10), dp(appCtx, 2), dp(appCtx, 6), dp(appCtx, 2))
            setOnClickListener { dismissOnMain() }
        }

        headerRow.addView(titleView)
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        val summaryView = TextView(appCtx).apply {
            text = session.surfaceSummary.ifBlank { "刚退出 ${session.appName}，这段算哪类？" }
            setTextColor(0xFFB8CCC7.toInt())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(appCtx, 4)
                bottomMargin = dp(appCtx, 10)
            }
        }
        card.addView(summaryView)

        val buttonRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        tagChoices.forEachIndexed { index, choice ->
            val btn = TextView(appCtx).apply {
                text = choice.label
                setTextColor(choice.textColor)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(appCtx, 6), dp(appCtx, 9), dp(appCtx, 6), dp(appCtx, 9))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(appCtx, 12).toFloat()
                    setColor(choice.bgColor)
                    setStroke(dp(appCtx, 1), choice.strokeColor)
                }
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (index < tagChoices.lastIndex) marginEnd = dp(appCtx, 8)
                }
                setOnClickListener {
                    handleTagClick(appCtx, sessionId, choice)
                }
            }
            buttonRow.addView(btn)
        }
        card.addView(buttonRow)

        outer.addView(
            card,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }

        try {
            wm.addView(outer, params)
            rootView = outer
            val runnable = Runnable { dismissOnMain() }
            dismissRunnable = runnable
            mainHandler.postDelayed(runnable, AUTO_DISMISS_MS)
            Log.d(TAG, "Showing floating ESM banner sessionId=$sessionId app=${session.appName}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to add floating ESM banner", e)
            rootView = null
        }
    }

    private fun handleTagClick(appCtx: Context, sessionId: Long, choice: TagChoice) {
        dismissOnMain()
        if (sessionId <= 0L) {
            Toast.makeText(appCtx, "测试打标已点击：${choice.label}", Toast.LENGTH_SHORT).show()
            return
        }
        ioScope.launch {
            val saved = CalibrationStore(appCtx).updateEsmLabel(sessionId, choice.code)
            withContext(Dispatchers.Main) {
                val msg = if (saved) {
                    "已标定为 ${choice.label}"
                } else {
                    "标定保存失败"
                }
                Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun dismissOnMain() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val view = rootView ?: return
        rootView = null
        try {
            windowManager?.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }
}
