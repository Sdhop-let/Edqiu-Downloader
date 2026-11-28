package com.ed.edqiu.orchestrator

/**
 * 平台与媒体类型枚举（orchestrator 自有中性类型）。
 *
 * 与既有类型的关系（波 2 由适配器映射，本包零 import 既有 downloader/domain 类）：
 * - [Platform] ↔ domain.PostRef.Tweet/BskyPost/Instagram（PostUrlParser.kt:37 parse 产物）；
 * - [MediaKind] ↔ InternalMediaDownloader.MediaItem.kind（"image"/"video"）、
 *   ThirdPartyApiResolver.ThirdPartyMedia.kind、BlueskyPostResolver.BskyMedia.kind。
 */
enum class Platform { X, BLUESKY, INSTAGRAM, UNKNOWN }

/** 媒体类型（与既有引擎的 "video"/"image" 字符串口径对齐）。 */
enum class MediaKind { VIDEO, IMAGE }

/**
 * 下载车道：映射 downloader/DownloadLanes.kt 的双线隔离。
 * USER=用户手动下载（失败计全局熔断）；SUBSCRIPTION=订阅轮询自动下载（只记推文亲和）。
 * 波 2 由 SavedLinkRepository.requestDownload(manual=...) 参数映射。
 */
enum class DownloadLane { USER, SUBSCRIPTION }

/** 限流风险档位：引擎选择排序因子之一（第三方付费 API 与 FXTwitter 风险画像不同）。 */
enum class RateLimitRisk { NONE, LOW, MEDIUM, HIGH }
