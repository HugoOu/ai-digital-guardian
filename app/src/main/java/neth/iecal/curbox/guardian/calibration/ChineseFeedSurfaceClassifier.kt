package neth.iecal.curbox.guardian.calibration

import neth.iecal.curbox.guardian.policy.DigitalConstitution

enum class AppSurfaceType(
    val displayLabel: String,
    val suggestedTier: String
) {
    TOOL_SEARCH("🔍 主动搜索", "L0"),
    TOOL_MESSAGE("💬 私信沟通", "L0"),
    TOOL_COMMERCE_PAY("🛒 团购/订单/支付", "L0"),
    CONTENT_DETAIL("📄 正片/图文详情", "L1"),
    FEED_HOME("🌊 首页推荐流", "L2"),
    FEED_SHORT_VIDEO("🎬 竖屏短视频流", "L2"),
    FEED_LIVE("📺 直播间", "L2"),
    OTHER("📱 其他页面", "L1")
}

data class AppSurfaceInfo(
    val surface: AppSurfaceType,
    val label: String,
    val suggestedTier: String
)

/**
 * Maps real Android Activity classes (observed on Xiaomi HyperOS devices) and visible UI markers
 * across major domestic Chinese content/feed apps into semantic usage surfaces and L0/L1/L2 tiers.
 */
object ChineseFeedSurfaceClassifier {

    private val COMMERCE_TEXT_MARKERS = listOf(
        "团购",
        "立即抢购",
        "去支付",
        "立即支付",
        "确认订单",
        "核销",
        "外卖",
        "订单详情"
    )

    private val SEARCH_TEXT_MARKERS = listOf(
        "搜索结果",
        "大家都在搜",
        "综合排序",
        "销量"
    )

    fun classify(
        packageName: String,
        className: String?,
        windowTexts: Collection<String> = emptyList()
    ): AppSurfaceInfo {
        val pkg = packageName.trim().lowercase()
        val cls = className?.trim()?.lowercase().orEmpty()
        val normTexts = windowTexts.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }

        fun hasMarker(markers: List<String>): Boolean =
            normTexts.any { text -> markers.any { m -> text.contains(m) } }

        return when (pkg) {
            DigitalConstitution.PKG_DOUYIN -> classifyDouyin(cls, ::hasMarker)
            DigitalConstitution.PKG_XIAOHONGSHU -> classifyXiaohongshu(cls)
            DigitalConstitution.PKG_BILIBILI -> classifyBilibili(cls)
            DigitalConstitution.PKG_ZHIHU -> classifyZhihu(cls)
            else -> classifyGeneric(cls)
        }
    }

    private fun classifyDouyin(
        cls: String,
        hasMarker: (List<String>) -> Boolean
    ): AppSurfaceInfo {
        if (cls.contains("chatroomactivity") || cls.contains(".im.")) {
            return info(AppSurfaceType.TOOL_MESSAGE, "抖音私信")
        }
        if (cls.contains("search")) {
            return info(AppSurfaceType.TOOL_SEARCH, "抖音搜索")
        }
        if (cls.contains("poi") || cls.contains("goods") || cls.contains("order") ||
            cls.contains("pay") || cls.contains("cashier") || cls.contains("coupon") ||
            cls.contains("groupon") || cls.contains("life") || cls.contains("mall")
        ) {
            return info(AppSurfaceType.TOOL_COMMERCE_PAY, "抖音团购/订单/支付")
        }
        if (cls.contains("live")) {
            return info(AppSurfaceType.FEED_LIVE, "抖音直播")
        }
        if (cls.contains("detailactivity") || cls.contains("mainactivity")) {
            if (hasMarker(COMMERCE_TEXT_MARKERS)) {
                return info(AppSurfaceType.TOOL_COMMERCE_PAY, "抖音团购/订单/支付")
            }
            if (hasMarker(SEARCH_TEXT_MARKERS)) {
                return info(AppSurfaceType.TOOL_SEARCH, "抖音搜索")
            }
            return info(AppSurfaceType.FEED_SHORT_VIDEO, "抖音短视频推荐流")
        }
        return classifyGeneric(cls, appPrefix = "抖音")
    }

    private fun classifyXiaohongshu(cls: String): AppSurfaceInfo {
        if (cls.contains("globalsearchactivity") || cls.contains("search")) {
            return info(AppSurfaceType.TOOL_SEARCH, "小红书搜索")
        }
        if (cls.contains("chatactivity") || cls.contains("msgactivity") ||
            cls.contains("msgcenteractivity") || cls.contains(".im.")
        ) {
            return info(AppSurfaceType.TOOL_MESSAGE, "小红书私信")
        }
        if (cls.contains("order") || cls.contains("goods") || cls.contains("pay") ||
            cls.contains("checkout") || cls.contains("store")
        ) {
            return info(AppSurfaceType.TOOL_COMMERCE_PAY, "小红书商品/订单")
        }
        if (cls.contains("detailfeedactivity")) {
            return info(AppSurfaceType.FEED_SHORT_VIDEO, "小红书竖屏视频流")
        }
        if (cls.contains("alphaaudienceactivity") || cls.contains("live")) {
            return info(AppSurfaceType.FEED_LIVE, "小红书直播")
        }
        if (cls.contains("notedetailactivity") || cls.contains("notecommentactivity") || cls.contains("comment")) {
            return info(AppSurfaceType.CONTENT_DETAIL, "小红书图文笔记详情")
        }
        if (cls.contains("indexactivityv2")) {
            return info(AppSurfaceType.FEED_HOME, "小红书首页瀑布流")
        }
        return classifyGeneric(cls, appPrefix = "小红书")
    }

    private fun classifyBilibili(cls: String): AppSurfaceInfo {
        if (cls.contains("storyvideoactivity")) {
            return info(AppSurfaceType.FEED_SHORT_VIDEO, "B站竖屏短视频 Story")
        }
        if (cls.contains("unitedbizdetailsactivity") || cls.contains("videodetailsactivity") || cls.contains("bangumi")) {
            return info(AppSurfaceType.CONTENT_DETAIL, "B站正片/长视频播放")
        }
        if (cls.contains("search")) {
            return info(AppSurfaceType.TOOL_SEARCH, "B站搜索")
        }
        if (cls.contains("chat") || cls.contains("whisper") || cls.contains("message")) {
            return info(AppSurfaceType.TOOL_MESSAGE, "B站私信消息")
        }
        if (cls.contains("live")) {
            return info(AppSurfaceType.FEED_LIVE, "B站直播")
        }
        if (cls.contains("mainactivityv2")) {
            return info(AppSurfaceType.FEED_HOME, "B站首页推荐流")
        }
        return classifyGeneric(cls, appPrefix = "B站")
    }

    private fun classifyZhihu(cls: String): AppSurfaceInfo {
        if (cls.contains("shortcontainerhostactivity")) {
            return info(AppSurfaceType.FEED_SHORT_VIDEO, "知乎竖屏短视频")
        }
        if (cls.contains("contentactivity") || cls.contains("answer") ||
            cls.contains("article") || cls.contains("question")
        ) {
            return info(AppSurfaceType.CONTENT_DETAIL, "知乎问答/文章详情")
        }
        if (cls.contains("search")) {
            return info(AppSurfaceType.TOOL_SEARCH, "知乎搜索")
        }
        if (cls.contains("chat") || cls.contains("message")) {
            return info(AppSurfaceType.TOOL_MESSAGE, "知乎私信")
        }
        if (cls.contains("mainactivity")) {
            return info(AppSurfaceType.FEED_HOME, "知乎首页/热榜流")
        }
        return classifyGeneric(cls, appPrefix = "知乎")
    }

    private fun classifyGeneric(cls: String, appPrefix: String? = null): AppSurfaceInfo {
        val prefix = appPrefix?.let { "$it " }.orEmpty()
        return when {
            cls.contains("search") -> info(AppSurfaceType.TOOL_SEARCH, "${prefix}搜索")
            cls.contains("chat") || cls.contains("msg") || cls.contains(".im.") ->
                info(AppSurfaceType.TOOL_MESSAGE, "${prefix}私信沟通")
            cls.contains("pay") || cls.contains("order") || cls.contains("cashier") || cls.contains("checkout") ->
                info(AppSurfaceType.TOOL_COMMERCE_PAY, "${prefix}订单/支付")
            cls.contains("short") || cls.contains("reel") || cls.contains("story") ->
                info(AppSurfaceType.FEED_SHORT_VIDEO, "${prefix}短视频流")
            cls.contains("live") -> info(AppSurfaceType.FEED_LIVE, "${prefix}直播间")
            cls.contains("detail") || cls.contains("content") || cls.contains("player") ->
                info(AppSurfaceType.CONTENT_DETAIL, "${prefix}内容详情")
            cls.contains("main") || cls.contains("index") || cls.contains("home") ->
                info(AppSurfaceType.FEED_HOME, "${prefix}首页推荐流")
            else -> info(AppSurfaceType.OTHER, "${prefix}其他页面")
        }
    }

    private fun info(surface: AppSurfaceType, label: String): AppSurfaceInfo =
        AppSurfaceInfo(surface = surface, label = label, suggestedTier = surface.suggestedTier)
}
