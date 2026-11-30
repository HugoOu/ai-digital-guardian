package neth.iecal.curbox.guardian.audit

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.JsonObject
import neth.iecal.curbox.guardian.policy.GrantHistorySummary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class GuardianEvent(
    val id: Long = 0,
    val eventType: String, // guardian.access.granted | guardian.access.denied | guardian.policy.changed | guardian.session.expired
    val timestampMs: Long,
    val packageName: String,
    val conditionId: String,
    val userReason: String,
    val intent: String,
    val taskSummary: String,
    val parserMode: String,
    val policyRuleHit: String,
    val approved: Boolean,
    val grantedMinutes: Int
) {
    fun toJsonLine(): String = JsonObject().apply {
        addProperty("event", eventType)
        addProperty("timestamp_ms", timestampMs)
        addProperty(
            "timestamp_iso",
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(timestampMs))
        )
        addProperty("package_name", packageName)
        addProperty("condition_id", conditionId)
        addProperty("user_reason", userReason)
        addProperty("intent", intent)
        addProperty("task_summary", taskSummary)
        addProperty("parser_mode", parserMode)
        addProperty("policy_rule_hit", policyRuleHit)
        addProperty("approved", approved)
        addProperty("granted_minutes", grantedMinutes)
    }.toString()
}

interface GrantHistoryLookup {
    fun getGrantHistory(packageName: String, nowMs: Long = System.currentTimeMillis()): GrantHistorySummary
}

/**
 * Pure JVM helper mirroring GuardianEventStore's split query semantics:
 * - daily grant counts reset at local 00:00
 * - lastGrantTimestampMs is queried globally without date boundary so midnight cooldowns cannot be bypassed.
 */
class InMemoryGrantHistoryStore(
    private val timeZone: TimeZone = TimeZone.getDefault()
) : GrantHistoryLookup {
    private val events = mutableListOf<GuardianEvent>()

    fun record(event: GuardianEvent) {
        events.add(event)
    }

    override fun getGrantHistory(packageName: String, nowMs: Long): GrantHistorySummary {
        val startOfDay = GuardianEventStore.computeStartOfDayMs(nowMs, timeZone)
        val grantedForPkg = events.asSequence()
            .filter { it.packageName == packageName }
            .filter { it.approved && it.eventType == EVENT_ACCESS_GRANTED }
            .filter { it.timestampMs <= nowMs }

        val todayTotal = grantedForPkg.count { it.timestampMs >= startOfDay }
        val todayEntertainment = grantedForPkg.count {
            it.timestampMs >= startOfDay && it.intent == "limited_entertainment"
        }
        val lastGrantTs = grantedForPkg.maxOfOrNull { it.timestampMs }
        return GrantHistorySummary(
            todayTotalGrants = todayTotal,
            todayEntertainmentGrants = todayEntertainment,
            lastGrantTimestampMs = lastGrantTs
        )
    }

    companion object {
        const val EVENT_ACCESS_GRANTED = "guardian.access.granted"
    }
}

class GuardianEventStore(context: Context) : GrantHistoryLookup {

    private val appContext: Context = context.applicationContext
    private val dbHelper: AuditDbHelper
        get() = getHelper(appContext)

    fun insert(event: GuardianEvent): Long {
        val values = ContentValues().apply {
            put("event_type", event.eventType)
            put("timestamp_ms", event.timestampMs)
            put("package_name", event.packageName)
            put("condition_id", event.conditionId)
            put("user_reason", event.userReason)
            put("intent", event.intent)
            put("task_summary", event.taskSummary)
            put("parser_mode", event.parserMode)
            put("policy_rule_hit", event.policyRuleHit)
            put("approved", if (event.approved) 1 else 0)
            put("granted_minutes", event.grantedMinutes)
        }
        return dbHelper.writableDatabase.insert("events", null, values)
    }

    override fun getGrantHistory(packageName: String, nowMs: Long): GrantHistorySummary {
        val startOfDay = computeStartOfDayMs(nowMs, TimeZone.getDefault())

        var todayTotal = 0
        var todayEntertainment = 0
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT
                COUNT(*),
                COALESCE(SUM(CASE WHEN intent = 'limited_entertainment' THEN 1 ELSE 0 END), 0)
            FROM events
            WHERE package_name = ?
              AND approved = 1
              AND event_type = 'guardian.access.granted'
              AND timestamp_ms >= ?
              AND timestamp_ms <= ?
            """.trimIndent(),
            arrayOf(packageName, startOfDay.toString(), nowMs.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                todayTotal = cursor.getInt(0)
                todayEntertainment = cursor.getInt(1)
            }
        }

        // Unbounded across midnight so cooldowns granted before 00:00 stay active after 00:00.
        var lastGrantTs: Long? = null
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT MAX(timestamp_ms)
            FROM events
            WHERE package_name = ?
              AND approved = 1
              AND event_type = 'guardian.access.granted'
              AND timestamp_ms <= ?
            """.trimIndent(),
            arrayOf(packageName, nowMs.toString())
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                lastGrantTs = cursor.getLong(0)
            }
        }

        return GrantHistorySummary(
            todayTotalGrants = todayTotal,
            todayEntertainmentGrants = todayEntertainment,
            lastGrantTimestampMs = lastGrantTs
        )
    }

    fun getTodayStats(nowMs: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val startOfDay = computeStartOfDayMs(nowMs, TimeZone.getDefault())
        var granted = 0
        var denied = 0
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT
                COALESCE(SUM(CASE WHEN event_type = 'guardian.access.granted' AND approved = 1 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN event_type = 'guardian.access.denied' AND approved = 0 THEN 1 ELSE 0 END), 0)
            FROM events
            WHERE timestamp_ms >= ?
            """.trimIndent(),
            arrayOf(startOfDay.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                granted = c.getInt(0)
                denied = c.getInt(1)
            }
        }
        return granted to denied
    }

    fun listRecent(limit: Int = 50): List<GuardianEvent> {
        val result = mutableListOf<GuardianEvent>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT id, event_type, timestamp_ms, package_name, condition_id, user_reason,
                   intent, task_summary, parser_mode, policy_rule_hit, approved, granted_minutes
            FROM events
            ORDER BY timestamp_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    GuardianEvent(
                        id = c.getLong(0),
                        eventType = c.getString(1),
                        timestampMs = c.getLong(2),
                        packageName = c.getString(3),
                        conditionId = c.getString(4),
                        userReason = c.getString(5),
                        intent = c.getString(6),
                        taskSummary = c.getString(7),
                        parserMode = c.getString(8),
                        policyRuleHit = c.getString(9),
                        approved = c.getInt(10) == 1,
                        grantedMinutes = c.getInt(11)
                    )
                )
            }
        }
        return result
    }

    fun exportJsonl(): File {
        val outDir = appContext.getExternalFilesDir("exports") ?: appContext.filesDir
        outDir.mkdirs()
        val file = File(outDir, "guardian_events.jsonl")
        val all = listRecent(2000).reversed()
        file.writeText(all.joinToString("\n") { it.toJsonLine() })
        return file
    }

    private class AuditDbHelper(appCtx: Context) :
        SQLiteOpenHelper(appCtx, "guardian_audit.db", null, 2) {

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    event_type TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL,
                    package_name TEXT NOT NULL,
                    condition_id TEXT NOT NULL,
                    user_reason TEXT NOT NULL,
                    intent TEXT NOT NULL,
                    task_summary TEXT NOT NULL,
                    parser_mode TEXT NOT NULL,
                    policy_rule_hit TEXT NOT NULL,
                    approved INTEGER NOT NULL,
                    granted_minutes INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX idx_events_pkg_ts ON events(package_name, timestamp_ms)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE events ADD COLUMN package_name TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_events_pkg_ts ON events(package_name, timestamp_ms)")
            }
        }
    }

    companion object {
        @Volatile
        private var sharedHelper: AuditDbHelper? = null

        private fun getHelper(context: Context): AuditDbHelper {
            return sharedHelper ?: synchronized(this) {
                sharedHelper ?: AuditDbHelper(context.applicationContext).also { sharedHelper = it }
            }
        }

        fun computeStartOfDayMs(nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
            return Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }
}
