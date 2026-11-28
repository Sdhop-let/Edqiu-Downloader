package com.ed.edqiu.domain

import java.util.regex.Pattern

/**
 * 帖子 URL 平台解析器（2026-11-28 E-0.1.3 多平台下载通道）。
 *
 * 下载调度（DownloaderClient.launch）的平台分派入口：X 推文继续走既有三层引擎链，
 * Bluesky 帖子走 E-0.1.3 新增的 Bluesky 通道（AppView 解析 → 图片直下 / 视频 yt-dlp HLS）。
 * Instagram（[PostRef.Instagram]）本版识别但不消费——订阅线已收录 IG 链接，
 * 下载通道待后续版本（保留占位使分派逻辑不必二次改动）。
 *
 * Bluesky 形态（与 SubscriptionManager.capture 的生成口径一致）：
 *   https://bsky.app/profile/{handle}/post/{rkey}
 * handle 可为普通域名式 handle（alice.bsky.social）或 did（did:plc:xxxxxxxx，含冒号）；
 * rkey 为 TID 字符串（字母数字）。宽容处理 @ 前缀与 www 主机。
 */
object PostUrlParser {

    private const val MAX_INPUT_LENGTH = 8_192

    /** X/Twitter status（委托既有 [TweetIdExtractor] 的严格口径）。 */
    private val X_STATUS: Pattern = TweetIdExtractor.patternForReuse()

    // Bluesky 帖子：host 宽容（bsky.app），handle 段允许 @ 前缀（parse 后统一剥离）、
    // 禁止 '/'（did 的 ':' 允许），rkey 字母数字
    private val BSKY_POST: Pattern = Pattern.compile(
        """(?i)(?<![A-Za-z0-9.])(?:https?://)?(?:www\.)?bsky\.app/profile/@?([A-Za-z0-9.:_-]+)/post/([A-Za-z0-9]+)(?![A-Za-z0-9])"""
    )

    // Instagram：/p/{shortcode}/ 或 /reel/{shortcode}/（本版识别不下载）
    private val INSTAGRAM_POST: Pattern = Pattern.compile(
        """(?i)(?<![A-Za-z0-9.])(?:https?://)?(?:www\.)?instagram\.com/(?:p|reel)/([A-Za-z0-9_-]+)"""
    )

    /** 从一段文本/URL 解析平台帖子引用。X 优先（存量行为不变）。 */
    fun parse(text: String?): PostRef? {
        if (text.isNullOrBlank()) return null
        val bounded = text.take(MAX_INPUT_LENGTH)
        X_STATUS.matcher(bounded).takeIf { it.find() }?.let { m ->
            return PostRef.Tweet(m.group(1))
        }
        BSKY_POST.matcher(bounded).takeIf { it.find() }?.let { m ->
            val handle = m.group(1).trimStart('@').lowercase()
            val rkey = m.group(2)
            return PostRef.BskyPost(handle, rkey, "https://bsky.app/profile/$handle/post/$rkey")
        }
        INSTAGRAM_POST.matcher(bounded).takeIf { it.find() }?.let { m ->
            return PostRef.Instagram(m.group(1))
        }
        return null
    }
}

/** 平台帖子引用（E-0.1.3 下载调度分派的输入；顶层声明便于跨包消费）。 */
sealed interface PostRef {
    /** X/Twitter 推文（tweet ID 纯数字，既有三层引擎链消费）。 */
    data class Tweet(val id: String) : PostRef

    /** Bluesky 帖子（rkey 非纯数字，AppView 通道消费）。 */
    data class BskyPost(
        val handle: String,
        val rkey: String,
        /** 规范化帖子页 URL（bsky.app 官方形态，详情/浏览器打开用）。 */
        val url: String,
    ) : PostRef {
        /** at:// 资源 URI（AppView getPosts/getPostThread 的 uris 参数）。 */
        fun atUri(did: String): String = "at://$did/app.bsky.feed.post/$rkey"
    }

    /** Instagram 帖子（E-0.1.3 识别不下载，占位）。 */
    data class Instagram(val shortcode: String) : PostRef
}
