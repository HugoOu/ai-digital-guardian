package neth.iecal.curbox.guardian.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import neth.iecal.curbox.guardian.focus.GuardianFocusManager
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.bodyText
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createCard
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.createScrollRoot
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.dp
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.outlinedButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.primaryButton
import neth.iecal.curbox.guardian.ui.GuardianUiHelpers.titleText

class GuardianFocusLockActivity : AppCompatActivity() {

    private var blockedPackage: String = ""
    private var blockedAppName: String = ""

    private lateinit var countdownText: TextView
    private lateinit var blockedLabelText: TextView

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!updateCountdown()) return
            tickerHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { goHomeAndFinish() }

        val (scroll, col) = createScrollRoot(this, bottomInsetDp = 16)
        col.gravity = Gravity.CENTER_HORIZONTAL

        val (_, cardBox) = createCard(this, com.google.android.material.R.attr.colorPrimaryContainer)
            .also { (card, _) -> col.addView(card) }
        cardBox.addView(titleText(this, "🔒 专注锁屏守护中", 22f))
        blockedLabelText = bodyText(this, "", 14f).apply {
            setPadding(0, dp(this@GuardianFocusLockActivity, 8), 0, dp(this@GuardianFocusLockActivity, 12))
        }
        cardBox.addView(blockedLabelText)

        countdownText = titleText(this, "00:00", 44f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@GuardianFocusLockActivity, 12), 0, dp(this@GuardianFocusLockActivity, 16))
        }
        cardBox.addView(countdownText)
        cardBox.addView(bodyText(this, "当前处于专注时段，非白名单娱乐/社交应用已被暂时锁屏。结束时将响铃与通知提醒。", 13.5f))

        col.addView(primaryButton(this, "回到桌面继续专注") {
            goHomeAndFinish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@GuardianFocusLockActivity, 16) }
        })

        col.addView(outlinedButton(this, "紧急提前退出专注") {
            MaterialAlertDialogBuilder(this)
                .setTitle("确定要提前结束专注吗？")
                .setMessage("提前退出将立即解除当前专注锁屏并恢复勿扰状态。")
                .setPositiveButton("确定退出") { _, _ ->
                    GuardianFocusManager.stopFocusEarly(this)
                    Toast.makeText(this, "已结束当前专注", Toast.LENGTH_SHORT).show()
                    finish()
                }
                .setNegativeButton("继续专注", null)
                .show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(this@GuardianFocusLockActivity, 10) }
        })

        setContentView(GuardianUiHelpers.wrapWithWindowInsets(scroll))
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
        tickerHandler.removeCallbacks(ticker)
        ticker.run()
    }

    override fun onPause() {
        super.onPause()
        isResumed = false
        tickerHandler.removeCallbacks(ticker)
    }

    private fun applyIntent(i: Intent) {
        blockedPackage = i.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
        blockedAppName = i.getStringExtra(EXTRA_APP_NAME).orEmpty().ifBlank { blockedPackage }
        blockedLabelText.text = if (blockedAppName.isNotBlank()) {
            "已拦截非白名单应用：$blockedAppName"
        } else {
            "请放下手机，保持专注"
        }
        updateCountdown()
    }

    private fun updateCountdown(): Boolean {
        val now = System.currentTimeMillis()
        val session = GuardianFocusManager.getActiveSession(this, now)
        if (session == null) {
            finish()
            return false
        }
        val leftSec = ((session.endsAtMs - now) / 1000L).coerceAtLeast(0L)
        countdownText.text = "%02d:%02d".format(leftSec / 60L, leftSec % 60L)
        return true
    }

    private fun goHomeAndFinish() {
        isResumed = false
        startActivity(Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        })
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "focus_blocked_pkg"
        const val EXTRA_APP_NAME = "focus_blocked_app"

        @Volatile
        var isResumed: Boolean = false
            private set
    }
}
