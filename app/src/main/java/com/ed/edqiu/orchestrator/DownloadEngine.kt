package com.ed.edqiu.orchestrator

/**
 * 统一下载引擎接口（阶段 2 核心抽象，波 2 由既有引擎适配实现）。
 *
 * [id] 必须复用 DownloadEngineHealth 的既有常量值（DownloadEngineHealth.kt:21-25）：
 * "fxtwitter" | "ytdlp" | "thirdparty" | "bsky"——熔断/亲和记账按 id 归位，
 * 波 2 适配器直接映射，不改健康中枢。
 */
interface DownloadEngine {
    /** 引擎 id（= DownloadEngineHealth.ENGINE_* 常量值）。 */
    val id: String

    /** 静态能力快照。 */
    val capabilities: EngineCapability

    /**
     * 执行前预检（熔断/亲和/配置/认证/能力），编排层据此决定执行或换引擎。
     * 波 2 适配实现：熔断/亲和判定委托 DownloadEngineHealth 既有方法（isEngineAvailable/
     * failedBefore），不复制判定逻辑。
     */
    suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight

    /**
     * 执行下载：落盘 + sidecar 写入是引擎内职责（InternalMediaDownloader.writeSidecar /
     * DownloaderClient.writeSidecar 现状）；进度/阶段/结果只通过 [sink] 回报，
     * 不直接触碰任务总线与收件箱聚合。
     */
    suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult

    /**
     * 取消（映射 DownloadCancellation.cancel 的「任务级 + session_{postId} 推文级」双信号
     * 语义，DownloadRepository.cancelDownload:43 现状；yt-dlp 进程级取消走
     * YoutubeDLService.cancelDownload:203 destroyProcessById）。
     */
    fun cancel(requestId: String)
}
