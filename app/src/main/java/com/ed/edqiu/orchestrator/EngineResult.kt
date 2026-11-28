package com.ed.edqiu.orchestrator

/**
 * 引擎产出的成品（对应 InternalMediaDownloader.DownloadedFile，InternalMediaDownloader.kt:55）。
 * 波 2 适配器逐字段映射；filePath 必须已落盘且非空才允许进本类型。
 */
data class DownloadedArtifact(
    val postId: String,
    val filePath: String,
    val mediaKind: MediaKind,
    /** 帖内序号（1 基，sidecar mediaIndex 口径：DownloaderClient.kt:943）。 */
    val mediaIndex: Int,
    val downloadedAt: Long = 0L,
    val authorId: String? = null,
    val authorName: String? = null,
    val caption: String? = null,
    val thumbnailUrl: String? = null,
    val publishedAt: Long? = null,
    val sizeBytes: Long = 0L,
    /** sidecar `.meta.json` 是否已在位（收件箱 DownloadMonitor 配对依赖，DownloaderClient.kt:937）。 */
    val sidecarWritten: Boolean = false,
)

/**
 * 引擎执行结果（映射 DownloaderClient.LaunchResult 各分支 + 引擎内部异常分类）。
 */
sealed interface EngineResult {
    /**
     * 全部媒体落盘成功：files.size >= medias.size。
     * 「部分成功 ≠ 整单成功」是既有审计口径（DownloaderClient.kt:502/508 与 :855/860 的
     * P2 修复：部分成功置 COMPLETED 会被 AlreadyDownloaded 短路，缺的媒体永不补）。
     */
    data class Completed(val artifacts: List<DownloadedArtifact>) : EngineResult

    /** 部分成功：保持失败 + 亲和记账交重试补齐（已落盘文件 sidecar 在位，不重复下载）。 */
    data class Partial(val artifacts: List<DownloadedArtifact>, val error: EngineError) : EngineResult

    data class Failed(val error: EngineError) : EngineResult

    /** 用户主动取消（对齐 LaunchResult.Cancelled 2026-11-21 审计修复口径）。 */
    data object Cancelled : EngineResult
}
