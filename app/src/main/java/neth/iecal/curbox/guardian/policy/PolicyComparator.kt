package neth.iecal.curbox.guardian.policy

enum class PolicyChangeClassification {
    STRICTER,
    WEAKER,
    MIXED,
    EQUIVALENT
}

interface PolicyComparator {
    fun compare(
        old: DigitalConstitution,
        new: DigitalConstitution
    ): PolicyChangeClassification
}

class DefaultPolicyComparator : PolicyComparator {

    override fun compare(
        old: DigitalConstitution,
        new: DigitalConstitution
    ): PolicyChangeClassification {
        require(old.sleepProtection.isValid()) { "Old sleep window is invalid: ${old.sleepProtection.formatWindow()}" }
        require(new.sleepProtection.isValid()) { "New sleep window is invalid: ${new.sleepProtection.formatWindow()}" }

        var hasStricter = false
        var hasWeaker = false

        // 1. Compare full 1440-minute sleep coverage bitmaps (handles cross-midnight cleanly).
        val oldSleep = buildSleepBitmap(old.sleepProtection)
        val newSleep = buildSleepBitmap(new.sleepProtection)
        for (minute in 0 until MINUTES_PER_DAY) {
            if (!oldSleep[minute] && newSleep[minute]) hasStricter = true
            if (oldSleep[minute] && !newSleep[minute]) hasWeaker = true
        }

        // 2. Compare boolean guard flags.
        if (old.sleepProtection.allowTempUnlock && !new.sleepProtection.allowTempUnlock) {
            hasStricter = true
        } else if (!old.sleepProtection.allowTempUnlock && new.sleepProtection.allowTempUnlock) {
            hasWeaker = true
        }

        if (!old.failClosedOnLlmError && new.failClosedOnLlmError) {
            hasStricter = true
        } else if (old.failClosedOnLlmError && !new.failClosedOnLlmError) {
            hasWeaker = true
        }

        // 3. Compare rule-change cooldown itself (shrinking 24h -> 1h weakens self-binding).
        if (new.ruleChangeCooldownHours > old.ruleChangeCooldownHours) {
            hasStricter = true
        } else if (new.ruleChangeCooldownHours < old.ruleChangeCooldownHours) {
            hasWeaker = true
        }

        // 3b. Compare calibration observe period commitment.
        val oldCal = old.calibrationPeriod
        val newCal = new.calibrationPeriod
        if (!oldCal.setupLocked && newCal.setupLocked) {
            if (oldCal != newCal && !newCal.enabled) {
                hasStricter = true
            }
        } else {
            if (oldCal.setupLocked && !newCal.setupLocked) {
                hasWeaker = true
            }
            if (!oldCal.enabled && newCal.enabled) {
                hasWeaker = true
            } else if (oldCal.enabled && !newCal.enabled) {
                hasStricter = true
            } else if (oldCal.enabled && newCal.enabled) {
                if (newCal.endsAtMs > oldCal.endsAtMs) hasWeaker = true
                if (newCal.endsAtMs < oldCal.endsAtMs) hasStricter = true
                if (oldCal.enforceSleepProtection && !newCal.enforceSleepProtection) hasWeaker = true
                if (!oldCal.enforceSleepProtection && newCal.enforceSleepProtection) hasStricter = true
            }
        }

        // 4. Compare app rule additions, deletions, and per-app constraints.
        val allPackages = old.appRules.keys + new.appRules.keys
        for (pkg in allPackages) {
            val oldRule = old.appRules[pkg]
            val newRule = new.appRules[pkg]
            if (oldRule == null && newRule != null) {
                hasStricter = true
                continue
            }
            if (oldRule != null && newRule == null) {
                hasWeaker = true
                continue
            }
            if (oldRule == null || newRule == null) continue

            // Compare enforcement mode strictness: task_only > task_plus_entertainment > sleep_only.
            val oldRank = modeStrictnessRank(oldRule.mode)
            val newRank = modeStrictnessRank(newRule.mode)
            if (newRank > oldRank) hasStricter = true
            if (newRank < oldRank) hasWeaker = true

            // Compare allowed_intents sets.
            val oldIntents = oldRule.allowedIntents.toSet()
            val newIntents = newRule.allowedIntents.toSet()
            if ((oldIntents - newIntents).isNotEmpty()) hasStricter = true
            if ((newIntents - oldIntents).isNotEmpty()) hasWeaker = true

            // Compare numeric bounds.
            if (newRule.dailyUnlockLimit < oldRule.dailyUnlockLimit) hasStricter = true
            if (newRule.dailyUnlockLimit > oldRule.dailyUnlockLimit) hasWeaker = true

            if (newRule.maxSingleSessionMinutes < oldRule.maxSingleSessionMinutes) hasStricter = true
            if (newRule.maxSingleSessionMinutes > oldRule.maxSingleSessionMinutes) hasWeaker = true

            if (newRule.cooldownMinutes > oldRule.cooldownMinutes) hasStricter = true
            if (newRule.cooldownMinutes < oldRule.cooldownMinutes) hasWeaker = true

            if (newRule.dailyEntertainmentQuota < oldRule.dailyEntertainmentQuota) hasStricter = true
            if (newRule.dailyEntertainmentQuota > oldRule.dailyEntertainmentQuota) hasWeaker = true

            if (newRule.entertainmentMaxMinutes < oldRule.entertainmentMaxMinutes) hasStricter = true
            if (newRule.entertainmentMaxMinutes > oldRule.entertainmentMaxMinutes) hasWeaker = true
        }

        return when {
            hasStricter && hasWeaker -> PolicyChangeClassification.MIXED
            hasWeaker -> PolicyChangeClassification.WEAKER
            hasStricter -> PolicyChangeClassification.STRICTER
            else -> PolicyChangeClassification.EQUIVALENT
        }
    }

    private fun modeStrictnessRank(mode: String): Int = when (mode) {
        AppPolicyRule.MODE_TASK_ONLY -> 3
        AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT -> 2
        AppPolicyRule.MODE_SLEEP_ONLY -> 1
        else -> 0
    }

    private fun buildSleepBitmap(rule: SleepProtectionRule): BooleanArray {
        val map = BooleanArray(MINUTES_PER_DAY)
        val start = rule.startHour * 60 + rule.startMinute
        val end = rule.endHour * 60 + rule.endMinute
        if (start < end) {
            for (m in start until end) map[m] = true
        } else {
            for (m in start until MINUTES_PER_DAY) map[m] = true
            for (m in 0 until end) map[m] = true
        }
        return map
    }

    companion object {
        private const val MINUTES_PER_DAY = 1440
    }
}
