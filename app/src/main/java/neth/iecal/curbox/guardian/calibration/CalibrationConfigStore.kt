package neth.iecal.curbox.guardian.calibration

import android.content.Context
import androidx.core.content.edit

object CalibrationConfigStore {

    private const val PREFS_NAME = "guardian_calibration_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_OBSERVE_ONLY = "observe_only_mode"
    private const val KEY_ESM_NOTIFY = "esm_notify_enabled"
    private const val KEY_ESM_MIN_SEC = "esm_min_session_sec"
    private const val KEY_USE_FLOATING_OVERLAY = "use_floating_overlay"
    private const val KEY_PREFS_VERSION = "prefs_version"
    private const val CURRENT_PREFS_VERSION = 2

    @Volatile
    private var cached: CalibrationConfig? = null

    fun load(context: Context): CalibrationConfig {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val version = prefs.getInt(KEY_PREFS_VERSION, 1)
        var minSec = prefs.getInt(KEY_ESM_MIN_SEC, 10)
        if (version < CURRENT_PREFS_VERSION) {
            if (minSec == 45) {
                minSec = 10
            }
            prefs.edit {
                putInt(KEY_ESM_MIN_SEC, minSec.coerceIn(5, 600))
                putInt(KEY_PREFS_VERSION, CURRENT_PREFS_VERSION)
            }
        }
        return CalibrationConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            observeOnlyMode = prefs.getBoolean(KEY_OBSERVE_ONLY, false),
            esmNotifyEnabled = prefs.getBoolean(KEY_ESM_NOTIFY, true),
            esmMinSessionSeconds = minSec.coerceIn(5, 600),
            useFloatingOverlay = prefs.getBoolean(KEY_USE_FLOATING_OVERLAY, false)
        ).also { cached = it }
    }

    fun save(context: Context, config: CalibrationConfig) {
        val normalized = config.copy(esmMinSessionSeconds = config.esmMinSessionSeconds.coerceIn(5, 600))
        cached = normalized
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_ENABLED, normalized.enabled)
            putBoolean(KEY_OBSERVE_ONLY, normalized.observeOnlyMode)
            putBoolean(KEY_ESM_NOTIFY, normalized.esmNotifyEnabled)
            putInt(KEY_ESM_MIN_SEC, normalized.esmMinSessionSeconds)
            putBoolean(KEY_USE_FLOATING_OVERLAY, normalized.useFloatingOverlay)
            putInt(KEY_PREFS_VERSION, CURRENT_PREFS_VERSION)
        }
    }

    fun isObserveOnlyMode(context: Context): Boolean = load(context).observeOnlyMode
}
