package com.ed.edqiu.orchestrator.adapters

import android.content.Context
import com.ed.edqiu.data.model.DownloadCancelledException
import com.ed.edqiu.data.model.DownloadStatus
import com.ed.edqiu.data.model.DownloadTask
import com.ed.edqiu.data.preferences.ThirdPartyApiPreferences
import com.ed.edqiu.data.repository.DownloadCancellation
import com.ed.edqiu.data.repository.DownloadTaskBus
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.downloader.InternalMediaDownloader
import com.ed.edqiu.downloader.ThirdPartyApiResolver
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
import com.ed.edqiu.orchestrator.Platform
import com.ed.edqiu.orchestrator.RateLimitRisk
import com.ed.edqiu.orchestrator.TaskIdScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * 步骤⑤（设计文档 §5-5）：引擎三 thirdparty——[ThirdPartyApiResolver] 解析 +
 * [InternalMediaDownloader.downloadFile]/writeSidecar 共享原语落盘，
 * 自旧 DownloaderClient.thirdPartyFallback:743-874 **原样迁移**。
 *
 * 启用性以 preflight 表达（不靠注册表裁剪，设计 §2）：
 * - 未配置（ThirdPartyApiPreferences.isConfigured=false）→ [EnginePreflight.Blocked]
 *   （文案与旧 :751 逐字一致）；
 * - 熔断/亲和 → [EnginePreflight.Skip]（文案与旧 :757 逐字一致）。
 *
 * 健康写路径（与旧实现逐条对齐）：解析失败/全部失败 → 仅用户线 recordEngineFailure +
 * 恒 markTweetFailed；部分成功 → 仅 markTweetFailed（P2 审计修复口径）；全量成功 →
 * recordEngineSuccess + markTweetSuccess。
 *
 * 注意：任务 ID 前缀 tpapi_ 不在收件箱实时进度归并正则内（xinvox_/ytdlp_），
 * 下载中心仍可见任务，收件箱卡片以最终落库状态为准（旧 :737 注释原样保留）。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 5「回滚=删文件」）。
 */
class ThirdPartyEngine(
    private val context: Context,
    private val internal: InternalMediaDownloader,
) : DownloadEngine {

    override val id: String = DownloadEngineHealth.ENGINE_THIRD_PARTY

    override val capabilities: EngineCapability = EngineCapability(
        engineId = id,
        platforms = setOf(Platform.X),
        mediaKinds = setOf(MediaKind.IMAGE, MediaKind.VIDEO),
        rateLimitRisk = RateLimitRisk.MEDIUM,
    )

    override suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight {
        val postId = request.input.postId
        // 未配置 → Blocked（结构性不可用）；文案与旧 thirdPartyFallback:751 逐字一致
        if (!ThirdPartyApiPreferences(context).isConfigured) {
            return EnginePreflight.Blocked(listOf("第三方 API 兜底未配置（设置 → 网络与认证）"))
        }
        // 熔断/亲和 → Skip；文案与旧 :757 逐字一致
        val affinity = DownloadEngineHealth.failedBefore(postId, id)
        val breaker = !DownloadEngineHealth.isEngineAvailable(id)
        return when {
            affinity || breaker -> EnginePreflight.Skip("第三方 API 兜底暂不可用（熔断/近期失败）", breakerOpen = breaker)
            else -> EnginePreflight.Ready()
        }
    }

    override suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult {
        val postId = request.input.postId
        val url = request.input.normalizedUrl ?: "https://x.com/i/status/$postId"
        val proxy = AdapterIo.proxyUrlToSettings(request.options.proxyUrl)
        val health = DownloadEngineHealth
        val manual = request.options.countTowardBreaker

        val apiPrefs = ThirdPartyApiPreferences(context)
        val medias = ThirdPartyApiResolver()
            .resolve(postId, apiPrefs.getEndpoint(), apiPrefs.getApiKey(), proxy)
            .fold(
                onSuccess = { it },
                onFailure = { error ->
                    if (manual) {
                        health.recordEngineFailure(id, error.message)
                    }
                    health.markTweetFailed(postId, id)
                    return EngineResult.Failed(
                        classify("第三方 API 解析失败：${error.message ?: "未知错误"}", error)
                    )
                },
            )

        sink.onPhase(com.ed.edqiu.orchestrator.TaskPhase.DOWNLOADING)
        return withContext(Dispatchers.IO) {
            val outputDir = AdapterIo.outputDir(context)
            val artifacts = mutableListOf<DownloadedArtifact>()
            var lastError: String? = null
            // 2026-11-21 审计修复：取消语义——任一媒体被取消则整单 Cancelled（与引擎一
            // cancelledAny 同口径），绝不带取消进入「部分成功即终局」判定
            var cancelledAny = false

            medias.forEachIndexed { index, media ->
                val mediaIndex = index + 1
                val target = File(outputDir, AdapterIo.sanitizeName("tpapi_${postId}_$mediaIndex.${media.ext}"))
                val task = DownloadTask(
                    id = TaskIdScheme.thirdParty(postId, mediaIndex),
                    url = url,
                    title = "第三方 API 兜底下载",
                    thumbnail = media.thumbnail ?: media.url,
                    uploader = "unknown",
                    formatId = "thirdparty",
                    quality = media.quality,
                    ext = media.ext,
                    status = DownloadStatus.DOWNLOADING
                )
                DownloadTaskBus.add(task)
                DownloadCancellation.register(task.id)

                runCatching {
                    internal.downloadFile(media.url, target, proxy, taskId = task.id)
                    internal.writeSidecar(
                        mediaFile = target,
                        sourceUrl = url,
                        tweetId = postId,
                        uploader = "unknown",
                        authorName = null,
                        caption = null,
                        thumbnail = media.thumbnail,
                        quality = media.quality,
                        mediaIndex = mediaIndex,
                        mediaType = if (media.kind == "image") "IMAGE" else "VIDEO",
                        ext = media.ext
                    )
                }.onSuccess {
                    val downloadedAt = target.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                    artifacts += DownloadedArtifact(
                        postId = postId,
                        filePath = target.absolutePath,
                        mediaKind = if (media.kind == "image") MediaKind.IMAGE else MediaKind.VIDEO,
                        mediaIndex = mediaIndex,
                        downloadedAt = downloadedAt,
                        thumbnailUrl = media.thumbnail ?: media.url,
                        sizeBytes = target.length(),
                        sidecarWritten = true,
                    )
                    DownloadTaskBus.updateTask(task.id) {
                        it.copy(
                            status = DownloadStatus.COMPLETED,
                            outputPath = target.absolutePath,
                            progress = 100f,
                            completedAt = downloadedAt
                        )
                    }
                }.onFailure { error ->
                    lastError = error.message
                    val cancelled = error is DownloadCancelledException ||
                        error is CancellationException ||
                        DownloadCancellation.isCancelled(task.id) ||
                        DownloadCancellation.isCancelled("session_$postId")
                    if (cancelled) cancelledAny = true
                    DownloadTaskBus.updateTask(task.id) {
                        it.copy(
                            status = if (cancelled) DownloadStatus.CANCELLED else DownloadStatus.FAILED,
                            errorMessage = if (cancelled) "下载已取消" else (error.message ?: "下载失败")
                        )
                    }
                }
                DownloadCancellation.unregister(task.id)
            }

            when {
                cancelledAny -> EngineResult.Cancelled
                artifacts.isNotEmpty() && artifacts.size >= medias.size -> {
                    health.recordEngineSuccess(id)
                    health.markTweetSuccess(postId)
                    EngineResult.Completed(artifacts)
                }
                artifacts.isNotEmpty() -> {
                    // P2 审计修复（2026-11-21）：部分成功 ≠ 整单成功——旧实现只下到 1 个媒体
                    // 也置 DOWNLOADED + attempt 清零，后续请求被 AlreadyDownloaded 短路，
                    // 缺的媒体永不补（引擎一有 PartialMediaDownloadException 续传语义，引擎三
                    // 漏掉同一语义）。保持 FAILED + 亲和记账交重试补齐；已落盘文件 sidecar 在位。
                    health.markTweetFailed(postId, id)
                    EngineResult.Failed(
                        EngineError.PartialIncomplete(
                            detail = "第三方兜底部分成功（${artifacts.size}/${medias.size}），将重试补齐"
                        )
                    )
                }
                else -> {
                    if (manual) {
                        health.recordEngineFailure(id, lastError)
                    }
                    health.markTweetFailed(postId, id)
                    EngineResult.Failed(
                        classify("第三方 API 链接下载失败：${lastError ?: "未知错误"}", null)
                    )
                }
            }
        }
    }

    override fun cancel(requestId: String) {
        // 落盘循环按 taskId（tpapi_{postId}_{n}）轮询 DownloadCancellation，
        // 推文级信号一并下发（与既有取消语义一致）
        DownloadCancellation.cancel("session_$requestId")
    }

    private fun classify(message: String, cause: Throwable?): EngineError = when (cause) {
        is SocketTimeoutException -> EngineError.Timeout(detail = message)
        is IOException -> EngineError.Network(detail = message)
        else -> EngineError.Unknown(detail = message, cause = cause)
    }
}
