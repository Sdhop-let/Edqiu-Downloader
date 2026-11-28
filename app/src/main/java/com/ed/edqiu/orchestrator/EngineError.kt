package com.ed.edqiu.orchestrator

/**
 * 引擎错误分类（封闭集合，编排层据此决策重试/降级/熔断记账）。
 * 每个分类映射既有异常语义（阶段 1 IntegrityFailed 等口径映射复用，不重造）：
 *
 * | EngineError       | 既有语义来源 |
 * |-------------------|---|
 * | PostGone          | TweetGoneException（InternalMediaDownloader.kt:31）/ BlueskyPostResolver.PostNotFoundException（:56）——确定性知识：不回退、不重试、不计熔断（DownloaderClient.kt:169-173） |
 * | PartialIncomplete | PartialMediaDownloadException（InternalMediaDownloader.kt:34）——API 与已落盘媒体均有效，不打熔断/亲和，重试仅补缺项 |
 * | Cancelled         | DownloadCancelledException / CancellationException（DownloaderClient.kt:174/356/704）——不是失败，不烧额度 |
 * | IntegrityFailed   | 阶段 1 完整性门禁语义（YtdlpEngineHashGuardTest / zipapp size 精确一致校验、sidecar tmp+rename 原子写失败等） |
 * | AuthFailed        | Cookie 失效（CookiePreferences 口径；yt-dlp 登录态内容拉不到） |
 * | RateLimited       | HTTP 429 / 风控（FXTwitter/XApiClient 层） |
 * | NoMedia           | 「推文中没有可下载的媒体」（InternalMediaDownloader.kt:109 / BlueskyPostResolver 纯文字帖） |
 * | Timeout / Network | HttpURLConnection / OkHttp IO 失败（断网期退避由 DownloadRetryPolicy 负责，fromSkip 不烧额度） |
 * | EngineCrash       | yt-dlp 进程崩溃/非零退出（YoutubeDLService.cancelDownload:203 destroyProcessById 口径） |
 * | Unknown           | 其余异常兜底 |
 */
sealed interface EngineError {
    val detail: String?
    val retriable: Boolean

    /** 永久失败：不回退、不重试、不计熔断。 */
    data class PostGone(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = false
    }

    /** 部分媒体等待续传：重试仅补缺项，不跨引擎重下整条推文。 */
    data class PartialIncomplete(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data object Cancelled : EngineError {
        override val detail: String? get() = "下载已取消"
        override val retriable: Boolean get() = false
    }

    data class AuthFailed(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data class RateLimited(override val detail: String? = null, val retryAfterMs: Long? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data class Timeout(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data class Network(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    /** 帖子存在但没有可下载媒体：确定性知识，不重试。 */
    data class NoMedia(override val detail: String? = "帖子里没有可下载的媒体") : EngineError {
        override val retriable: Boolean get() = false
    }

    /** 完整性/校验失败（哈希门禁、产物缺失、sidecar 写失败）：引擎更新/重试可修复。 */
    data class IntegrityFailed(override val detail: String? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data class EngineCrash(override val detail: String? = null, val cause: Throwable? = null) : EngineError {
        override val retriable: Boolean get() = true
    }

    data class Unknown(override val detail: String? = null, val cause: Throwable? = null) : EngineError {
        override val retriable: Boolean get() = true
    }
}
