package neth.iecal.curbox.guardian.policy

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException

data class SleepProtectionRule(
    val startHour: Int = 0,
    val startMinute: Int = 30,
    val endHour: Int = 7,
    val endMinute: Int = 30,
    val allowTempUnlock: Boolean = false
) {
    fun isValid(): Boolean {
        if (startHour !in 0..23 || endHour !in 0..23) return false
        if (startMinute !in 0..59 || endMinute !in 0..59) return false
        val startTotal = startHour * 60 + startMinute
        val endTotal = endHour * 60 + endMinute
        // Equal start and end produces an empty window, bypassing sleep protection.
        return startTotal != endTotal
    }

    fun formatWindow(): String = "%02d:%02d - %02d:%02d".format(startHour, startMinute, endHour, endMinute)
}

data class CalibrationPeriodRule(
    val enabled: Boolean = false,
    val durationDays: Int = 3,
    val startedAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val enforceSleepProtection: Boolean = true,
    val setupLocked: Boolean = false
) {
    fun isActiveAt(nowMs: Long): Boolean =
        enabled && endsAtMs > startedAtMs && nowMs in startedAtMs until endsAtMs

    fun remainingDaysRoundedUp(nowMs: Long): Int {
        if (!isActiveAt(nowMs)) return 0
        return (((endsAtMs - nowMs) + 86_400_000L - 1L) / 86_400_000L).toInt().coerceAtLeast(1)
    }

    fun isValid(): Boolean {
        if (!enabled) return true
        return durationDays in 1..30 && startedAtMs > 0L && endsAtMs > startedAtMs
    }
}

data class AppPolicyRule(
    val packageName: String,
    val appName: String,
    val mode: String, // "task_plus_entertainment" | "task_only" | "sleep_only"
    val allowedIntents: List<String>,
    val maxSingleSessionMinutes: Int,
    val dailyUnlockLimit: Int,
    val cooldownMinutes: Int,
    val dailyEntertainmentQuota: Int = 0,
    val entertainmentMaxMinutes: Int = 0
) {
    fun allowsEntertainmentQuota(): Boolean =
        mode == MODE_TASK_PLUS_ENTERTAINMENT &&
            "limited_entertainment" in allowedIntents &&
            dailyEntertainmentQuota > 0 &&
            entertainmentMaxMinutes > 0

    fun isValid(): Boolean {
        if (packageName.isBlank()) return false
        if (mode !in VALID_MODES) return false
        if (maxSingleSessionMinutes < 1 || dailyUnlockLimit < 0 || cooldownMinutes < 0) return false
        if (dailyEntertainmentQuota < 0 || entertainmentMaxMinutes < 0) return false
        return true
    }

    companion object {
        const val MODE_TASK_PLUS_ENTERTAINMENT = "task_plus_entertainment"
        const val MODE_TASK_ONLY = "task_only"
        const val MODE_SLEEP_ONLY = "sleep_only"
        val VALID_MODES = setOf(MODE_TASK_PLUS_ENTERTAINMENT, MODE_TASK_ONLY, MODE_SLEEP_ONLY)
    }
}

data class DigitalConstitution(
    val version: Int = CURRENT_VERSION,
    val sleepProtection: SleepProtectionRule = SleepProtectionRule(),
    val appRules: Map<String, AppPolicyRule> = defaultAppRules(),
    val ruleChangeCooldownHours: Int = 24,
    val failClosedOnLlmError: Boolean = true,
    val calibrationPeriod: CalibrationPeriodRule = CalibrationPeriodRule()
) {
    fun isValid(): Boolean {
        if (version < 1) return false
        if (!sleepProtection.isValid()) return false
        if (ruleChangeCooldownHours < 1) return false
        if (!calibrationPeriod.isValid()) return false
        if (appRules.isEmpty()) return false
        return appRules.all { (pkg, rule) -> pkg == rule.packageName && rule.isValid() }
    }

    fun toJsonObject(): JsonObject {
        val root = JsonObject()
        root.addProperty("version", version)
        root.addProperty("rule_change_cooldown_hours", ruleChangeCooldownHours)
        root.addProperty("fail_closed_on_llm_error", failClosedOnLlmError)

        val spObj = JsonObject().apply {
            addProperty("start", "%02d:%02d".format(sleepProtection.startHour, sleepProtection.startMinute))
            addProperty("end", "%02d:%02d".format(sleepProtection.endHour, sleepProtection.endMinute))
            addProperty("allow_temp_unlock", sleepProtection.allowTempUnlock)
        }
        root.add("sleep_protection", spObj)

        val calObj = JsonObject().apply {
            addProperty("enabled", calibrationPeriod.enabled)
            addProperty("duration_days", calibrationPeriod.durationDays)
            addProperty("started_at_ms", calibrationPeriod.startedAtMs)
            addProperty("ends_at_ms", calibrationPeriod.endsAtMs)
            addProperty("enforce_sleep_protection", calibrationPeriod.enforceSleepProtection)
            addProperty("setup_locked", calibrationPeriod.setupLocked)
        }
        root.add("calibration_period", calObj)

        val appsObj = JsonObject()
        appRules.values.sortedBy { it.packageName }.forEach { rule ->
            appsObj.add(rule.packageName, JsonObject().apply {
                addProperty("app_name", rule.appName)
                addProperty("mode", rule.mode)
                add("allowed_intents", JsonArray().apply { rule.allowedIntents.forEach { add(it) } })
                addProperty("max_single_session_minutes", rule.maxSingleSessionMinutes)
                addProperty("daily_unlock_limit", rule.dailyUnlockLimit)
                addProperty("cooldown_minutes", rule.cooldownMinutes)
                addProperty("daily_entertainment_quota", rule.dailyEntertainmentQuota)
                addProperty("entertainment_max_minutes", rule.entertainmentMaxMinutes)
            })
        }
        root.add("app_rules", appsObj)
        return root
    }

    fun toJsonString(): String = GSON.toJson(toJsonObject())

    companion object {
        const val CURRENT_VERSION = 3
        private val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

        const val PKG_BILIBILI = "tv.danmaku.bili"
        const val PKG_DOUYIN = "com.ss.android.ugc.aweme"
        const val PKG_XIAOHONGSHU = "com.xingin.xhs"
        const val PKG_ZHIHU = "com.zhihu.android"

        fun defaultAppRules(): Map<String, AppPolicyRule> = linkedMapOf(
            PKG_BILIBILI to AppPolicyRule(
                packageName = PKG_BILIBILI,
                appName = "哔哩哔哩",
                mode = AppPolicyRule.MODE_TASK_PLUS_ENTERTAINMENT,
                allowedIntents = listOf("purchase", "search_specific", "message", "learning", "limited_entertainment"),
                maxSingleSessionMinutes = 10,
                dailyUnlockLimit = 5,
                cooldownMinutes = 20,
                dailyEntertainmentQuota = 2,
                entertainmentMaxMinutes = 25
            ),
            PKG_DOUYIN to AppPolicyRule(
                packageName = PKG_DOUYIN,
                appName = "抖音",
                mode = AppPolicyRule.MODE_TASK_ONLY,
                allowedIntents = listOf("purchase", "search_specific", "message", "learning"),
                maxSingleSessionMinutes = 8,
                dailyUnlockLimit = 4,
                cooldownMinutes = 20
            ),
            PKG_XIAOHONGSHU to AppPolicyRule(
                packageName = PKG_XIAOHONGSHU,
                appName = "小红书",
                mode = AppPolicyRule.MODE_TASK_ONLY,
                allowedIntents = listOf("purchase", "search_specific", "message", "learning"),
                maxSingleSessionMinutes = 8,
                dailyUnlockLimit = 4,
                cooldownMinutes = 20
            ),
            PKG_ZHIHU to AppPolicyRule(
                packageName = PKG_ZHIHU,
                appName = "知乎",
                mode = AppPolicyRule.MODE_TASK_ONLY,
                allowedIntents = listOf("search_specific", "learning", "message"),
                maxSingleSessionMinutes = 10,
                dailyUnlockLimit = 4,
                cooldownMinutes = 20
            ),
            "com.twitter.android" to sleepOnlyRule("com.twitter.android", "X (Twitter)"),
            "com.google.android.youtube" to sleepOnlyRule("com.google.android.youtube", "YouTube"),
            "com.baidu.tieba" to sleepOnlyRule("com.baidu.tieba", "百度贴吧"),
            "com.douban.frodo" to sleepOnlyRule("com.douban.frodo", "豆瓣"),
            "com.max.xiaoheihe" to sleepOnlyRule("com.max.xiaoheihe", "小黑盒"),
            "jp.pxv.android" to sleepOnlyRule("jp.pxv.android", "Pixiv"),
            "tw.com.gamer.android.animad" to sleepOnlyRule("tw.com.gamer.android.animad", "巴哈姆特动画疯")
        )

        fun sleepOnlyRule(packageName: String, appName: String): AppPolicyRule = AppPolicyRule(
            packageName = packageName,
            appName = appName,
            mode = AppPolicyRule.MODE_SLEEP_ONLY,
            allowedIntents = listOf("search_specific", "message", "learning"),
            maxSingleSessionMinutes = 10,
            dailyUnlockLimit = 2,
            cooldownMinutes = 30
        )

        /** Strict Fail-Closed lockdown profile used if active config and backup are both corrupted. */
        fun failClosedLockdown(): DigitalConstitution = DigitalConstitution(
            version = CURRENT_VERSION,
            sleepProtection = SleepProtectionRule(0, 0, 7, 30, allowTempUnlock = false),
            appRules = defaultAppRules().mapValues { (_, rule) ->
                rule.copy(
                    mode = if (rule.mode == AppPolicyRule.MODE_SLEEP_ONLY) AppPolicyRule.MODE_SLEEP_ONLY else AppPolicyRule.MODE_TASK_ONLY,
                    allowedIntents = listOf("search_specific", "message"),
                    maxSingleSessionMinutes = 5,
                    dailyUnlockLimit = 2,
                    cooldownMinutes = 30,
                    dailyEntertainmentQuota = 0,
                    entertainmentMaxMinutes = 0
                )
            },
            ruleChangeCooldownHours = 24,
            failClosedOnLlmError = true,
            calibrationPeriod = CalibrationPeriodRule(enabled = false, enforceSleepProtection = true, setupLocked = true)
        )

        fun fromJson(raw: String): DigitalConstitution {
            val element = JsonParser.parseString(raw)
            require(element.isJsonObject) { "Constitution root must be a JSON object" }
            val obj = element.asJsonObject
            val version = obj.get("version")?.asInt ?: 1
            val spEl = obj.getAsJsonObject("sleep_protection")
                ?: throw IllegalArgumentException("Missing sleep_protection")
            val (sh, sm) = parseTimeStrict(spEl.get("start")?.asString ?: "")
            val (eh, em) = parseTimeStrict(spEl.get("end")?.asString ?: "")
            val sleepRule = SleepProtectionRule(
                startHour = sh,
                startMinute = sm,
                endHour = eh,
                endMinute = em,
                allowTempUnlock = spEl.get("allow_temp_unlock")?.asBoolean ?: false
            )
            require(sleepRule.isValid()) { "Invalid sleep window: ${sleepRule.formatWindow()}" }

            val ruleChangeCooldown = obj.get("rule_change_cooldown_hours")?.asInt ?: 24
            val failClosed = obj.get("fail_closed_on_llm_error")?.asBoolean ?: true

            val appsMap = linkedMapOf<String, AppPolicyRule>()
            val appRulesObj = obj.getAsJsonObject("app_rules")
            if (appRulesObj != null) {
                for (entry in appRulesObj.entrySet()) {
                    val pkg = entry.key
                    val item = entry.value.asJsonObject
                    val intents = item.getAsJsonArray("allowed_intents")
                        ?.map { it.asString }
                        ?.distinct()
                        ?: emptyList()
                    val rule = AppPolicyRule(
                        packageName = pkg,
                        appName = item.get("app_name")?.asString ?: pkg,
                        mode = item.get("mode")?.asString ?: AppPolicyRule.MODE_TASK_ONLY,
                        allowedIntents = intents,
                        maxSingleSessionMinutes = item.get("max_single_session_minutes")?.asInt ?: 8,
                        dailyUnlockLimit = item.get("daily_unlock_limit")?.asInt ?: 3,
                        cooldownMinutes = item.get("cooldown_minutes")?.asInt ?: 20,
                        dailyEntertainmentQuota = item.get("daily_entertainment_quota")?.asInt ?: 0,
                        entertainmentMaxMinutes = item.get("entertainment_max_minutes")?.asInt ?: 0
                    )
                    require(rule.isValid()) { "Invalid app rule for $pkg" }
                    appsMap[pkg] = rule
                }
            } else if (version < CURRENT_VERSION && obj.has("conditions")) {
                // Migrate legacy v2 condition rules into per-app defaults while preserving stricter user bounds.
                val condObj = obj.getAsJsonObject("conditions")
                val mainCond = condObj.getAsJsonObject("douyin_task_unlock")
                val migratedDefaults = defaultAppRules().toMutableMap()
                if (mainCond != null) {
                    val limit = mainCond.get("daily_unlock_limit")?.asInt
                    val minutes = mainCond.get("max_single_session_minutes")?.asInt
                    val cooldown = mainCond.get("cooldown_minutes")?.asInt
                    for (pkg in listOf(PKG_BILIBILI, PKG_DOUYIN, PKG_XIAOHONGSHU, PKG_ZHIHU)) {
                        val base = migratedDefaults[pkg] ?: continue
                        migratedDefaults[pkg] = base.copy(
                            dailyUnlockLimit = if (limit != null) minOf(base.dailyUnlockLimit, limit) else base.dailyUnlockLimit,
                            maxSingleSessionMinutes = if (minutes != null) minOf(base.maxSingleSessionMinutes, minutes) else base.maxSingleSessionMinutes,
                            cooldownMinutes = if (cooldown != null) maxOf(base.cooldownMinutes, cooldown) else base.cooldownMinutes
                        )
                    }
                }
                appsMap.putAll(migratedDefaults)
            }

            require(appsMap.isNotEmpty()) { "Constitution must contain at least one app rule" }

            val calPeriod = obj.getAsJsonObject("calibration_period")?.let { calEl ->
                CalibrationPeriodRule(
                    enabled = calEl.get("enabled")?.asBoolean ?: false,
                    durationDays = calEl.get("duration_days")?.asInt ?: 3,
                    startedAtMs = calEl.get("started_at_ms")?.asLong ?: 0L,
                    endsAtMs = calEl.get("ends_at_ms")?.asLong ?: 0L,
                    enforceSleepProtection = calEl.get("enforce_sleep_protection")?.asBoolean ?: true,
                    setupLocked = calEl.get("setup_locked")?.asBoolean ?: false
                )
            } ?: CalibrationPeriodRule()

            val parsed = DigitalConstitution(
                version = CURRENT_VERSION,
                sleepProtection = sleepRule,
                appRules = appsMap,
                ruleChangeCooldownHours = ruleChangeCooldown,
                failClosedOnLlmError = failClosed,
                calibrationPeriod = calPeriod
            )
            require(parsed.isValid()) { "Constitution validation failed" }
            return parsed
        }

        private fun parseTimeStrict(raw: String): Pair<Int, Int> {
            val parts = raw.trim().split(":")
            require(parts.size == 2) { "Invalid time format: $raw" }
            val h = parts[0].toIntOrNull() ?: throw IllegalArgumentException("Invalid hour: $raw")
            val m = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Invalid minute: $raw")
            require(h in 0..23 && m in 0..59) { "Time out of range: $raw" }
            return h to m
        }
    }
}

data class PendingConstitutionChange(
    val proposed: DigitalConstitution,
    val requestedAtMs: Long,
    val effectiveAtMs: Long,
    val classification: PolicyChangeClassification
)

data class ConstitutionLoadResult(
    val constitution: DigitalConstitution,
    val recoveredFromBackup: Boolean = false,
    val failClosedLocked: Boolean = false,
    val errorDetail: String? = null
)

data class ProposalOutcome(
    val accepted: Boolean,
    val appliedImmediately: Boolean,
    val classification: PolicyChangeClassification?,
    val effectiveAtMs: Long,
    val message: String
)

class ConstitutionRepository(
    private val filesDir: File,
    private val comparator: PolicyComparator = DefaultPolicyComparator()
) {
    constructor(context: Context) : this(context.filesDir)

    private val activeFile = File(filesDir, "constitution.json")
    private val backupFile = File(filesDir, "constitution.backup.json")
    private val pendingFile = File(filesDir, "pending_constitution.json")
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    @Volatile
    var lastLoadResult: ConstitutionLoadResult? = null
        private set

    fun loadActiveDetailed(nowMs: Long = System.currentTimeMillis()): ConstitutionLoadResult {
        filesDir.mkdirs()
        promotePendingIfReady(nowMs)

        if (!activeFile.exists()) {
            val def = DigitalConstitution()
            val serialized = def.toJsonString()
            writeAtomic(activeFile, serialized)
            writeAtomic(backupFile, serialized)
            return ConstitutionLoadResult(def).also { lastLoadResult = it }
        }

        val activeAttempt = runCatching {
            val raw = activeFile.readText()
            val obj = JsonParser.parseString(raw).asJsonObject
            val rawVersion = obj.get("version")?.asInt ?: 1
            val parsed = DigitalConstitution.fromJson(raw)
            if (rawVersion < DigitalConstitution.CURRENT_VERSION) {
                val upgraded = parsed.toJsonString()
                writeAtomic(activeFile, upgraded)
                writeAtomic(backupFile, upgraded)
            } else if (!backupFile.exists()) {
                writeAtomic(backupFile, parsed.toJsonString())
            }
            parsed
        }

        activeAttempt.getOrNull()?.let { valid ->
            return ConstitutionLoadResult(valid).also { lastLoadResult = it }
        }

        // Preserve corrupted active config for diagnosis before recovery.
        val corruptErr = activeAttempt.exceptionOrNull()?.message ?: "unknown parse error"
        val corruptCopy = File(filesDir, "constitution.corrupt.${nowMs}.json")
        runCatching { activeFile.copyTo(corruptCopy, overwrite = true) }

        if (backupFile.exists()) {
            val backupAttempt = runCatching { DigitalConstitution.fromJson(backupFile.readText()) }
            backupAttempt.getOrNull()?.let { recovered ->
                writeAtomic(activeFile, recovered.toJsonString())
                return ConstitutionLoadResult(
                    constitution = recovered,
                    recoveredFromBackup = true,
                    errorDetail = corruptErr
                ).also { lastLoadResult = it }
            }
        }

        // Fail-Closed: never silently fall back to looser defaults when both active and backup fail.
        val lockdown = DigitalConstitution.failClosedLockdown()
        writeAtomic(activeFile, lockdown.toJsonString())
        return ConstitutionLoadResult(
            constitution = lockdown,
            failClosedLocked = true,
            errorDetail = corruptErr
        ).also { lastLoadResult = it }
    }

    fun loadActive(nowMs: Long = System.currentTimeMillis()): DigitalConstitution =
        loadActiveDetailed(nowMs).constitution

    fun getPending(): PendingConstitutionChange? {
        if (!pendingFile.exists()) return null
        return runCatching {
            val obj = JsonParser.parseString(pendingFile.readText()).asJsonObject
            val proposed = DigitalConstitution.fromJson(obj.getAsJsonObject("proposed").toString())
            val clsName = obj.get("classification")?.asString ?: PolicyChangeClassification.WEAKER.name
            val classification = runCatching { PolicyChangeClassification.valueOf(clsName) }
                .getOrDefault(PolicyChangeClassification.WEAKER)
            PendingConstitutionChange(
                proposed = proposed,
                requestedAtMs = obj.get("requested_at_ms").asLong,
                effectiveAtMs = obj.get("effective_at_ms").asLong,
                classification = classification
            )
        }.getOrNull()
    }

    fun cancelPending(): Boolean = if (pendingFile.exists()) pendingFile.delete() else false

    fun proposeUpdate(
        newConstitution: DigitalConstitution,
        nowMs: Long = System.currentTimeMillis()
    ): ProposalOutcome {
        if (!newConstitution.sleepProtection.isValid()) {
            return ProposalOutcome(
                accepted = false,
                appliedImmediately = false,
                classification = null,
                effectiveAtMs = 0L,
                message = "睡眠保护起止时间不能相同（否则等同于没有睡眠保护），已拒绝保存。"
            )
        }
        if (!newConstitution.isValid()) {
            return ProposalOutcome(
                accepted = false,
                appliedImmediately = false,
                classification = null,
                effectiveAtMs = 0L,
                message = "配置参数不合法（请检查冷静期、次数或时长限制），已拒绝保存。"
            )
        }

        val current = loadActive(nowMs)
        val classification = comparator.compare(current, newConstitution)
        return when (classification) {
            PolicyChangeClassification.STRICTER,
            PolicyChangeClassification.EQUIVALENT -> {
                val serialized = newConstitution.toJsonString()
                writeAtomic(activeFile, serialized)
                writeAtomic(backupFile, serialized)
                pendingFile.delete()
                val msg = if (classification == PolicyChangeClassification.STRICTER) {
                    "检测到规则收紧（STRICTER），新宪法已立即生效。"
                } else {
                    "规则未发生实质变化（EQUIVALENT），已保存。"
                }
                ProposalOutcome(
                    accepted = true,
                    appliedImmediately = true,
                    classification = classification,
                    effectiveAtMs = nowMs,
                    message = msg
                )
            }

            PolicyChangeClassification.WEAKER,
            PolicyChangeClassification.MIXED -> {
                val cooldownHours = current.ruleChangeCooldownHours.coerceAtLeast(1)
                val effectiveAt = nowMs + cooldownHours * 3600_000L
                val wrapper = JsonObject().apply {
                    addProperty("requested_at_ms", nowMs)
                    addProperty("effective_at_ms", effectiveAt)
                    addProperty("classification", classification.name)
                    add("proposed", newConstitution.toJsonObject())
                }
                writeAtomic(pendingFile, gson.toJson(wrapper))
                val label = if (classification == PolicyChangeClassification.MIXED) "混合变更（含放宽项）" else "规则放宽"
                ProposalOutcome(
                    accepted = true,
                    appliedImmediately = false,
                    classification = classification,
                    effectiveAtMs = effectiveAt,
                    message = "检测到${label}（${classification.name}），已进入 ${cooldownHours} 小时冷静期。"
                )
            }
        }
    }

    private fun promotePendingIfReady(nowMs: Long) {
        val pending = getPending() ?: return
        if (nowMs >= pending.effectiveAtMs) {
            val serialized = pending.proposed.toJsonString()
            writeAtomic(activeFile, serialized)
            writeAtomic(backupFile, serialized)
            pendingFile.delete()
        }
    }

    private fun writeAtomic(target: File, content: String) {
        filesDir.mkdirs()
        val temp = File(filesDir, "${target.name}.tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            temp.delete()
        }
        if (!target.exists()) {
            throw IOException("Failed to persist ${target.name}")
        }
    }
}
