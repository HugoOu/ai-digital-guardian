package neth.iecal.curbox.guardian.enforcement

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import neth.iecal.curbox.guardian.calibration.CalibrationStore

class GuardianActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REVOKE_GRANT -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: return
                val revoked = GuardianEnforcementBridge.revokeGrant(context, pkg)
                if (revoked) {
                    Toast.makeText(context, "已提前结束配额并恢复锁定", Toast.LENGTH_SHORT).show()
                }
            }
            ACTION_TAG_CALIBRATION -> {
                val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
                val label = intent.getStringExtra(EXTRA_ESM_LABEL).orEmpty()
                val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                if (label.isNotBlank()) {
                    if (sessionId > 0L) {
                        CalibrationStore(context).updateEsmLabel(sessionId, label)
                        Toast.makeText(context, "已标注为 $label", Toast.LENGTH_SHORT).show()
                    } else if (sessionId == 0L) {
                        Toast.makeText(context, "测试打标已点击：$label", Toast.LENGTH_SHORT).show()
                    }
                    if (notifId > 0) {
                        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        nm?.cancel(notifId)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_REVOKE_GRANT = "com.guardian.app.action.REVOKE_GRANT"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"

        const val ACTION_TAG_CALIBRATION = "com.guardian.app.action.TAG_CALIBRATION"
        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_ESM_LABEL = "extra_esm_label"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
