package neth.iecal.curbox.guardian

import neth.iecal.curbox.guardian.focus.ActiveFocusSession
import neth.iecal.curbox.guardian.focus.FocusSessionEvaluator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianFocusManagerTest {

    @Test
    fun blocksDistractionAppsWhileFocusingAndAllowsEssentials() {
        val now = 1_700_000_000_000L
        val session = ActiveFocusSession(
            startedAtMs = now - 60_000L,
            endsAtMs = now + 20 * 60_000L,
            durationMinutes = 25,
            enableDnd = true,
            allowWechat = true
        )

        assertTrue(
            FocusSessionEvaluator.shouldBlock(
                session = session,
                packageName = "tv.danmaku.bili",
                nowMs = now,
                guardianPackage = "com.guardian.app",
                defaultLauncher = "com.miui.home",
                currentIme = "com.xiaomi.type"
            )
        )

        // Whitelisted essentials never blocked
        assertFalse(
            FocusSessionEvaluator.shouldBlock(
                session = session,
                packageName = "com.miui.home",
                nowMs = now,
                guardianPackage = "com.guardian.app",
                defaultLauncher = "com.miui.home",
                currentIme = "com.xiaomi.type"
            )
        )
        assertFalse(
            FocusSessionEvaluator.shouldBlock(
                session = session,
                packageName = FocusSessionEvaluator.PKG_WECHAT,
                nowMs = now,
                guardianPackage = "com.guardian.app",
                defaultLauncher = "com.miui.home",
                currentIme = "com.xiaomi.type"
            )
        )

        // Blocking WeChat when allowWechat=false
        assertTrue(
            FocusSessionEvaluator.shouldBlock(
                session = session.copy(allowWechat = false),
                packageName = FocusSessionEvaluator.PKG_WECHAT,
                nowMs = now,
                guardianPackage = "com.guardian.app",
                defaultLauncher = "com.miui.home",
                currentIme = "com.xiaomi.type"
            )
        )
    }

    @Test
    fun expiredSessionDoesNotBlockApps() {
        val now = 1_700_000_000_000L
        val expired = ActiveFocusSession(
            startedAtMs = now - 30 * 60_000L,
            endsAtMs = now,
            durationMinutes = 30,
            enableDnd = false,
            allowWechat = true
        )

        assertFalse(
            FocusSessionEvaluator.shouldBlock(
                session = expired,
                packageName = "com.xingin.xhs",
                nowMs = now,
                guardianPackage = "com.guardian.app",
                defaultLauncher = "com.miui.home",
                currentIme = null
            )
        )
    }
}
