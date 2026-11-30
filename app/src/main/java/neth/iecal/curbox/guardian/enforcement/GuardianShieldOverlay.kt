package neth.iecal.curbox.guardian.enforcement

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Instant opaque overlay curtain drawn in <16ms over the launching target app (or launcher)
 * while [neth.iecal.curbox.guardian.ui.GuardianGateActivity] /
 * [neth.iecal.curbox.guardian.ui.GuardianFocusLockActivity] finishes cold-starting or bringing
 * itself to the front. Eliminates the flash of feed content during activity transition.
 */
object GuardianShieldOverlay {

    private const val AUTO_DISMISS_MS = 1500L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: View? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var cachedContext: Context? = null

    private val autoDismissRunnable = Runnable {
        dismiss(cachedContext)
    }

    fun show(
        context: Context,
        appLabel: String,
        title: String = "🛡️ AI Digital Guardian 正在核验目的",
        subtitlePrefix: String = "受控应用"
    ) {
        val appCtx = context.applicationContext
        if (!Settings.canDrawOverlays(appCtx)) return

        val showAction = Runnable {
            showOnMainThread(appCtx, appLabel, title, subtitlePrefix)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showAction.run()
        } else {
            mainHandler.post(showAction)
        }
    }

    fun dismiss(context: Context? = null) {
        val dismissAction = Runnable {
            mainHandler.removeCallbacks(autoDismissRunnable)
            val view = overlayView ?: return@Runnable
            val ctx = context?.applicationContext ?: cachedContext ?: view.context.applicationContext
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            runCatching {
                if (view.isAttachedToWindow) {
                    wm?.removeViewImmediate(view)
                }
            }.onFailure {
                runCatching { wm?.removeView(view) }
            }
            overlayView = null
            titleView = null
            subtitleView = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissAction.run()
        } else {
            mainHandler.post(dismissAction)
        }
    }

    private fun showOnMainThread(
        appCtx: Context,
        appLabel: String,
        title: String,
        subtitlePrefix: String
    ) {
        cachedContext = appCtx
        mainHandler.removeCallbacks(autoDismissRunnable)
        mainHandler.postDelayed(autoDismissRunnable, AUTO_DISMISS_MS)

        val safeLabel = appLabel.ifBlank { "受控应用" }
        val existing = overlayView
        if (existing != null && existing.isAttachedToWindow) {
            titleView?.text = title
            subtitleView?.text = "$subtitlePrefix：$safeLabel\n正在唤起守门人拦截界面…"
            return
        }

        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

        val container = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF0F1816"))
            isClickable = true
            isFocusable = false
            val pad = dp(appCtx, 32)
            setPadding(pad, pad, pad, pad)
        }

        val heading = TextView(appCtx).apply {
            text = title
            setTextColor(Color.parseColor("#FFEBF7F3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(appCtx).apply {
            text = "$subtitlePrefix：$safeLabel\n正在唤起守门人拦截界面…"
            setTextColor(Color.parseColor("#FFA9C7BF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, dp(appCtx, 12), 0, 0)
        }

        container.addView(heading)
        container.addView(subtitle)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.CENTER
        }

        runCatching {
            wm.addView(container, params)
            overlayView = container
            titleView = heading
            subtitleView = subtitle
        }
    }

    private fun dp(ctx: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            ctx.resources.displayMetrics
        ).toInt()
}
