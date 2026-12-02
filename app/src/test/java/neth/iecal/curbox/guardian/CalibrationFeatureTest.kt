package neth.iecal.curbox.guardian

import neth.iecal.curbox.guardian.calibration.ActivitySegment
import neth.iecal.curbox.guardian.calibration.AppSurfaceType
import neth.iecal.curbox.guardian.calibration.CalibrationAnalyzer
import neth.iecal.curbox.guardian.calibration.CalibrationSession
import neth.iecal.curbox.guardian.calibration.CalibrationStore
import neth.iecal.curbox.guardian.calibration.CalibrationTracker
import neth.iecal.curbox.guardian.calibration.ChineseFeedSurfaceClassifier
import neth.iecal.curbox.guardian.policy.DigitalConstitution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationFeatureTest {

    @Test
    fun classifiesRealChineseFeedActivitiesAccurately() {
        val xhsHome = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_XIAOHONGSHU,
            "com.xingin.xhs.index.v2.IndexActivityV2"
        )
        assertEquals(AppSurfaceType.FEED_HOME, xhsHome.surface)

        val xhsVideo = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_XIAOHONGSHU,
            "com.xingin.matrix.detail.activity.DetailFeedActivity"
        )
        assertEquals(AppSurfaceType.FEED_SHORT_VIDEO, xhsVideo.surface)

        val xhsNote = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_XIAOHONGSHU,
            "com.xingin.matrix.notedetail.NoteDetailActivity"
        )
        assertEquals(AppSurfaceType.CONTENT_DETAIL, xhsNote.surface)

        val xhsSearch = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_XIAOHONGSHU,
            "com.xingin.alioth.search.GlobalSearchActivity"
        )
        assertEquals(AppSurfaceType.TOOL_SEARCH, xhsSearch.surface)

        val xhsChat = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_XIAOHONGSHU,
            "com.xingin.im.ui.activity.ChatActivity"
        )
        assertEquals(AppSurfaceType.TOOL_MESSAGE, xhsChat.surface)

        val douyinFeed = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_DOUYIN,
            "com.ss.android.ugc.aweme.main.MainActivity"
        )
        assertEquals(AppSurfaceType.FEED_SHORT_VIDEO, douyinFeed.surface)

        val douyinCommerce = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_DOUYIN,
            "com.ss.android.ugc.aweme.detail.ui.DetailActivity",
            windowTexts = listOf("附近美食团购", "立即抢购 ¥39")
        )
        assertEquals(AppSurfaceType.TOOL_COMMERCE_PAY, douyinCommerce.surface)

        val biliStory = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_BILIBILI,
            "com.bilibili.video.story.StoryVideoActivity"
        )
        assertEquals(AppSurfaceType.FEED_SHORT_VIDEO, biliStory.surface)

        val biliDetail = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_BILIBILI,
            "com.bilibili.ship.theseus.detail.UnitedBizDetailsActivity"
        )
        assertEquals(AppSurfaceType.CONTENT_DETAIL, biliDetail.surface)

        val zhihuShort = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_ZHIHU,
            "com.zhihu.android.feature.short_container_feature.ui.ShortContainerHostActivity"
        )
        assertEquals(AppSurfaceType.FEED_SHORT_VIDEO, zhihuShort.surface)

        val zhihuContent = ChineseFeedSurfaceClassifier.classify(
            DigitalConstitution.PKG_ZHIHU,
            "com.zhihu.android.ContentActivity"
        )
        assertEquals(AppSurfaceType.CONTENT_DETAIL, zhihuContent.surface)
    }

    @Test
    fun mergesAdjacentSurfaceSummaryAndComputesProfile() {
        val summary = CalibrationAnalyzer.buildSurfaceSummary(
            listOf(
                ActivitySegment("Index1", AppSurfaceType.FEED_HOME, "小红书首页瀑布流", 20),
                ActivitySegment("Index2", AppSurfaceType.FEED_HOME, "小红书首页瀑布流", 22),
                ActivitySegment("Search", AppSurfaceType.TOOL_SEARCH, "小红书搜索", 70),
                ActivitySegment("Note", AppSurfaceType.CONTENT_DETAIL, "小红书图文笔记详情", 125)
            )
        )
        assertEquals("🌊 小红书首页瀑布流 42秒 → 🔍 小红书搜索 1分10秒 → 📄 小红书图文笔记详情 2分5秒", summary)

        val s1 = CalibrationSession(
            id = 1,
            packageName = DigitalConstitution.PKG_XIAOHONGSHU,
            appName = "小红书",
            startMs = 1000L,
            endMs = 131_000L,
            durationSec = 130,
            toolSec = 90,
            detailSec = 40,
            feedSec = 0,
            shortVideoSec = 0,
            surfaceSummary = "🔍 小红书搜索 1分30秒",
            segments = emptyList(),
            esmLabel = "L0"
        )
        val s2 = CalibrationSession(
            id = 2,
            packageName = DigitalConstitution.PKG_BILIBILI,
            appName = "哔哩哔哩",
            startMs = 200_000L,
            endMs = 1_100_000L,
            durationSec = 900,
            toolSec = 0,
            detailSec = 900,
            feedSec = 0,
            shortVideoSec = 0,
            surfaceSummary = "📄 B站正片/长视频播放 15分钟",
            segments = emptyList(),
            esmLabel = "L1"
        )
        val s3 = CalibrationSession(
            id = 3,
            packageName = DigitalConstitution.PKG_DOUYIN,
            appName = "抖音",
            startMs = 2_000_000L,
            endMs = 3_200_000L,
            durationSec = 1200,
            toolSec = 0,
            detailSec = 0,
            feedSec = 0,
            shortVideoSec = 1200,
            surfaceSummary = "🎬 抖音短视频推荐流 20分钟",
            segments = emptyList(),
            esmLabel = "L2"
        )

        val profile = CalibrationAnalyzer.summarize(listOf(s1, s2, s3))
        assertEquals(3, profile.totalSessions)
        assertEquals(3, profile.labeledSessions)
        assertEquals(1, profile.l0Count)
        assertEquals(1, profile.l1Count)
        assertEquals(1, profile.l2Count)
        assertEquals(900, profile.avgL1Sec)
        assertTrue(profile.topDriftApps.first().startsWith("抖音"))
        assertTrue(profile.recommendations.any { it.contains("15分钟") })
    }

    @Test
    fun buildsSessionsFromRawUsageEventsAndFiltersShortNoise() {
        val managed = mapOf(
            DigitalConstitution.PKG_XIAOHONGSHU to "小红书",
            DigitalConstitution.PKG_ZHIHU to "知乎"
        )
        val events = listOf(
            // Session 1: XHS 75s across home + search + note
            CalibrationStore.RawActivityEvent(DigitalConstitution.PKG_XIAOHONGSHU, "com.xingin.xhs.index.v2.IndexActivityV2", 10_000L, true),
            CalibrationStore.RawActivityEvent(DigitalConstitution.PKG_XIAOHONGSHU, "com.xingin.alioth.search.GlobalSearchActivity", 30_000L, true),
            CalibrationStore.RawActivityEvent(DigitalConstitution.PKG_XIAOHONGSHU, "com.xingin.matrix.notedetail.NoteDetailActivity", 60_000L, true),
            CalibrationStore.RawActivityEvent(DigitalConstitution.PKG_XIAOHONGSHU, "com.xingin.matrix.notedetail.NoteDetailActivity", 85_000L, false),
            // Short noise < 10s in Zhihu -> ignored
            CalibrationStore.RawActivityEvent(DigitalConstitution.PKG_ZHIHU, "com.zhihu.android.app.ui.activity.MainActivity", 90_000L, true),
            CalibrationStore.RawActivityEvent("com.miui.home", "com.miui.home.launcher.Launcher", 95_000L, true)
        )

        val sessions = CalibrationStore.buildSessionsFromUsageEvents(events, managed, nowMs = 100_000L)
        assertEquals(1, sessions.size)
        val s = sessions.first()
        assertEquals(DigitalConstitution.PKG_XIAOHONGSHU, s.packageName)
        assertEquals(75, s.durationSec)
        assertEquals(30, s.toolSec)
        assertEquals(25, s.detailSec)
        assertEquals(20, s.feedSec)
    }

    @Test
    fun ignoresVolumeAndHyperOsOverlayWindowsButDetectsRealAppExit() {
        assertTrue(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "miui.systemui.plugin",
                className = "miui.systemui.volume.VolumeDialogImpl",
                isFullScreen = false
            )
        )
        assertTrue(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "com.android.systemui",
                className = "com.android.systemui.volume.VolumeDialogImpl",
                isFullScreen = false
            )
        )
        assertTrue(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "android",
                className = "com.android.server.policy.VolumeDialogImpl",
                isFullScreen = false
            )
        )
        assertTrue(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "com.miui.securitycenter",
                className = "android.widget.PopupWindow",
                isFullScreen = false
            )
        )
        assertTrue(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "com.guardian.app",
                className = "android.widget.Toast",
                isFullScreen = false
            )
        )
        assertFalse(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "com.miui.home",
                className = "com.miui.home.launcher.Launcher",
                isFullScreen = true
            )
        )
        assertFalse(
            CalibrationTracker.shouldIgnoreNonTrackedWindow(
                packageName = "com.tencent.mm",
                className = "com.tencent.mm.ui.LauncherUI",
                isFullScreen = true
            )
        )
    }
}
