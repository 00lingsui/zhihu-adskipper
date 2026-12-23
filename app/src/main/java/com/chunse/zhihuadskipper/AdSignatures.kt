package com.chunse.zhihuadskipper

/**
 * 广告特征库。
 *
 * 知乎的广告 Activity 类名经过混淆且会随版本变化，所以不写死具体类名，
 * 而是用「关键字命中」的方式判断；关键字列表保持保守，避免误杀正常页面。
 *
 * 「跳过」按钮的识别也不只看文案：很多广告 SDK 的跳过按钮是自绘 View
 * 或 ImageView，根本没有文本节点，所以同时支持
 * contentDescription 和资源 id 名（tv_skip / iv_close / btn_jump ...）。
 */
object AdSignatures {

    /**
     * 命中即认为是独立广告页的关键字（全部小写比较）。
     * 刻意不包含单独的 "splash"，因为知乎自己的启动页也叫 splash，
     * 直接 finish 可能导致应用启动异常。
     */
    private val AD_ACTIVITY_KEYWORDS = arrayOf(
        "adactivity",
        "ad_activity",
        "advertactivity",
        "advert_activity",
        "advertpage",
        "adpage",
        "ad_page",
        "adshow",
        "ad_show",
        "splashad",
        "splash_ad",
        "startupad",
        "startup_ad",
        "launchad",
        "launch_ad",
        "openad",
        "open_ad",
        "appopenad",
        "app_open_ad",
        "interstitialad",
        "interstitial_ad",
        "rewardvideo",
        "reward_video",
        "fullscreenvideo",
        "fullscreen_video"
    )

    /** 「跳过」按钮可能出现的文案 */
    private val SKIP_TEXTS = arrayOf(
        "跳过",
        "跳過", // 繁体
        "点击跳过",
        "关闭广告",
        "skip"
    )

    /** 跳过按钮文案的最大长度，超过就不可能是按钮（要容纳「跳过 5」这类倒计时） */
    private const val MAX_SKIP_TEXT_LENGTH = 12

    /** 资源 id 名里出现即认为是跳过按钮的词 */
    private val SKIP_ID_STRICT = arrayOf("skip", "jump", "跳过")

    /** 这些词单独出现不足以判定，必须和广告语义一起出现 */
    private val SKIP_ID_LOOSE = arrayOf("close", "dismiss", "quit", "exit", "cancel")

    /** 广告语义提示词 */
    private val AD_HINT_WORDS = arrayOf("ad", "splash", "advert", "banner")

    /**
     * 「屏幕上存在广告层」的判定关键字，用于给右上角盲点兜底放行。
     * 命中类名（简单名）或资源 id 名任意一个即认为有广告层。
     */
    private val AD_OVERLAY_KEYWORDS = arrayOf(
        "splash",
        "advert",
        "adcontainer",
        "ad_container",
        "adlayout",
        "ad_layout",
        "adroot",
        "ad_root",
        "openad",
        "open_ad",
        "adpage",
        "ad_page",
        "adview",
        "ad_view",
        "adholder",
        "ad_holder",
        "adwidget",
        "ad_widget"
    )

    fun isAdActivity(className: String): Boolean {
        if (className.isEmpty()) return false
        val lower = className.lowercase()
        return AD_ACTIVITY_KEYWORDS.any { lower.contains(it) }
    }

    /** 文案或 contentDescription 是否像「跳过」 */
    fun looksLikeSkipText(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > MAX_SKIP_TEXT_LENGTH) return false
        return SKIP_TEXTS.any { t.contains(it, ignoreCase = true) }
    }

    /** 资源 id 名是否像跳过按钮，例如 tv_skip / iv_jump / ad_close */
    fun looksLikeSkipId(id: String): Boolean {
        if (id.isEmpty()) return false
        val n = id.lowercase()
        if (SKIP_ID_STRICT.any { n.contains(it) }) return true
        if (AD_HINT_WORDS.any { n.contains(it) }) {
            return SKIP_ID_LOOSE.any { n.contains(it) }
        }
        return false
    }

    /** 类简单名 / 资源 id 名是否表明这是一个广告容器 */
    fun looksLikeAdOverlay(name: String): Boolean {
        if (name.isEmpty()) return false
        val n = name.lowercase()
        return AD_OVERLAY_KEYWORDS.any { n.contains(it) }
    }
}
