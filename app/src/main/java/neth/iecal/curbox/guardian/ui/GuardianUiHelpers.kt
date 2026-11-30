package neth.iecal.curbox.guardian.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors

internal object GuardianUiHelpers {

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun themeColor(context: Context, attrRes: Int, fallback: Int = 0xFF016B5D.toInt()): Int =
        MaterialColors.getColor(context, attrRes, fallback)

    fun createScrollRoot(
        context: Context,
        bottomInsetDp: Int = 88
    ): Pair<NestedScrollView, LinearLayout> {
        val scroll = NestedScrollView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(themeColor(context, android.R.attr.colorBackground, 0xFFF5FBF8.toInt()))
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(context, 16)
            setPadding(pad, pad, pad, dp(context, bottomInsetDp))
        }
        scroll.addView(
            col,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return scroll to col
    }

    fun wrapWithWindowInsets(scrollView: NestedScrollView): FrameLayout {
        val ctx = scrollView.context
        scrollView.isFillViewport = true
        val wrapper = FrameLayout(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(themeColor(ctx, android.R.attr.colorBackground, 0xFFF5FBF8.toInt()))
        }
        wrapper.addView(
            scrollView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        ViewCompat.setOnApplyWindowInsetsListener(wrapper) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                maxOf(systemBars.bottom, ime.bottom)
            )
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(wrapper)
        return wrapper
    }

    fun createCard(
        context: Context,
        containerColorAttr: Int = com.google.android.material.R.attr.colorSurfaceContainerLow
    ): Pair<MaterialCardView, LinearLayout> {
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
            radius = dp(context, 16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(context, 1)
            setStrokeColor(ColorStateList.valueOf(themeColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC9C5.toInt())))
            setCardBackgroundColor(themeColor(context, containerColorAttr, 0xFFEFF5F2.toInt()))
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(context, 16)
            setPadding(p, p, p, p)
        }
        card.addView(inner)
        return card to inner
    }

    fun titleText(context: Context, text: String, sp: Float = 17f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sp
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(themeColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt()))
        }

    fun bodyText(context: Context, text: String, sp: Float = 13.5f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sp
            setLineSpacing(dp(context, 3).toFloat(), 1f)
            setTextColor(themeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4946.toInt()))
        }

    fun tonalButton(context: Context, label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(context).apply {
            text = label
            gravity = Gravity.CENTER
            backgroundTintList = ColorStateList.valueOf(
                themeColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFCDE8E1.toInt())
            )
            setTextColor(
                themeColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF06201B.toInt())
            )
            setOnClickListener { onClick() }
        }

    fun primaryButton(context: Context, label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(context).apply {
            text = label
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }

    fun outlinedButton(context: Context, label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }
}
