package neth.iecal.curbox.guardian.calibration

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ActivitySegment(
    val className: String,
    val surface: AppSurfaceType,
    val label: String,
    val durationSec: Int
)

data class CalibrationSession(
    val id: Long = 0L,
    val packageName: String,
    val appName: String,
    val startMs: Long,
    val endMs: Long,
    val durationSec: Int,
    val toolSec: Int,
    val detailSec: Int,
    val feedSec: Int,
    val shortVideoSec: Int,
    val surfaceSummary: String,
    val segments: List<ActivitySegment>,
    val esmLabel: String = "",
    val source: String = "realtime"
) {
    fun toJsonLine(): String = JsonObject().apply {
        addProperty("id", id)
        addProperty("package_name", packageName)
        addProperty("app_name", appName)
        addProperty("start_ms", startMs)
        addProperty(
            "start_iso",
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(startMs))
        )
        addProperty("end_ms", endMs)
        addProperty("duration_sec", durationSec)
        addProperty("tool_sec", toolSec)
        addProperty("detail_sec", detailSec)
        addProperty("feed_sec", feedSec)
        addProperty("short_video_sec", shortVideoSec)
        addProperty("surface_summary", surfaceSummary)
        addProperty("esm_label", esmLabel)
        addProperty("source", source)
        val arr = JsonArray()
        for (seg in segments) {
            arr.add(JsonObject().apply {
                addProperty("class_name", seg.className)
                addProperty("surface", seg.surface.name)
                addProperty("label", seg.label)
                addProperty("duration_sec", seg.durationSec)
            })
        }
        add("segments", arr)
    }.toString()
}

data class CalibrationConfig(
    val enabled: Boolean = true,
    val observeOnlyMode: Boolean = false,
    val esmNotifyEnabled: Boolean = true,
    val esmMinSessionSeconds: Int = 10,
    val useFloatingOverlay: Boolean = false
)

data class CalibrationProfileSummary(
    val totalSessions: Int,
    val labeledSessions: Int,
    val l0Count: Int,
    val l1Count: Int,
    val l2Count: Int,
    val avgL0Sec: Int,
    val avgL1Sec: Int,
    val avgL2Sec: Int,
    val totalToolSec: Int,
    val totalDetailSec: Int,
    val totalFeedSec: Int,
    val totalShortVideoSec: Int,
    val topDriftApps: List<String>,
    val recommendations: List<String>
)

object CalibrationAnalyzer {

    fun formatDurationSec(totalSec: Int): String {
        val sec = totalSec.coerceAtLeast(0)
        if (sec < 60) return "${sec}秒"
        val mins = sec / 60
        val rem = sec % 60
        return if (rem == 0) "${mins}分钟" else "${mins}分${rem}秒"
    }

    fun buildSurfaceSummary(segments: List<ActivitySegment>, maxSteps: Int = 4): String {
        if (segments.isEmpty()) return "📱 常规页面"
        val merged = mutableListOf<ActivitySegment>()
        for (seg in segments) {
            if (seg.durationSec <= 0) continue
            val last = merged.lastOrNull()
            if (last != null && last.label == seg.label && last.surface == seg.surface) {
                merged[merged.lastIndex] = last.copy(durationSec = last.durationSec + seg.durationSec)
            } else {
                merged.add(seg)
            }
        }
        if (merged.isEmpty()) return "📱 常规页面"
        val shown = merged.take(maxSteps).map { seg ->
            val icon = seg.surface.displayLabel.substringBefore(" ")
            "$icon ${seg.label} ${formatDurationSec(seg.durationSec)}"
        }
        val suffix = if (merged.size > maxSteps) " → …" else ""
        return shown.joinToString(" → ") + suffix
    }

    fun buildSessionFromSegments(
        packageName: String,
        appName: String,
        startMs: Long,
        endMs: Long,
        rawSegments: List<ActivitySegment>,
        source: String
    ): CalibrationSession {
        val mergedSegments = mutableListOf<ActivitySegment>()
        for (seg in rawSegments) {
            if (seg.durationSec <= 0) continue
            val last = mergedSegments.lastOrNull()
            if (last != null && last.className == seg.className && last.label == seg.label) {
                mergedSegments[mergedSegments.lastIndex] =
                    last.copy(durationSec = last.durationSec + seg.durationSec)
            } else {
                mergedSegments.add(seg)
            }
        }

        var toolSec = 0
        var detailSec = 0
        var feedSec = 0
        var shortVideoSec = 0
        for (seg in mergedSegments) {
            when (seg.surface) {
                AppSurfaceType.TOOL_SEARCH,
                AppSurfaceType.TOOL_MESSAGE,
                AppSurfaceType.TOOL_COMMERCE_PAY -> toolSec += seg.durationSec
                AppSurfaceType.CONTENT_DETAIL,
                AppSurfaceType.OTHER -> detailSec += seg.durationSec
                AppSurfaceType.FEED_HOME,
                AppSurfaceType.FEED_LIVE -> feedSec += seg.durationSec
                AppSurfaceType.FEED_SHORT_VIDEO -> shortVideoSec += seg.durationSec
            }
        }
        val totalDuration = ((endMs - startMs) / 1000L).toInt().coerceAtLeast(
            toolSec + detailSec + feedSec + shortVideoSec
        )

        return CalibrationSession(
            packageName = packageName,
            appName = appName,
            startMs = startMs,
            endMs = endMs,
            durationSec = totalDuration,
            toolSec = toolSec,
            detailSec = detailSec,
            feedSec = feedSec,
            shortVideoSec = shortVideoSec,
            surfaceSummary = buildSurfaceSummary(mergedSegments),
            segments = mergedSegments,
            esmLabel = "",
            source = source
        )
    }

    fun summarize(sessions: List<CalibrationSession>): CalibrationProfileSummary {
        val total = sessions.size
        val l0 = sessions.filter { it.esmLabel == "L0" }
        val l1 = sessions.filter { it.esmLabel == "L1" }
        val l2 = sessions.filter { it.esmLabel == "L2" }
        val labeled = l0.size + l1.size + l2.size

        val avgL0 = if (l0.isNotEmpty()) l0.sumOf { it.durationSec } / l0.size else 0
        val avgL1 = if (l1.isNotEmpty()) l1.sumOf { it.durationSec } / l1.size else 0
        val avgL2 = if (l2.isNotEmpty()) l2.sumOf { it.durationSec } / l2.size else 0

        val totalTool = sessions.sumOf { it.toolSec }
        val totalDetail = sessions.sumOf { it.detailSec }
        val totalFeed = sessions.sumOf { it.feedSec }
        val totalShort = sessions.sumOf { it.shortVideoSec }

        val topDrift = sessions
            .groupBy { it.appName }
            .mapNotNull { (appName, appSessions) ->
                val l2Count = appSessions.count { it.esmLabel == "L2" }
                val streamSec = appSessions.sumOf { it.feedSec + it.shortVideoSec }
                if (l2Count == 0 && streamSec < 60) {
                    null
                } else {
                    val text = if (l2Count > 0) {
                        "$appName（L2 ${l2Count}次，信息流/短视频 ${formatDurationSec(streamSec)}）"
                    } else {
                        "$appName（信息流/短视频 ${formatDurationSec(streamSec)}）"
                    }
                    Triple(l2Count, streamSec, text)
                }
            }
            .sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second })
            .take(3)
            .map { it.third }

        val recommendations = buildList {
            if (total == 0) {
                add("暂无轨迹数据：点击上方「导入系统近 24h 轨迹」，或开启无障碍守卫后正常使用受控应用。")
            } else {
                if (labeled < 5) {
                    add("已采集 $total 条轨迹，当前仅标注 $labeled 条；建议先标注 5~10 条 L0/L1/L2 样本以校准个人边界。")
                }
                if (l1.isNotEmpty()) {
                    add("你标注的「合理休闲 L1」平均时长为 ${formatDurationSec(avgL1)}，可将该时长设为单次娱乐配额基准。")
                }
                if (l2.isNotEmpty() || totalShort + totalFeed > totalTool + totalDetail) {
                    val streamPct = if (sessions.sumOf { it.durationSec } > 0) {
                        ((totalFeed + totalShort) * 100) / sessions.sumOf { it.durationSec }.coerceAtLeast(1)
                    } else 0
                    add("信息流与短视频流占比约 $streamPct%，后续可在进入竖屏流页面时触发温和漂移提醒，而不误拦搜索/团购页面。")
                }
            }
        }

        return CalibrationProfileSummary(
            totalSessions = total,
            labeledSessions = labeled,
            l0Count = l0.size,
            l1Count = l1.size,
            l2Count = l2.size,
            avgL0Sec = avgL0,
            avgL1Sec = avgL1,
            avgL2Sec = avgL2,
            totalToolSec = totalTool,
            totalDetailSec = totalDetail,
            totalFeedSec = totalFeed,
            totalShortVideoSec = totalShort,
            topDriftApps = topDrift,
            recommendations = recommendations
        )
    }
}
