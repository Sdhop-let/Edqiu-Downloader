package com.ed.edqiu.orchestrator

/**
 * 引擎能力快照（静态声明，引擎注册时给出，波 2 由各 Adapter 提供实例）。
 *
 * 映射既有实现（引用真实文件与符号）：
 * - fxtwitter（downloader/InternalMediaDownloader.kt:53）：X / IMAGE+VIDEO、
 *   supportsRangeResumption=true（≥8MB Range 探测 + `.p<i>` 段并行续传，
 *   InternalMediaDownloader.kt:557-688）、限流风险低；
 * - ytdlp（service/YoutubeDLService.kt:44）：X+BLUESKY / VIDEO、supportsMuxing=true
 *   （formatSelector `bestvideo+bestaudio/best`，DownloaderClient.kt:566 注释）、
 *   清晰度档位最高（可拉 video-only 自适应流）；
 * - thirdparty（downloader/ThirdPartyApiResolver.kt:26）：X / IMAGE+VIDEO、
 *   限流风险中、默认关闭——启用性（ThirdPartyApiPreferences.isConfigured 门控，
 *   DownloaderClient.kt:750）由 preflight Blocked 表达，不进本静态快照。
 */
data class EngineCapability(
    val engineId: String,
    /** 引擎支持的平台集合（Platform 与 PostRef 语义对齐）。 */
    val platforms: Set<Platform>,
    /** 引擎可产出的媒体类型集合。 */
    val mediaKinds: Set<MediaKind>,
    /** 引擎需要认证态（Cookie）才可用；运行时有效性经 [com.ed.edqiu.orchestrator.EngineSelection.Candidate.authValid] 传入。 */
    val requiresAuth: Boolean = false,
    /** 可产出的最高视频短边档位（0=不适用/未知）。档位口径同 DownloaderClient.bitrateToQualityLabel（2160p>1080p>720p…）。 */
    val maxQualityShortEdge: Int = 0,
    /** video-only 源 + 音频合并能力（对应 VideoSourcePolicy.Format.selector 的 `id+audioId` 语义，VideoSourcePolicy.kt:17）。 */
    val supportsMuxing: Boolean = false,
    /** HTTP Range 断点续传能力（对应 InternalMediaDownloader 分段续传原语）。 */
    val supportsRangeResumption: Boolean = false,
    val rateLimitRisk: RateLimitRisk = RateLimitRisk.NONE,
)
