package neth.iecal.curbox.guardian

import neth.iecal.curbox.guardian.policy.AppPolicyRule
import neth.iecal.curbox.guardian.policy.ConstitutionRepository
import neth.iecal.curbox.guardian.policy.DefaultPolicyComparator
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import neth.iecal.curbox.guardian.policy.PolicyChangeClassification
import neth.iecal.curbox.guardian.policy.SleepProtectionRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PolicyComparatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val comparator = DefaultPolicyComparator()

    @Test
    fun identicalConstitutionsAreEquivalent() {
        val base = DigitalConstitution()
        val copy = DigitalConstitution.fromJson(base.toJsonString())
        assertEquals(PolicyChangeClassification.EQUIVALENT, comparator.compare(base, copy))
    }

    @Test
    fun addingAllowedIntentToDouyinIsWeaker() {
        val base = DigitalConstitution()
        val douyin = base.appRules.getValue(DigitalConstitution.PKG_DOUYIN)
        val relaxedDouyin = douyin.copy(
            allowedIntents = douyin.allowedIntents + "limited_entertainment"
        )
        val relaxed = base.copy(appRules = base.appRules + (DigitalConstitution.PKG_DOUYIN to relaxedDouyin))

        assertEquals(PolicyChangeClassification.WEAKER, comparator.compare(base, relaxed))
    }

    @Test
    fun removingAllowedIntentIsStricter() {
        val base = DigitalConstitution()
        val bili = base.appRules.getValue(DigitalConstitution.PKG_BILIBILI)
        val strictBili = bili.copy(
            allowedIntents = bili.allowedIntents.filterNot { it == "limited_entertainment" }
        )
        val stricter = base.copy(appRules = base.appRules + (DigitalConstitution.PKG_BILIBILI to strictBili))

        assertEquals(PolicyChangeClassification.STRICTER, comparator.compare(base, stricter))
    }

    @Test
    fun loweringRuleChangeCooldownHoursIsWeaker() {
        val base = DigitalConstitution(ruleChangeCooldownHours = 24)
        val weakened = base.copy(ruleChangeCooldownHours = 1)
        assertEquals(PolicyChangeClassification.WEAKER, comparator.compare(base, weakened))
    }

    @Test
    fun increasingRuleChangeCooldownHoursIsStricter() {
        val base = DigitalConstitution(ruleChangeCooldownHours = 24)
        val tightened = base.copy(ruleChangeCooldownHours = 48)
        assertEquals(PolicyChangeClassification.STRICTER, comparator.compare(base, tightened))
    }

    @Test
    fun addingAndRemovingAppRulesDetectedCorrectly() {
        val base = DigitalConstitution()
        val removed = base.copy(appRules = base.appRules - DigitalConstitution.PKG_ZHIHU)
        assertEquals(PolicyChangeClassification.WEAKER, comparator.compare(base, removed))

        val addedRule = AppPolicyRule(
            packageName = "com.example.game",
            appName = "测试游戏",
            mode = AppPolicyRule.MODE_TASK_ONLY,
            allowedIntents = listOf("search_specific"),
            maxSingleSessionMinutes = 5,
            dailyUnlockLimit = 1,
            cooldownMinutes = 60
        )
        val added = base.copy(appRules = base.appRules + (addedRule.packageName to addedRule))
        assertEquals(PolicyChangeClassification.STRICTER, comparator.compare(base, added))
    }

    @Test
    fun crossMidnightSleepWindowShiftIsMixedOrStricterOrWeaker() {
        val base = DigitalConstitution(
            sleepProtection = SleepProtectionRule(0, 30, 7, 30, allowTempUnlock = false)
        )
        // Shifting 00:30-07:30 -> 23:30-06:30 adds 23:30..00:30 (stricter) and drops 06:30..07:30 (weaker).
        val shiftedEarlier = base.copy(
            sleepProtection = SleepProtectionRule(23, 30, 6, 30, allowTempUnlock = false)
        )
        assertEquals(PolicyChangeClassification.MIXED, comparator.compare(base, shiftedEarlier))

        // Expanding 00:30-07:30 -> 23:30-08:00 strictly covers more minutes -> STRICTER.
        val expanded = base.copy(
            sleepProtection = SleepProtectionRule(23, 30, 8, 0, allowTempUnlock = false)
        )
        assertEquals(PolicyChangeClassification.STRICTER, comparator.compare(base, expanded))

        // Shrinking 23:30-07:30 -> 00:30-07:30 drops minutes -> WEAKER.
        val overnight = base.copy(
            sleepProtection = SleepProtectionRule(23, 30, 7, 30, allowTempUnlock = false)
        )
        assertEquals(PolicyChangeClassification.WEAKER, comparator.compare(overnight, base))
    }

    @Test
    fun rejectEmptySleepWindowWhenStartEqualsEnd() {
        val repo = ConstitutionRepository(tempFolder.newFolder("repo_empty_sleep"))
        val invalid = DigitalConstitution(
            sleepProtection = SleepProtectionRule(7, 30, 7, 30, allowTempUnlock = false)
        )
        assertFalse(invalid.sleepProtection.isValid())

        val outcome = repo.proposeUpdate(invalid, nowMs = 1_700_000_000_000L)
        assertFalse(outcome.accepted)
        assertFalse(outcome.appliedImmediately)
    }

    @Test
    fun weakeningWithReducedCooldownUsesOldCooldownHours() {
        val repo = ConstitutionRepository(tempFolder.newFolder("repo_cooldown"))
        val t0 = 1_700_000_000_000L
        val active = repo.loadActive(t0)
        assertEquals(24, active.ruleChangeCooldownHours)

        val attemptRelax = active.copy(
            ruleChangeCooldownHours = 1,
            appRules = active.appRules + (
                DigitalConstitution.PKG_DOUYIN to active.appRules.getValue(DigitalConstitution.PKG_DOUYIN)
                    .copy(dailyUnlockLimit = 99)
                )
        )
        val outcome = repo.proposeUpdate(attemptRelax, nowMs = t0)
        assertTrue(outcome.accepted)
        assertFalse(outcome.appliedImmediately)
        assertEquals(PolicyChangeClassification.WEAKER, outcome.classification)
        // Must enforce old 24h cooldown, NOT new 1h cooldown.
        assertEquals(t0 + 24L * 3600_000L, outcome.effectiveAtMs)
        assertNotNull(repo.getPending())

        // Still old rule before 24h elapses.
        val beforeExpiry = repo.loadActive(t0 + 23L * 3600_000L)
        assertEquals(4, beforeExpiry.appRules.getValue(DigitalConstitution.PKG_DOUYIN).dailyUnlockLimit)

        // Promoted after 24h elapses.
        val afterExpiry = repo.loadActive(t0 + 24L * 3600_000L + 1L)
        assertEquals(99, afterExpiry.appRules.getValue(DigitalConstitution.PKG_DOUYIN).dailyUnlockLimit)
    }

    @Test
    fun corruptedConfigDoesNotResetToLooseDefaults() {
        val dir = tempFolder.newFolder("repo_corrupt")
        val repo = ConstitutionRepository(dir)
        val t0 = 1_700_000_000_000L

        // Save a stricter custom config first.
        val base = repo.loadActive(t0)
        val strictDouyin = base.appRules.getValue(DigitalConstitution.PKG_DOUYIN).copy(dailyUnlockLimit = 1)
        val stricter = base.copy(appRules = base.appRules + (DigitalConstitution.PKG_DOUYIN to strictDouyin))
        assertTrue(repo.proposeUpdate(stricter, t0).appliedImmediately)

        // Corrupt the active file.
        java.io.File(dir, "constitution.json").writeText("{not valid json!!!")
        val recovered = repo.loadActiveDetailed(t0 + 1000L)
        assertTrue(recovered.recoveredFromBackup)
        assertEquals(1, recovered.constitution.appRules.getValue(DigitalConstitution.PKG_DOUYIN).dailyUnlockLimit)

        // Corrupt BOTH active and backup -> Fail-Closed lockdown rather than loose defaults.
        java.io.File(dir, "constitution.json").writeText("{broken")
        java.io.File(dir, "constitution.backup.json").writeText("{also broken")
        val locked = repo.loadActiveDetailed(t0 + 2000L)
        assertTrue(locked.failClosedLocked)
        assertTrue(locked.constitution.failClosedOnLlmError)
        assertEquals(0, locked.constitution.appRules.getValue(DigitalConstitution.PKG_BILIBILI).dailyEntertainmentQuota)
    }
}
