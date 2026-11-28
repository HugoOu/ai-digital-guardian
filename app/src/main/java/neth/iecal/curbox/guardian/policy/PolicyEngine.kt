package neth.iecal.curbox.guardian.policy

import neth.iecal.curbox.guardian.llm.ParsedIntent
import java.util.Calendar
import java.util.TimeZone

data class GrantHistorySummary(
    val todayTotalGrants: Int,
    val todayEntertainmentGrants: Int = 0,
    val lastGrantTimestampMs: Long?
)

data class PolicyDecision(
    val approved: Boolean,
    val ruleHit: String,
    val reason: String,
    val remainingDailyQuota: Int,
    val remainingEntertainmentQuota: Int,
    val grantedMinutes: Int,
    val consumedEntertainmentQuota: Boolean = false
)

/**
 * Deterministic policy engine.
 * LLM NEVER approves directly; PolicyEngine strictly enforces DigitalConstitution.
 */
class PolicyEngine {

    fun evaluate(
        packageName: String,
        parsedIntent: ParsedIntent,
        constitution: DigitalConstitution,
        history: GrantHistorySummary,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): PolicyDecision {
        val rule = constitution.appRules[packageName]
            ?: return PolicyDecision(
                approved = false,
                ruleHit = "UNMANAGED_APP",
                reason = "应用 $packageName 未受当前宪法规则管控。",
                remainingDailyQuota = 0,
                remainingEntertainmentQuota = 0,
                grantedMinutes = 0
            )

        val remainingDailyBefore = (rule.dailyUnlockLimit - history.todayTotalGrants).coerceAtLeast(0)
        val remainingEntBefore = if (rule.allowsEntertainmentQuota()) {
            (rule.dailyEntertainmentQuota - history.todayEntertainmentGrants).coerceAtLeast(0)
        } else {
            0
        }

        // 1. Sleep protection hard boundary.
        val insideSleep = isInsideSleepWindow(constitution.sleepProtection, nowMs, timeZone)
        if (insideSleep && !constitution.sleepProtection.allowTempUnlock) {
            return PolicyDecision(
                approved = false,
                ruleHit = "SLEEP_PROTECTION",
                reason = "当前处于睡眠保护时段（${constitution.sleepProtection.formatWindow()}），禁止临时解锁。",
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = 0
            )
        }

        // Daytime pass for sleep_only apps if evaluate is queried directly.
        if (!insideSleep && rule.mode == AppPolicyRule.MODE_SLEEP_ONLY) {
            return PolicyDecision(
                approved = true,
                ruleHit = "DAYTIME_SLEEP_ONLY_PASS",
                reason = "${rule.appName} 仅在睡眠保护时段限制，白天可正常使用。",
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = rule.maxSingleSessionMinutes
            )
        }

        // 2. Fail-closed LLM / input error check.
        if (parsedIntent.intent == "error" || parsedIntent.parserMode == "error_fail_closed") {
            return PolicyDecision(
                approved = false,
                ruleHit = "LLM_FAIL_CLOSED",
                reason = parsedIntent.detailMessage.ifBlank { "意图解析服务不可用，Fail-Closed 默认拒绝。" },
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = 0
            )
        }

        // 3. Intent validation.
        if (parsedIntent.intent == "limited_entertainment") {
            if (!rule.allowsEntertainmentQuota()) {
                return PolicyDecision(
                    approved = false,
                    ruleHit = "ENTERTAINMENT_NOT_ALLOWED",
                    reason = "${rule.appName} 当前为纯任务模式，仅允许明确任务（如团购/搜索/学习），不允许纯娱乐放松。",
                    remainingDailyQuota = remainingDailyBefore,
                    remainingEntertainmentQuota = 0,
                    grantedMinutes = 0
                )
            }
            if (insideSleep) {
                return PolicyDecision(
                    approved = false,
                    ruleHit = "SLEEP_ENTERTAINMENT_BLOCKED",
                    reason = "睡眠保护时段不支持消耗娱乐放松配额。",
                    remainingDailyQuota = remainingDailyBefore,
                    remainingEntertainmentQuota = remainingEntBefore,
                    grantedMinutes = 0
                )
            }
        } else if (!parsedIntent.isSpecificTask) {
            return PolicyDecision(
                approved = false,
                ruleHit = "VAGUE_OR_PASSIVE_INTENT",
                reason = "未识别到具体目的（识别结果：${parsedIntent.intent}）。请说明具体任务，或在允许娱乐配额的应用中说明合理放松理由。",
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = 0
            )
        }

        if (parsedIntent.intent !in rule.allowedIntents) {
            return PolicyDecision(
                approved = false,
                ruleHit = "INTENT_NOT_ALLOWED",
                reason = "意图「${parsedIntent.intent}」不在 ${rule.appName} 的允许列表（${rule.allowedIntents.joinToString(", ")}）内。",
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = 0
            )
        }

        // 4. Midnight-safe cooldown check (not bounded by natural day rollover).
        val lastGrant = history.lastGrantTimestampMs
        if (lastGrant != null && rule.cooldownMinutes > 0) {
            val cooldownMs = rule.cooldownMinutes * 60_000L
            val elapsedMs = nowMs - lastGrant
            if (elapsedMs in 0 until cooldownMs) {
                val waitMinutes = ((cooldownMs - elapsedMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                return PolicyDecision(
                    approved = false,
                    ruleHit = "COOLDOWN_ACTIVE",
                    reason = "距上次放行不足 ${rule.cooldownMinutes} 分钟，请等待 $waitMinutes 分钟后再申请。",
                    remainingDailyQuota = remainingDailyBefore,
                    remainingEntertainmentQuota = remainingEntBefore,
                    grantedMinutes = 0
                )
            }
        }

        // 5. Daily total quota check.
        if (history.todayTotalGrants >= rule.dailyUnlockLimit) {
            return PolicyDecision(
                approved = false,
                ruleHit = "DAILY_QUOTA_EXCEEDED",
                reason = "${rule.appName} 今日总放行次数已用完（${history.todayTotalGrants}/${rule.dailyUnlockLimit}）。",
                remainingDailyQuota = 0,
                remainingEntertainmentQuota = remainingEntBefore,
                grantedMinutes = 0
            )
        }

        // 6. Entertainment sub-quota check for limited_entertainment.
        val isEntertainment = parsedIntent.intent == "limited_entertainment"
        if (isEntertainment && history.todayEntertainmentGrants >= rule.dailyEntertainmentQuota) {
            return PolicyDecision(
                approved = false,
                ruleHit = "ENTERTAINMENT_QUOTA_EXCEEDED",
                reason = "${rule.appName} 今日有限娱乐配额已用完（${history.todayEntertainmentGrants}/${rule.dailyEntertainmentQuota}）。",
                remainingDailyQuota = remainingDailyBefore,
                remainingEntertainmentQuota = 0,
                grantedMinutes = 0
            )
        }

        // Approved! Compute real enforced grant duration.
        val maxAllowedMinutes = if (isEntertainment) {
            rule.entertainmentMaxMinutes.coerceAtLeast(1)
        } else {
            rule.maxSingleSessionMinutes.coerceAtLeast(1)
        }
        val grantedMinutes = parsedIntent.requestedMinutes.coerceIn(1, maxAllowedMinutes)

        return PolicyDecision(
            approved = true,
            ruleHit = if (isEntertainment) "APPROVED_ENTERTAINMENT_QUOTA" else "APPROVED_TASK_ACCESS",
            reason = if (isEntertainment) {
                "已启用限时娱乐配额「${parsedIntent.taskSummary}」，授权 $grantedMinutes 分钟，到期自动恢复锁定。"
            } else {
                "已确认具体任务「${parsedIntent.taskSummary}」，授权 $grantedMinutes 分钟，到期自动恢复锁定。"
            },
            remainingDailyQuota = (remainingDailyBefore - 1).coerceAtLeast(0),
            remainingEntertainmentQuota = if (isEntertainment) {
                (remainingEntBefore - 1).coerceAtLeast(0)
            } else {
                remainingEntBefore
            },
            grantedMinutes = grantedMinutes,
            consumedEntertainmentQuota = isEntertainment
        )
    }

    fun isInsideSleepWindow(
        rule: SleepProtectionRule,
        nowMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (!rule.isValid()) return false
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        val currentMins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val startMins = rule.startHour * 60 + rule.startMinute
        val endMins = rule.endHour * 60 + rule.endMinute
        return if (startMins < endMins) {
            currentMins in startMins until endMins
        } else {
            // Spans midnight, e.g. 00:30..07:30 is non-wrapping, 23:30..07:30 wraps around midnight.
            currentMins >= startMins || currentMins < endMins
        }
    }

    fun shouldGuardNow(
        packageName: String,
        constitution: DigitalConstitution,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        val rule = constitution.appRules[packageName] ?: return false
        return rule.mode != AppPolicyRule.MODE_SLEEP_ONLY ||
            isInsideSleepWindow(constitution.sleepProtection, nowMs, timeZone)
    }
}
