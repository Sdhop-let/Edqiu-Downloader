package com.ed.edqiu.orchestrator.adapters

import com.ed.edqiu.data.model.DownloadCancelledException
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.downloader.HlsBetterSourceException
import com.ed.edqiu.downloader.InternalMediaDownloader
import com.ed.edqiu.downloader.PartialMediaDownloadException
import com.ed.edqiu.downloader.TweetGoneException
import com.ed.edqiu.orchestrator.DownloadEngine
import com.ed.edqiu.orchestrator.DownloadRequest
import com.ed.edqiu.orchestrator.DownloadSink
import com.ed.edqiu.orchestrator.DownloadedArtifact
import com.ed.edqiu.orchestrator.EngineCapability
import com.ed.edqiu.orchestrator.EngineError
import com.ed.edqiu.orchestrator.EngineHealthSnapshot
import com.ed.edqiu.orchestrator.EnginePreflight
import com.ed.edqiu.orchestrator.EngineResult
import com.ed.edqiu.orchestrator.MediaKind
import com.ed.edqiu.orchestrator.RateLimitRisk
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * 步骤③（设计文档 §5-3）：引擎一 fxtwitter——包装
 * [InternalMediaDownloader.downloadTweet]（落盘/sidecar/清单/段并行续传全部留在引擎内）。
 *
 * 健康写路径保持在 Adapter 执行点（与旧 DownloaderClient.launchEngines:153-228 逐条对齐，
 * 设计 §3.1「熔断/亲和写路径不换手」）：
 * - 成功 → recordEngineSuccess + markTweetSuccess；
 * - TweetGone（确定性知识）→ recordEngineSuccess（不计失败，旧 :171 口径）；
 * - Partial（部分媒体等待续传）→ recordEngineSuccess（不打熔断/亲和，旧 :179 口径）；
 * - 其他失败 → 仅用户线 recordEngineFailure + 恒 markTweetFailed（双线隔离，旧 :213-216）。
 *
 * 能力声明（如实，见 EngineCapability KDoc）：X / IMAGE+VIDEO、Range 续传支持、限流风险低。
 * HlsBetterSourceException 死路径（2026-11-20 后无抛出点）不为它建分类/迁移回退链，
 * 误抛时按 Unknown 走通用失败路径（设计 §6 风险 6）。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 3「回滚=删文件」）。
 */
class FxtwitterEngine(private val internal: InternalMediaDownloader) : DownloadEngine {

    override val id: String = DownloadEngineHealth.ENGINE_FXTWITTER

    override val capabilities: EngineCapability = EngineCapability(
        engineId = id,
        platforms = setOf(com.ed.edqiu.orchestrator.Platform.X),
        mediaKinds = setOf(MediaKind.IMAGE, MediaKind.VIDEO),
        supportsRangeResumption = true, // ≥8MB Range 探测 + .p<i> 段并行续传（InternalMediaDownloader.kt:557-688）
        rateLimitRisk = RateLimitRisk.LOW,
    )

    override suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight {
        val postId = request.input.postId
        return when {
            // 2026-10-17 文案口径：区分熔断（该说冷却）与推文亲和（该说近期失败过）——
            // 两条文案进 X 链失败聚合（「内部下载失败（…）」），与旧代码逐字一致
            postId in health.recentFailedPostIds ->
                EnginePreflight.Skip("FXTwitter 近期失败过已跳过", breakerOpen = false)
            !health.available ->
                EnginePreflight.Skip(
                    "FXTwitter 引擎熔断中${health.breakerNote ?: ""}",
                    breakerOpen = true,
                )
            else -> EnginePreflight.Ready()
        }
    }

    override suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult {
        val postId = request.input.postId
        // 旧链路传给 downloadTweet 的是规范化 URL（launchTweet:96 / launchEngines:159 口径）
        val normalizedUrl = request.input.normalizedUrl ?: "https://x.com/i/status/$postId"
        val proxy = AdapterIo.proxyUrlToSettings(request.options.proxyUrl)
        val health = DownloadEngineHealth

        sink.onPhase(com.ed.edqiu.orchestrator.TaskPhase.DOWNLOADING)
        val outcome = internal.downloadTweet(rawUrl = normalizedUrl, proxy = proxy)
        return outcome.fold(
            onSuccess = { files ->
                if (files.isNotEmpty()) {
                    health.recordEngineSuccess(id)
                    health.markTweetSuccess(postId)
                    EngineResult.Completed(files.map { it.toArtifact() })
                } else {
                    // 防御分支（与旧 launchEngines:161-166 一致）：空成功不记账，
                    // 以可降级失败进下一引擎
                    EngineResult.Failed(EngineError.Unknown(detail = "推文中没有可下载的媒体"))
                }
            },
            onFailure = { error ->
                when (error) {
                    // 确定性知识：不计引擎失败、跳过全部回退（旧 :169-173）
                    is TweetGoneException -> {
                        health.recordEngineSuccess(id)
                        EngineResult.Failed(EngineError.PostGone(detail = error.message))
                    }
                    // 取消不是失败：不记账（旧 :174-176）
                    is DownloadCancelledException, is CancellationException ->
                        EngineResult.Cancelled
                    // API 与已落盘媒体均有效：不打熔断/亲和（旧 :177-181）
                    is PartialMediaDownloadException -> {
                        health.recordEngineSuccess(id)
                        EngineResult.Failed(
                            EngineError.PartialIncomplete(detail = error.message ?: "部分媒体等待续传")
                        )
                    }
                    // 2026-11-20 起无抛出点的死路径（旧 :182-210 的 HLS 路由分支不迁移）：
                    // 按通用失败处理（设计 §6 风险 6「不为它建分类」）
                    is HlsBetterSourceException ->
                        recordFailureAndFail(request, EngineError.Unknown(detail = error.message, cause = error))
                    else -> recordFailureAndFail(request, classify(error))
                }
            },
        )
    }

    override fun cancel(requestId: String) {
        // downloadTweet 内部轮询 DownloadCancellation（session_{postId} 推文级 +
        // xinvox_{postId}_{n} 任务级），引擎级取消信号由编排层经 DownloadCancellation 下发
        com.ed.edqiu.data.repository.DownloadCancellation.cancel("session_$requestId")
    }

    /** 通用失败：双线隔离记账（仅用户线计熔断）+ 可降级失败。 */
    private fun recordFailureAndFail(request: DownloadRequest, error: EngineError): EngineResult {
        val health = DownloadEngineHealth
        if (request.options.countTowardBreaker) {
            health.recordEngineFailure(id, error.detail)
        }
        health.markTweetFailed(request.input.postId, id)
        return EngineResult.Failed(error)
    }

    private fun classify(error: Throwable): EngineError = when (error) {
        is SocketTimeoutException -> EngineError.Timeout(detail = error.message)
        is IOException -> EngineError.Network(detail = error.message)
        else -> EngineError.Unknown(detail = error.message, cause = error)
    }

    /** DownloadedFile → DownloadedArtifact 逐字段映射（设计 §2 映射表）。 */
    private fun InternalMediaDownloader.DownloadedFile.toArtifact(): DownloadedArtifact {
        val file = java.io.File(filePath)
        val (index, kind) = AdapterIo.parseArtifactMeta(filePath)
        return DownloadedArtifact(
            postId = tweetId,
            filePath = filePath,
            mediaKind = kind,
            mediaIndex = index,
            downloadedAt = downloadedAt,
            authorId = authorId,
            authorName = authorName,
            caption = caption,
            thumbnailUrl = thumbnailUrl,
            publishedAt = publishedAt,
            sizeBytes = if (file.isFile) file.length() else 0L,
            sidecarWritten = true, // downloadTweet 成功路径已写 sidecar（收件箱配对口径）
        )
    }
}
