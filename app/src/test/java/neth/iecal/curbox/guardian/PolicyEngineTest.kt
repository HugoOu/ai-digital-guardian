package neth.iecal.curbox.guardian

import neth.iecal.curbox.guardian.audit.GuardianEvent
import neth.iecal.curbox.guardian.audit.InMemoryGrantHistoryStore
import neth.iecal.curbox.guardian.llm.ParsedIntent
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.GrantHistorySummary
import neth.iecal.curbox.guardian.policy.PolicyEngine
import neth.iecal.curbox.guardian.policy.SleepProtectionRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PolicyEngineTest {

    private val engine = PolicyEngine()
    private val tz = TimeZone.getTimeZone("Asia/Shanghai")
    private val constitution = DigitalConstitution()

    private fun atTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(tz).apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun bilibiliMealtimeEntertainmentAllowsUpToQuotaThenBlocks() {
        val mealIntent = ParsedIntent(
            intent = "limited_entertainment",
            taskSummary = "吃午饭看下饭视频",
            requestedMinutes = 20,
            isSpecificTask = true,
            parserMode = "llm"
        )
        val noon = atTime(2026, Calendar.NOVEMBER, 28, 12, 15)

        val d1 = engine.evaluate(
            DigitalConstitution.PKG_BILIBILI,
            mealIntent,
            constitution,
            GrantHistorySummary(todayTotalGrants = 0, todayEntertainmentGrants = 0, lastGrantTimestampMs = null),
            nowMs = noon,
            timeZone = tz
        )
        assertTrue(d1.approved)
        assertEquals("APPROVED_ENTERTAINMENT_QUOTA", d1.ruleHit)
        assertEquals(20, d1.grantedMinutes)
        assertTrue(d1.consumedEntertainmentQuota)

        val d3 = engine.evaluate(
            DigitalConstitution.PKG_BILIBILI,
            mealIntent,
            constitution,
            GrantHistorySummary(
                todayTotalGrants = 2,
                todayEntertainmentGrants = 2,
                lastGrantTimestampMs = noon - 60 * 60_000L
            ),
            nowMs = noon,
            timeZone = tz
        )
        assertFalse(d3.approved)
        assertEquals("ENTERTAINMENT_QUOTA_EXCEEDED", d3.ruleHit)
    }

    @Test
    fun taskOnlyAppsRejectLimitedEntertainmentAndCapGrantedMinutes() {
        val mealIntent = ParsedIntent(
            intent = "limited_entertainment",
            taskSummary = "吃饭看视频放松",
            requestedMinutes = 20,
            isSpecificTask = true,
            parserMode = "llm"
        )
        val noon = atTime(2026, Calendar.NOVEMBER, 28, 12, 15)
        val denied = engine.evaluate(
            DigitalConstitution.PKG_DOUYIN,
            mealIntent,
            constitution,
            GrantHistorySummary(0, 0, null),
            nowMs = noon,
            timeZone = tz
        )
        assertFalse(denied.approved)
        assertEquals("ENTERTAINMENT_NOT_ALLOWED", denied.ruleHit)

        val taskIntent = ParsedIntent(
            intent = "purchase",
            taskSummary = "购买餐厅团购券",
            requestedMinutes = 15,
            isSpecificTask = true,
            parserMode = "llm"
        )
        val approved = engine.evaluate(
            DigitalConstitution.PKG_DOUYIN,
            taskIntent,
            constitution,
            GrantHistorySummary(0, 0, null),
            nowMs = noon,
            timeZone = tz
        )
        assertTrue(approved.approved)
        assertEquals(8, approved.grantedMinutes) // capped by Douyin maxSingleSessionMinutes=8
    }

    @Test
    fun sleepProtectionBlocksAllManagedAppsAndAllowsDaytimeSleepOnlyApps() {
        val crossMidnight = constitution.copy(
            sleepProtection = SleepProtectionRule(23, 30, 7, 30, allowTempUnlock = false)
        )
        val intent = ParsedIntent("search_specific", "查一条攻略", 5, true, "llm")

        val t2345 = atTime(2026, Calendar.NOVEMBER, 28, 23, 45)
        val dNight = engine.evaluate(
            "com.google.android.youtube",
            intent,
            crossMidnight,
            GrantHistorySummary(0, 0, null),
            nowMs = t2345,
            timeZone = tz
        )
        assertFalse(dNight.approved)
        assertEquals("SLEEP_PROTECTION", dNight.ruleHit)
        assertTrue(engine.shouldGuardNow("com.google.android.youtube", crossMidnight, t2345, tz))

        val t1400 = atTime(2026, Calendar.NOVEMBER, 28, 14, 0)
        assertFalse(engine.shouldGuardNow("com.google.android.youtube", crossMidnight, t1400, tz))
    }

    @Test
    fun midnightCooldownCannotBeBypassedAcross00_00() {
        val store = InMemoryGrantHistoryStore(tz)
        val t2355 = atTime(2026, Calendar.NOVEMBER, 28, 23, 55)
        val t0005 = atTime(2026, Calendar.NOVEMBER, 29, 0, 5)

        store.record(
            GuardianEvent(
                eventType = InMemoryGrantHistoryStore.EVENT_ACCESS_GRANTED,
                timestampMs = t2355,
                packageName = DigitalConstitution.PKG_DOUYIN,
                conditionId = DigitalConstitution.PKG_DOUYIN,
                userReason = "买团购券",
                intent = "purchase",
                taskSummary = "买团购券",
                parserMode = "llm",
                policyRuleHit = "APPROVED_TASK_ACCESS",
                approved = true,
                grantedMinutes = 8
            )
        )

        // Use daytime sleep window far away so only cooldown is tested at 00:05.
        val daytimeSleepConstitution = constitution.copy(
            sleepProtection = SleepProtectionRule(1, 0, 7, 30, allowTempUnlock = false)
        )
        val historyAt0005 = store.getGrantHistory(DigitalConstitution.PKG_DOUYIN, t0005)
        assertEquals(0, historyAt0005.todayTotalGrants) // natural day reset count
        assertNotNull(historyAt0005.lastGrantTimestampMs) // unbounded timestamp still found!
        assertEquals(t2355, historyAt0005.lastGrantTimestampMs)

        val decision = engine.evaluate(
            packageName = DigitalConstitution.PKG_DOUYIN,
            parsedIntent = ParsedIntent("purchase", "买另一家券", 5, true, "llm"),
            constitution = daytimeSleepConstitution,
            history = historyAt0005,
            nowMs = t0005,
            timeZone = tz
        )
        assertFalse(decision.approved)
        assertEquals("COOLDOWN_ACTIVE", decision.ruleHit)
        assertTrue(decision.reason.contains("10 分钟"))
    }
}
