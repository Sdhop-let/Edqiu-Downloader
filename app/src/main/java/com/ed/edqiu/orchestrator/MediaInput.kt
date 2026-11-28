package com.ed.edqiu.orchestrator

/**
 * 下载输入（平台无关的中性描述，orchestrator 全链路的统一入参）。
 *
 * 波 2 由 PlatformResolver 适配器从 PostUrlParser.parse(rawUrl) 的 PostRef 产物映射：
 * - PostRef.Tweet(id) → [Platform.X] + postId=id（DownloaderClient.launchTweet:96 规范化
 *   为 `https://x.com/i/status/{id}` 后进引擎链）；
 * - PostRef.BskyPost(handle, rkey, url) → [Platform.BLUESKY] + postId=rkey
 *   （DownloaderClient.blueskyDownload:306 通道，rkey 同时是收件箱 sidecar 的 tweetId 口径，
 *   DownloaderClient.kt:447）；
 * - PostRef.Instagram → [Platform.INSTAGRAM]：识别不下载（PostUrlParser.kt:11 占位口径），
 *   orchestrator 层以「无可用引擎」失败语义表达，不再硬编码文案分支。
 */
data class MediaInput(
    val rawUrl: String,
    val platform: Platform,
    /** 平台帖 id：X=tweetId（纯数字）、Bluesky=rkey（字母数字）、IG=shortcode。 */
    val postId: String,
    /** 规范化 URL（X 链 = `https://x.com/i/status/{id}`；Bluesky = 帖子页官方形态）。 */
    val normalizedUrl: String? = null,
    /**
     * 平台解析前可预期的媒体类型（未知=空集）。影响引擎选择的媒体类型过滤：
     * 空集时只做平台匹配（解析后才知道内容的场景，如 X 混合推文）。
     */
    val expectedMediaKinds: Set<MediaKind> = emptySet(),
    /**
     * 帖子作者 handle（波 2 增量字段，带默认值不破坏既有构造点）：
     * Bluesky=解析出的 handle（编排层 pending 占位任务的 uploader 口径，DownloaderClient.kt:338）；
     * X=null（pending 任务 uploader 固定 "unknown"，DownloaderClient.kt:115）。
     */
    val authorHandle: String? = null,
)
