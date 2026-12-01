package neth.iecal.curbox.guardian.calibration

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import java.io.File

class CalibrationStore(context: Context) {

    private val appContext = context.applicationContext
    private val dbHelper: CalibrationDbHelper
        get() = getHelper(appContext)
    private val gson = Gson()

    fun insertSession(session: CalibrationSession): Long {
        val values = ContentValues().apply {
            put("package_name", session.packageName)
            put("app_name", session.appName)
            put("start_ms", session.startMs)
            put("end_ms", session.endMs)
            put("duration_sec", session.durationSec)
            put("tool_sec", session.toolSec)
            put("detail_sec", session.detailSec)
            put("feed_sec", session.feedSec)
            put("short_video_sec", session.shortVideoSec)
            put("surface_summary", session.surfaceSummary)
            put("segments_json", gson.toJson(session.segments))
            put("esm_label", session.esmLabel)
            put("source", session.source)
        }
        return dbHelper.writableDatabase.insertWithOnConflict(
            TABLE_SESSIONS,
            null,
            values,
            SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    fun updateEsmLabel(sessionId: Long, label: String): Boolean {
        val normalized = label.trim().uppercase()
        if (normalized !in setOf("", "L0", "L1", "L2")) return false
        val values = ContentValues().apply {
            put("esm_label", normalized)
        }
        val rows = dbHelper.writableDatabase.update(
            TABLE_SESSIONS,
            values,
            "id = ?",
            arrayOf(sessionId.toString())
        )
        return rows > 0
    }

    fun listRecentSessions(limit: Int = 80): List<CalibrationSession> {
        val listType = object : TypeToken<List<ActivitySegment>>() {}.type
        val result = mutableListOf<CalibrationSession>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT id, package_name, app_name, start_ms, end_ms, duration_sec,
                   tool_sec, detail_sec, feed_sec, short_video_sec,
                   surface_summary, segments_json, esm_label, source
            FROM $TABLE_SESSIONS
            ORDER BY start_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val segJson = c.getString(11)
                val segs: List<ActivitySegment> = runCatching {
                    gson.fromJson<List<ActivitySegment>>(segJson, listType)
                }.getOrNull().orEmpty()
                result.add(
                    CalibrationSession(
                        id = c.getLong(0),
                        packageName = c.getString(1),
                        appName = c.getString(2),
                        startMs = c.getLong(3),
                        endMs = c.getLong(4),
                        durationSec = c.getInt(5),
                        toolSec = c.getInt(6),
                        detailSec = c.getInt(7),
                        feedSec = c.getInt(8),
                        shortVideoSec = c.getInt(9),
                        surfaceSummary = c.getString(10),
                        segments = segs,
                        esmLabel = c.getString(12),
                        source = c.getString(13)
                    )
                )
            }
        }
        return result
    }

    fun countStats(): Pair<Int, Int> {
        var total = 0
        var labeled = 0
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT COUNT(*),
                   COALESCE(SUM(CASE WHEN esm_label IN ('L0','L1','L2') THEN 1 ELSE 0 END), 0)
            FROM $TABLE_SESSIONS
            """.trimIndent(),
            null
        ).use { c ->
            if (c.moveToFirst()) {
                total = c.getInt(0)
                labeled = c.getInt(1)
            }
        }
        return total to labeled
    }

    fun importFromSystemUsageEvents(lookbackHours: Int = 24): Int {
        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return 0
        val constitution = GuardianEnforcementBridge.getActiveConstitution(appContext)
        val managedAppNames = constitution.appRules.mapValues { it.value.appName }
        if (managedAppNames.isEmpty()) return 0

        val nowMs = System.currentTimeMillis()
        val startMs = nowMs - lookbackHours * 3_600_000L
        val events = runCatching { usm.queryEvents(startMs, nowMs) }.getOrNull() ?: return 0

        val rawTransitions = mutableListOf<RawActivityEvent>()
        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            val pkg = ev.packageName ?: continue
            when (ev.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED ->
                    rawTransitions.add(RawActivityEvent(pkg, ev.className.orEmpty(), ev.timeStamp, true))
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED ->
                    rawTransitions.add(RawActivityEvent(pkg, ev.className.orEmpty(), ev.timeStamp, false))
            }
        }

        val sessions = buildSessionsFromUsageEvents(rawTransitions, managedAppNames, nowMs)
        var inserted = 0
        for (session in sessions) {
            if (insertSession(session) > 0L) {
                inserted++
            }
        }
        return inserted
    }

    fun exportJsonl(): File {
        val outDir = appContext.getExternalFilesDir("exports") ?: appContext.filesDir
        outDir.mkdirs()
        val file = File(outDir, "guardian_calibration_sessions.jsonl")
        val all = listRecentSessions(2000).reversed()
        file.writeText(all.joinToString("\n") { it.toJsonLine() })
        return file
    }

    data class RawActivityEvent(
        val packageName: String,
        val className: String,
        val timestampMs: Long,
        val isResumed: Boolean
    )

    private class CalibrationDbHelper(appCtx: Context) :
        SQLiteOpenHelper(appCtx, "guardian_calibration.db", null, 1) {

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE $TABLE_SESSIONS (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    package_name TEXT NOT NULL,
                    app_name TEXT NOT NULL,
                    start_ms INTEGER NOT NULL,
                    end_ms INTEGER NOT NULL,
                    duration_sec INTEGER NOT NULL,
                    tool_sec INTEGER NOT NULL,
                    detail_sec INTEGER NOT NULL,
                    feed_sec INTEGER NOT NULL,
                    short_video_sec INTEGER NOT NULL,
                    surface_summary TEXT NOT NULL,
                    segments_json TEXT NOT NULL,
                    esm_label TEXT NOT NULL DEFAULT '',
                    source TEXT NOT NULL DEFAULT 'realtime',
                    UNIQUE(package_name, start_ms)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX idx_cal_start ON $TABLE_SESSIONS(start_ms DESC)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        private const val TABLE_SESSIONS = "calibration_sessions"
        private const val MIN_SESSION_SEC = 10
        private const val SESSION_GAP_SPLIT_MS = 90_000L

        @Volatile
        private var sharedHelper: CalibrationDbHelper? = null

        private fun getHelper(context: Context): CalibrationDbHelper {
            return sharedHelper ?: synchronized(this) {
                sharedHelper ?: CalibrationDbHelper(context.applicationContext).also { sharedHelper = it }
            }
        }

        fun buildSessionsFromUsageEvents(
            events: List<RawActivityEvent>,
            managedAppNames: Map<String, String>,
            nowMs: Long
        ): List<CalibrationSession> {
            val sessions = mutableListOf<CalibrationSession>()
            var openPkg: String? = null
            var openStartMs = 0L
            var openLastActiveMs = 0L
            var activeCls = ""
            var activeSegStartMs = 0L
            var segs = mutableListOf<ActivitySegment>()

            fun closeActiveSegment(endTs: Long) {
                val pkg = openPkg ?: return
                if (activeSegStartMs <= 0L || endTs <= activeSegStartMs) {
                    activeSegStartMs = 0L
                    return
                }
                val durSec = ((endTs - activeSegStartMs) / 1000L).toInt().coerceAtLeast(1)
                val info = ChineseFeedSurfaceClassifier.classify(pkg, activeCls)
                segs.add(ActivitySegment(activeCls, info.surface, info.label, durSec))
                activeSegStartMs = 0L
                openLastActiveMs = endTs
            }

            fun flushOpenSession(endTs: Long) {
                val pkg = openPkg ?: return
                closeActiveSegment(endTs)
                val sessionEnd = maxOf(openLastActiveMs, openStartMs)
                val totalSec = ((sessionEnd - openStartMs) / 1000L).toInt()
                if (totalSec >= MIN_SESSION_SEC && segs.isNotEmpty()) {
                    val appName = managedAppNames[pkg] ?: pkg
                    sessions.add(
                        CalibrationAnalyzer.buildSessionFromSegments(
                            packageName = pkg,
                            appName = appName,
                            startMs = openStartMs,
                            endMs = sessionEnd,
                            rawSegments = segs,
                            source = "system_import"
                        )
                    )
                }
                openPkg = null
                openStartMs = 0L
                openLastActiveMs = 0L
                activeCls = ""
                activeSegStartMs = 0L
                segs = mutableListOf()
            }

            for (ev in events.sortedBy { it.timestampMs }) {
                if (ev.isResumed) {
                    if (ev.packageName !in managedAppNames) {
                        flushOpenSession(ev.timestampMs)
                        continue
                    }
                    if (openPkg != null &&
                        (openPkg != ev.packageName ||
                            (openLastActiveMs > 0L && ev.timestampMs - openLastActiveMs > SESSION_GAP_SPLIT_MS))
                    ) {
                        flushOpenSession(minOf(ev.timestampMs, openLastActiveMs.takeIf { it > 0L } ?: ev.timestampMs))
                    }
                    if (openPkg == null) {
                        openPkg = ev.packageName
                        openStartMs = ev.timestampMs
                        openLastActiveMs = ev.timestampMs
                    } else {
                        closeActiveSegment(ev.timestampMs)
                    }
                    activeCls = ev.className
                    activeSegStartMs = ev.timestampMs
                } else {
                    val pkg = openPkg ?: continue
                    if (ev.packageName == pkg && (ev.className.isBlank() || ev.className == activeCls)) {
                        closeActiveSegment(ev.timestampMs)
                    }
                }
            }

            if (openPkg != null) {
                val endTs = if (activeSegStartMs > 0L) nowMs else openLastActiveMs
                flushOpenSession(endTs)
            }
            return sessions
        }
    }
}
