package neth.iecal.curbox.guardian.enforcement

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

class GuardianActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REVOKE_GRANT) {
            val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: return
            val revoked = GuardianEnforcementBridge.revokeGrant(context, pkg)
            if (revoked) {
                Toast.makeText(context, "已提前结束配额并恢复锁定", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val ACTION_REVOKE_GRANT = "com.guardian.app.action.REVOKE_GRANT"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
    }
}
