package com.ed.edqiu.orchestrator.adapters

import android.content.Context
import com.ed.edqiu.data.model.DownloadCancelledException
import com.ed.edqiu.data.model.DownloadStatus
import com.ed.edqiu.data.model.DownloadTask
import com.ed.edqiu.data.model.MediaType
import com.ed.edqiu.data.repository.DownloadCancellation
import com.ed.edqiu.data.repository.DownloadTaskBus
import com.ed.edqiu.downloader.BlueskyPostResolver
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.downloader.InternalMediaDownloader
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
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * 步骤⑤（设计文档 §5-5）：Bluesky 通道引擎（id=DownloadEngineHealth.ENGINE_BSKY）——
 * 旧 DownloaderClient.blueskyDownload:306-526 **原样迁移**：
 * - 解析：[BlueskyPostResolver]（AppView 云控端点；PostNotFound = TweetGone 语义）；
 * - 图片：直连下载（[InternalMediaDownloader.downloadFile]），bskyMediaHosts 云控
 *   主机候选序重试；sidecar tweetId=rkey，收件箱配对不受纯数字 ID 口径影响；
 * - 视频：AppView 的 playlist 是 PDS blob HLS（m3u8）——交 [YtdlpEngine.downloadViaYtdlp]
 *   拉流合并（蓝视频转码单画质，无「更高画质源」，不进画质升级器）；
 * - 健康记账：独立 [DownloadEngineHealth.ENGINE_BSKY]，熔断/亲和/取消语义与 X 链同构。
 *
 * 平台能力画像（任务书 6.2 对照，逐项以真实代码行为为准）：
 * - 输入类型：仅 bsky.app 帖子页 URL（PostUrlParser.BSKY_POST 规则，handle/did+rkey）；
 * - 媒体类型：IMAGE（embed.images fullsize 直下）+ VIDEO（PDS blob HLS m3u8，yt-dlp 拉流）；
 * - 元数据：handle/displayName/avatar/caption/createdAt 随 getPosts 一次带出（sidecar 入库）；
 * - 认证：无（AppView 公共端点匿名访问，不存 Cookie/Token；私密账号帖子不可见→PostGone 同路）；
 * - 批量/订阅/分页：引擎只收单帖 rkey；作者时间线枚举在订阅线 SubscriptionManager
 *   （getAuthorFeed filter=posts_with_media），分页游标未实现（每轮取 TIMELINE_SCAN 条）；
 * - 质量选项：图片仅 fullsize 单档（ext 按 URL 尾部 @jpeg/@png/@webp 推断）；视频 HLS
 *   转码单画质，无更高画质源（不进画质升级器）；
 * - 错误码映射：PostGone/NoMedia/RateLimited/Timeout/Network/Unknown（见 [BskyErrorMapping]
 *   与 download 内 resolve 异常分支）；
 * - 条款限制：仅 bsky.app 公开 API/AppView 公共端点能力边界，不做认证绕过（任务书 0.2 规则 8）。
 *
 * 与旧代码的编排层上移差异（行为等价，时序不变）：
 * - `manual → clearTweetFailures` 与 `allEnginesBlockedForTweet → clear` 两步上移到
 *   编排层链起点（X 链 launchTweet 同构步骤，统一执行）；
 * - `pending_{rkey}` 占位任务上移到编排层（引擎被熔断/亲和跳过时不建占位，与旧 :317-331
 *   「先 skip 判定后建占位」次序一致）。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 5「回滚=删文件」）。
 */
class BskyDownloadEngine(
    private val context: Context,
    private val internal: InternalMediaDownloader,
    private val ytdlp: YtdlpEngine,
) : DownloadEngine {

    override val id: String = DownloadEngineHealth.ENGINE_BSKY

    override val capabilities: EngineCapability = EngineCapability(
        engineId = id,
        platforms = setOf(Platform.BLUESKY),
        mediaKinds = setOf(MediaKind.IMAGE, MediaKind.VIDEO),
        // AppView 公共端点匿名访问，无需登录态（对照 X 链 fxtwitter 同为 false）
        requiresAuth = false,
        // 蓝视频 = PDS blob HLS 转码单画质，无「更高画质源」可升档——0 = 档位不适用
        maxQualityShortEdge = 0,
        // HLS m3u8 交 yt-dlp `bestvideo+bestaudio/best` 拉流合并（expectedStreams=2）
        supportsMuxing = true,
        // 图片直下走 InternalMediaDownloader.downloadFile（≥8MB Range 探测分段续传）
        supportsRangeResumption = true,
        // AppView 公共端点存在匿名速率配额（429 已映射 RateLimited），风险低
        rateLimitRisk = RateLimitRisk.LOW,
    )

    override suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight {
        val rkey = request.input.postId
        // 文案与旧 blueskyDownload:320-324 逐字一致
        return when {
            rkey in health.recentFailedPostIds ->
                EnginePreflight.Skip("Bluesky 通道近期失败过已跳过", breakerOpen = false)
            !health.available ->
                EnginePreflight.Skip("Bluesky 通道熔断中${health.breakerNote ?: ""}", breakerOpen = true)
            else -> EnginePreflight.Ready()
        }
    }

    override suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult {
        val health = DownloadEngineHealth
        val rkey = request.input.postId
        val handle = request.input.authorHandle ?: "unknown"
        val postUrl = request.input.normalizedUrl ?: request.input.rawUrl
        val proxyUrl = request.options.proxyUrl
        val manual = request.options.countTowardBreaker

        sink.onPhase(com.ed.edqiu.orchestrator.TaskPhase.DOWNLOADING)
        val post = runCatching { BlueskyPostResolver.resolve(handle, rkey, proxyUrl) }.getOrElse { error ->
            when (error) {
                is BlueskyPostResolver.PostNotFoundException -> {
                    // 确定性知识：不计引擎失败、不回退（对齐 X 链 TweetGone 口径）
                    health.recordEngineSuccess(id)
                    return EngineResult.Failed(EngineError.PostGone(detail = error.message))
                }
                is BlueskyPostResolver.NoMediaException -> {
                    // 确定性知识（帖子在、只是无本帖媒体）：不计引擎失败、不重试（对齐 PostGone 口径）
                    health.recordEngineSuccess(id)
                    return EngineResult.Failed(EngineError.NoMedia(detail = error.message))
                }
                is BlueskyPostResolver.RateLimitedException -> {
                    // 匿名限流：可退避重试，计引擎失败烧熔断记账（manual 口径与其余失败一致）
                    if (manual) {
                        health.recordEngineFailure(id, error.message)
                    }
                    health.markTweetFailed(rkey, id)
                    return EngineResult.Failed(
                        EngineError.RateLimited(detail = error.message, retryAfterMs = error.retryAfterMs)
                    )
                }
                is CancellationException -> return EngineResult.Cancelled
                else -> {
                    if (manual) {
                        health.recordEngineFailure(id, error.message)
                    }
                    health.markTweetFailed(rkey, id)
                    return EngineResult.Failed(
                        classify("Bluesky 解析失败：${error.message ?: "未知错误"}", error)
                    )
                }
            }
        }

        val outputDir = AdapterIo.outputDir(context)
        val safeHandle = handle.replace(Regex("[/\\:*?\"<>|]"), "_").ifBlank { "unknown" }
        val files = mutableListOf<DownloadedArtifact>()
        var cancelledAny = false
        var lastError: String? = null

        for ((index, media) in post.medias.withIndex()) {
            val mediaIndex = index + 1
            if (media.kind == "video") {
                // 蓝视频 = PDS blob HLS：喂 m3u8 给 yt-dlp 拉流合并（进度/取消/落位全复用）
                when (val result = ytdlp.downloadViaYtdlp(
                    url = media.url,
                    postId = rkey,
                    uploader = safeHandle,
                    formatSelector = "bestvideo+bestaudio/best",
                    expectedStreams = 2,
                )) {
                    is EngineResult.Completed -> files += result.artifacts
                    is EngineResult.Cancelled -> cancelledAny = true
                    is EngineResult.Partial -> lastError = result.error.detail ?: "yt-dlp HLS 拉流失败"
                    is EngineResult.Failed -> lastError = result.error.detail
                }
            } else {
                // 图片：直连下载 + 主机候选序重试（bskyMediaHosts 云控）
                val task = DownloadTask(
                    id = TaskIdScheme.internal(rkey, mediaIndex),
                    url = postUrl,
                    title = post.caption ?: postUrl,
                    thumbnail = media.thumbnail ?: media.url,
                    uploader = post.authorHandle,
                    formatId = "bsky",
                    quality = media.quality,
                    ext = media.ext,
                    mediaType = MediaType.IMAGE,
                    mediaIndex = mediaIndex,
                    status = DownloadStatus.PENDING,
                    avatarUrl = post.avatarUrl ?: "",
                    authorName = post.authorName ?: "",
                ).also {
                    DownloadTaskBus.add(it)
                    DownloadCancellation.register(it.id)
                }
                runCatching {
                    DownloadTaskBus.updateTask(task.id) {
                        it.copy(status = DownloadStatus.DOWNLOADING)
                    }
                    val filename = AdapterIo.sanitizeName(
                        "${safeHandle}_${rkey}_${mediaIndex}_${media.kind}_${media.quality}.${media.ext}"
                    )
                    val target = File(outputDir, filename)
                    var downloadError: Throwable? = null
                    for (candidate in BlueskyPostResolver.mediaUrlCandidates(media.url)) {
                        try {
                            internal.downloadFile(candidate, target, AdapterIo.proxyUrlToSettings(proxyUrl), taskId = task.id)
                            downloadError = null
                            break
                        } catch (error: Exception) {
                            downloadError = error
                            if (error is DownloadCancelledException ||
                                error is CancellationException ||
                                DownloadCancellation.isCancelled(task.id) ||
                                DownloadCancellation.isCancelled("session_$rkey")
                            ) break
                        }
                    }
                    downloadError?.let { throw it }
                    if (!target.isFile || target.length() == 0L) {
                        error("图片下载未产生有效文件")
                    }
                    internal.writeSidecar(
                        mediaFile = target,
                        sourceUrl = postUrl,
                        tweetId = rkey,
                        uploader = post.authorHandle,
                        authorName = post.authorName,
                        caption = post.caption,
                        thumbnail = media.thumbnail,
                        quality = media.quality,
                        mediaIndex = mediaIndex,
                        mediaType = "IMAGE",
                        ext = media.ext,
                        publishedAt = post.publishedAt,
                        avatarUrl = post.avatarUrl,
                    )
                    val downloadedAt = target.lastModified().takeIf { it > 0L }
                        ?: System.currentTimeMillis()
                    files += DownloadedArtifact(
                        postId = rkey,
                        filePath = target.absolutePath,
                        mediaKind = MediaKind.IMAGE,
                        mediaIndex = mediaIndex,
                        downloadedAt = downloadedAt,
                        authorId = "@${post.authorHandle}",
                        authorName = post.authorName,
                        caption = post.caption,
                        thumbnailUrl = media.thumbnail ?: media.url,
                        publishedAt = post.publishedAt,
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
                        DownloadCancellation.isCancelled("session_$rkey")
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
        }

        return when {
            cancelledAny -> {
                health.markTweetFailed(rkey, id)
                EngineResult.Cancelled
            }
            files.isNotEmpty() && files.size >= post.medias.size -> {
                health.recordEngineSuccess(id)
                health.markTweetSuccess(rkey)
                EngineResult.Completed(files)
            }
            files.isNotEmpty() -> {
                // 部分成功 ≠ 整单成功（对齐第三方兜底 P2 口径）：保持失败 + 亲和记账交重试补齐
                if (manual) {
                    health.recordEngineFailure(id, lastError)
                }
                health.markTweetFailed(rkey, id)
                EngineResult.Failed(
                    EngineError.PartialIncomplete(
                        detail = "部分媒体下载成功（${files.size}/${post.medias.size}），将重试补齐"
                    )
                )
            }
            else -> {
                if (manual) {
                    health.recordEngineFailure(id, lastError)
                }
                health.markTweetFailed(rkey, id)
                EngineResult.Failed(
                    classify("Bluesky 下载失败：${lastError ?: "未知错误"}", null)
                )
            }
        }
    }

    override fun cancel(requestId: String) {
        // 推文级信号（图片直下循环轮询）+ bsky 视频路的 yt-dlp 进程级取消
        DownloadCancellation.cancel("session_$requestId")
        DownloadCancellation.cancel(TaskIdScheme.ytdlp(requestId))
    }

    private fun classify(message: String, cause: Throwable?): EngineError =
        BskyErrorMapping.classify(message, cause)
}

/**
 * Bluesky 链异常 → [EngineError] 封闭分类（纯函数，独立单测覆盖）。
 * 映射表（与 resolve/download 两处异常源对齐）：
 * - [BlueskyPostResolver.PostNotFoundException] 由 download 内特判 → PostGone（不进本函数）；
 * - [BlueskyPostResolver.NoMediaException] 由 download 内特判 → NoMedia（不进本函数）；
 * - [BlueskyPostResolver.RateLimitedException] 由 download 内特判 → RateLimited（不进本函数）；
 * - SocketTimeoutException → Timeout；IOException → Network；其余 → Unknown。
 */
internal object BskyErrorMapping {
    fun classify(message: String, cause: Throwable?): EngineError = when (cause) {
        is SocketTimeoutException -> EngineError.Timeout(detail = message)
        is IOException -> EngineError.Network(detail = message)
        else -> EngineError.Unknown(detail = message, cause = cause)
    }
}
