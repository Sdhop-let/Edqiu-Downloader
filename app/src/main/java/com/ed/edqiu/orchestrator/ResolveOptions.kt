package com.ed.edqiu.orchestrator

/**
 * 解析/下载选项（波 2 从 DownloaderClient.launch 参数与偏好仓库映射）。
 */
data class ResolveOptions(
    /** 下载车道：双线隔离口径见 [DownloadLane]（downloader/DownloadLanes.kt）。 */
    val lane: DownloadLane = DownloadLane.USER,
    /**
     * 代理 URL（波 2 映射 ProxyPreferences → toProxyUrl，含「调用方未显式传则读设置」
     * 的智能代理逻辑，DownloaderClient.kt:139/347 现状）。
     */
    val proxyUrl: String? = null,
    /**
     * 用户线失败才计全局熔断（DownloadEngineHealth 双线隔离，DownloaderClient.kt:213 注释口径）。
     * 默认随 lane：USER=true、SUBSCRIPTION=false。
     */
    val countTowardBreaker: Boolean = lane == DownloadLane.USER,
    /** 解析阶段超时（毫秒）。既有口径：FXTwitter API ~2s、AppView 两步 <10s，取宽裕值。 */
    val resolveTimeoutMs: Long = 30_000L,
)

/** 单个媒体项（解析产物，平台无关；字段口径与 ThirdPartyApiResolver.ThirdPartyMedia 一致）。 */
data class ResolvedMedia(
    val url: String,
    val kind: MediaKind,
    /** 扩展名（image 缺省按 URL format 参数/后缀实推，ThirdPartyApiResolver.kt:93 口径）。 */
    val ext: String? = null,
    /** 画质标签（bitrateToQualityLabel 档位字符串，如 "1080p"；未知=null）。 */
    val quality: String? = null,
    val thumbnailUrl: String? = null,
)

/**
 * 解析结果。映射既有三类产物（波 2 逐字段适配）：
 * - BlueskyPostResolver.BskyPostData（BlueskyPostResolver.kt:45，作者/文案/发布时间随解析带出）；
 * - InternalMediaDownloader FXTwitter JSON 提取的媒体列表（InternalMediaDownloader.kt:99-109）；
 * - ThirdPartyApiResolver.ThirdPartyMedia（ThirdPartyApiResolver.kt:28）。
 */
data class ResolveResult(
    val postId: String,
    val platform: Platform,
    val authorHandle: String? = null,
    val authorName: String? = null,
    val avatarUrl: String? = null,
    val caption: String? = null,
    /** 发布时间（epoch ms；FXTwitter parsePublishedAt / Bsky record.createdAt 口径）。 */
    val publishedAt: Long? = null,
    /** 本帖媒体清单（引用帖/外链卡媒体不属于本帖，解析层已过滤——BlueskyPostResolver.kt:23 口径）。 */
    val medias: List<ResolvedMedia>,
)
