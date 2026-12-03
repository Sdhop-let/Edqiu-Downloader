package com.ed.edqiu.orchestrator.adapters

import android.content.Context
import com.ed.edqiu.data.model.DownloadCancelledException
import com.ed.edqiu.data.model.DownloadStatus
import com.ed.edqiu.data.model.DownloadTask
import com.ed.edqiu.data.preferences.CookiePreferences
import com.ed.edqiu.data.preferences.ProxyPreferences
import com.ed.edqiu.data.repository.DownloadCancellation
import com.ed.edqiu.data.repository.DownloadTaskBus
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.downloader.InternalMediaDownloader
import com.ed.edqiu.downloader.ytdlpOutputMediaIndex
import com.ed.edqiu.log.EdqiuLog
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
import com.ed.edqiu.service.YoutubeDLService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * 步骤④（设计文档 §5-4）：引擎二 ytdlp——包装 [YoutubeDLService.downloadVideo]，
 * 产物规约化/sidecar/混合推文补拉图片段自旧 DownloaderClient.ytdlpFallback:529-732
 * **原样迁移**（行为保真铁律：Bus 任务 ytdlp_{postId}、取消、Cookie、代理读取口径不变）。
 *
 * 健康写路径（与旧 launchEngines:235-252 对齐）：
 * - 成功 → recordEngineSuccess + markTweetSuccess（P3 审计修复口径，旧 :239-240）；
 * - 取消 → 不记账（2026-11-21 审计修复口径）；
 * - 失败 → **仅 markTweetFailed**（旧实现引擎二失败不记全局熔断，:249 原样保留）。
 *
 * 代理口径（旧 ytdlpFallback:538 原样）：直读 ProxyPreferences，不使用调用方显式代理。
 *
 * [downloadViaYtdlp] 供 bsky 引擎视频路内部复用（不重造拉流段）；
 * 其健康记账由调用方（BskyDownloadEngine，按 ENGINE_BSKY 口径）执行。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 4「回滚=删文件」）。
 */
class YtdlpEngine(
    private val context: Context,
    private val internal: InternalMediaDownloader,
) : DownloadEngine {

    override val id: String = DownloadEngineHealth.ENGINE_YTDLP

    override val capabilities: EngineCapability = EngineCapability(
        engineId = id,
        platforms = setOf(Platform.X, Platform.BLUESKY),
        mediaKinds = setOf(MediaKind.VIDEO),
        // 清晰度档位最高（可拉 video-only 自适应流 + bestvideo+bestaudio 合并，DownloaderClient.kt:566 注释口径）
        maxQualityShortEdge = 2160,
        supportsMuxing = true,
        supportsRangeResumption = true, // yt-dlp 默认续传部分下载产物
        rateLimitRisk = RateLimitRisk.NONE,
    )

    override suspend fun preflight(request: DownloadRequest, health: EngineHealthSnapshot): EnginePreflight {
        val postId = request.input.postId
        // 旧引擎二 else 分支（launchEngines:254）：亲和/熔断统一文案「近期失败过已跳过」，
        // breakerOpen 仅供诊断区分，聚合文案与旧代码逐字一致
        val affinity = postId in health.recentFailedPostIds
        val breaker = !health.available
        return when {
            affinity -> EnginePreflight.Skip("近期失败过已跳过", breakerOpen = false)
            breaker -> EnginePreflight.Skip("近期失败过已跳过", breakerOpen = true)
            else -> EnginePreflight.Ready()
        }
    }

    override suspend fun download(request: DownloadRequest, sink: DownloadSink): EngineResult {
        val postId = request.input.postId
        val url = request.input.normalizedUrl ?: "https://x.com/i/status/$postId"
        // yt-dlp emits video-only outputs; for mixed X posts, map each video ordinal back to the
        // canonical all-media index used by FXTwitter sidecars and retry reuse.
        val mediaIndices = if (request.input.platform == Platform.X) {
            internal.videoMediaIndicesForYtdlp(url, ProxyPreferences(context).getProxySettings())
        } else emptyList()
        val result = downloadViaYtdlp(
            url = url,
            postId = postId,
            uploader = "unknown",
            sink = sink,
            mediaIndices = mediaIndices,
        )
        val health = DownloadEngineHealth
        return when (result) {
            is EngineResult.Completed -> {
                health.recordEngineSuccess(id)
                health.markTweetSuccess(postId)
                result
            }
            is EngineResult.Cancelled -> result // 取消不记账（2026-11-21 审计修复口径）
            is EngineResult.Failed -> {
                // 旧 :249：引擎二失败仅记推文亲和，不打全局熔断
                health.markTweetFailed(postId, id)
                result
            }
            is EngineResult.Partial -> {
                health.markTweetFailed(postId, id)
                result
            }
        }
    }

    override fun cancel(requestId: String) {
        // yt-dlp 进程级取消（YoutubeDLService.cancelDownload:203 destroyProcessById）；
        // Bus 任务 id 与 processId 同值（ytdlp_{postId}）
        DownloadCancellation.cancel(TaskIdScheme.ytdlp(requestId))
    }

    // ==================== 拉流主体（旧 ytdlpFallback:529-732 原样迁移） ====================

    /**
     * yt-dlp 回退下载：进度进下载中心、成功写 sidecar 供收件箱匹配。
     * @param uploader 产物规约名作者段（bsky 视频路传 safeHandle，X 链传 "unknown"）。
     */
    suspend fun downloadViaYtdlp(
        url: String,
        postId: String,
        uploader: String,
        formatSelector: String = "bestvideo+bestaudio/best",
        expectedStreams: Int = 2,
        sink: DownloadSink? = null,
        /** X full post media indices corresponding to yt-dlp video-only output order. */
        mediaIndices: List<Int> = emptyList(),
    ): EngineResult {
        sink?.onPhase(com.ed.edqiu.orchestrator.TaskPhase.DOWNLOADING)
        return runCatching {
            // 旧口径（ytdlpFallback:538）：直读设置代理，不使用调用方显式代理
            val proxyUrl = ProxyPreferences(context).getProxySettings().toProxyUrl()
            val cookiePreferences = CookiePreferences(context)
            val cookieFile = if (cookiePreferences.hasCookies()) {
                YoutubeDLService.writeCookieFile(context, cookiePreferences.getAuthToken(), cookiePreferences.getCt0())
            } else null
            // 统一落盘到内部下载目录（与 InternalMediaDownloader 一致），确保收件箱监控能匹配到，
            // 避免自定义下载路径导致「下载了但收件箱显示未下载」
            val outputDir = AdapterIo.outputDir(context)

            val task = DownloadTask(
                id = TaskIdScheme.ytdlp(postId),
                url = url,
                title = "yt-dlp 回退下载",
                thumbnail = "",
                uploader = "unknown",
                formatId = "bestvideo+bestaudio/best",
                quality = "best",
                ext = "mp4",
                status = DownloadStatus.DOWNLOADING
            )
            DownloadTaskBus.add(task)
            DownloadCancellation.register(task.id)

            // Service 依据格式身份计算固定阶段总进度，禁止用百分比骤降猜测音频切换。
            val launchResult = try {
                YoutubeDLService.downloadVideo(
                    url = url,
                    // 2026-11-07 审计修复：`best` 只选预合并（video+audio 单文件）格式，X 的
                    // 1080p+ 是 video-only HLS 自适应流——v1.9.10「直拉 1080p+」实际只拉到
                    // 最高码率渐进 mp4。改为 video+audio 合并选择
                    formatId = formatSelector,
                    outputDir = outputDir.absolutePath,
                    onProgress = { progress, eta ->
                        DownloadTaskBus.updateTask(task.id) {
                            it.copy(progress = progress, etaSeconds = eta)
                        }
                        sink?.onProgress(progress, eta)
                    },
                    proxyUrl = proxyUrl,
                    cookieFilePath = cookieFile,
                    playlistIndex = null,
                    processId = task.id,
                    expectedStreams = expectedStreams,
                    // P1 审计修复（2026-11-21）：裸 status URL 对多视频推文是 playlist——
                    // 旧实现只认首条 Merger，其余视频滞留孤儿目录且推文被标成功。解析全部产物。
                    multiVideo = true,
                ).fold(
                    onSuccess = { rawPaths ->
                        // 产物规约化（2026-10-25 起）：yt-dlp 模板产物在 {uploader}/{标题}_[id].mp4
                        // 子目录且名含推文无关标题——重命名/移动回规约名
                        // {uploader}_{tweetId}_{序号}_video_best.mp4（根目录），并清空残留子目录。
                        // 规约名占用时递增后缀防覆盖（2026-11-07 审计修复）。
                        // 2026-11-21：多视频按本次下载内的视频序号逐个落位，sidecar mediaIndex
                        // = 视频序号（与引擎一直连路径的序号口径对齐）；任一产物无效整单失败，
                        // 绝不「部分成功即终局」。
                        val rawList = rawPaths.split('\n').map { it.trim() }.filter { it.isNotBlank() }
                        if (rawList.isEmpty()) {
                            val msg = "下载完成但 yt-dlp 未返回产物路径"
                            DownloadTaskBus.updateTask(task.id) {
                                it.copy(status = DownloadStatus.FAILED, errorMessage = msg)
                            }
                            return@fold failed(msg)
                        }
                        val safeUploader = uploader.replace(Regex("[/\\:*?\"<>|]"), "_").ifBlank { "unknown" }
                        val artifacts = mutableListOf<DownloadedArtifact>()
                        var invalidCount = 0
                        rawList.forEachIndexed { ordinal, rawPath ->
                            val rawFile = File(rawPath)
                            // 产物存在性/非空防御（2026-11-07 审计修复语义，多产物逐个执行）——
                            // 绝不给不存在/空文件写 sidecar/置 COMPLETED
                            if (!rawFile.isFile || rawFile.length() == 0L) {
                                invalidCount++
                                return@forEachIndexed
                            }
                            val measured = measureMediaSpecs(rawFile)
                            // 落位：sidecar 画质标签用实测分辨率（短边）/码率反推的档位（实证值，不再写死 "best"）
                            val measuredQuality = bitrateToQualityLabel(
                                measured?.first ?: 0,
                                measured?.second ?: 0,
                                measured?.third ?: 0
                            )
                            EdqiuLog.i(
                                "DownloaderClient",
                                "yt-dlp 产物落位 tweet=$postId #${ordinal + 1}/${rawList.size}：" +
                                    "实测 ${measured?.second ?: 0}x${measured?.third ?: 0} /" +
                                    "${(measured?.first ?: 0) / 1000}kbps → 档位 $measuredQuality"
                            )
                            // 文件名/sidecar 优先使用 X 全媒体序列索引（含图片）；若 FX 元数据
                            // 暂不可用则退回 yt-dlp 视频序号。碰撞时仅文件名序号后移，sidecar
                            // 仍保存逻辑媒体索引用于后续与 FXTwitter 产物复用。
                            val mediaIndex = ytdlpOutputMediaIndex(mediaIndices, ordinal, rawList.size)
                            var nameIdx = mediaIndex
                            var convention = File(outputDir, "${safeUploader}_${postId}_${nameIdx}_video_best.mp4")
                            while (convention.exists() && convention.absolutePath != rawFile.absolutePath) {
                                nameIdx++
                                convention = File(outputDir, "${safeUploader}_${postId}_${nameIdx}_video_best.mp4")
                            }
                            val finalFile = if (convention.absolutePath != rawFile.absolutePath) {
                                runCatching {
                                    if (convention.exists()) convention.delete()
                                    if (rawFile.renameTo(convention)) {
                                        rawFile.parentFile
                                            ?.takeIf { it.isDirectory && it.list()?.isEmpty() == true }
                                            ?.delete()
                                        convention
                                    } else {
                                        rawFile.copyTo(convention, overwrite = true).also { rawFile.delete() }
                                    }
                                }.getOrElse { rawFile }
                            } else rawFile
                            val path = finalFile.absolutePath
                            writeSidecar(File(path), url, postId, quality = measuredQuality, mediaIndex = mediaIndex)
                            artifacts += DownloadedArtifact(
                                postId = postId,
                                filePath = path,
                                mediaKind = MediaKind.VIDEO,
                                mediaIndex = mediaIndex,
                                downloadedAt = System.currentTimeMillis(),
                                sizeBytes = finalFile.length(),
                                sidecarWritten = true,
                            )
                        }
                        if (invalidCount > 0 || artifacts.isEmpty()) {
                            val msg = "yt-dlp 产物异常（${rawList.size} 个中 $invalidCount 个无效）"
                            DownloadTaskBus.updateTask(task.id) {
                                it.copy(status = DownloadStatus.FAILED, errorMessage = msg)
                            }
                            return@fold failed(msg)
                        }
                        // 2026-11-11 真机实测修复（收件箱 99% 卡住）：旧实现补拉图片**同步**跑在
                        // COMPLETED 更新之前——FXTwitter API + 封面补拉 10-30s 里，视频文件早已
                        // 落盘且被媒体库扫描收编（用户看到「下载完成」），但 Bus 还是
                        // ytdlp COMPLETED(100) + 补拉图片 DOWNLOADING(99) → 收件箱聚合
                        // (100+99)/2=99% 卡住，DB 落位同样被拖住。改为先置 COMPLETED、
                        // 补拉图片 fire-and-forget 到应用级 IO scope（失败静默，升级器兜底）。
                        val completedAt = System.currentTimeMillis()
                        DownloadTaskBus.updateTask(task.id) {
                            it.copy(
                                status = DownloadStatus.COMPLETED,
                                outputPath = artifacts.first().filePath,
                                progress = 100f,
                                completedAt = completedAt
                            )
                        }
                        runCatching {
                            val appScope = (context.applicationContext as? com.ed.edqiu.EdqiuApplication)
                                ?.container?.globalIoScope
                            appScope?.launch {
                                runCatching {
                                    val settings = ProxyPreferences(context).getProxySettings()
                                    internal.downloadTweet(
                                        rawUrl = url,
                                        proxy = settings,
                                        allowHlsRouting = false,
                                        skipVideos = true,
                                        // 独立前缀：不进收件箱聚合正则（bgimg 不匹配任何归并 ID），
                                        // 补拉期间卡片已由 DB DOWNLOADED 接管，不回拉 99%
                                        taskPrefix = "bgimg",
                                    )
                                }.onFailure {
                                    EdqiuLog.w("DownloaderClient", "混合推文补拉图片失败（不影响视频）：$postId", it)
                                }
                            }
                        }
                        EngineResult.Completed(artifacts)
                    },
                    onFailure = { error ->
                        val cancelled = error is DownloadCancelledException ||
                            error is CancellationException ||
                            DownloadCancellation.isCancelled(task.id) ||
                            DownloadCancellation.isCancelled("session_$postId")
                        DownloadTaskBus.updateTask(task.id) {
                            it.copy(
                                status = if (cancelled) DownloadStatus.CANCELLED else DownloadStatus.FAILED,
                                errorMessage = if (cancelled) "下载已取消" else (error.message ?: "yt-dlp 下载失败")
                            )
                        }
                        // 2026-11-21 审计修复：取消返回 Cancelled 语义（不再伪装成 Failed）
                        if (cancelled) EngineResult.Cancelled
                        else failed(error.message ?: "未知错误")
                    }
                )
            } finally {
                DownloadCancellation.unregister(task.id)
                cookieFile?.let { runCatching { File(it).delete() } }
            }
            launchResult
        }.getOrElse { error ->
            if (error is DownloadCancelledException || error is CancellationException ||
                DownloadCancellation.isCancelled("session_$postId")
            ) {
                EngineResult.Cancelled
            } else {
                failed("yt-dlp 回退异常：${error.message ?: "未知错误"}")
            }
        }
    }

    /** 失败分类（超时/网络 → 对应封闭分类，其余 Unknown；文案保真由 detail 承载）。 */
    private fun failed(message: String, cause: Throwable? = null): EngineResult.Failed {
        val error = when (cause) {
            is SocketTimeoutException -> EngineError.Timeout(detail = message)
            is IOException -> EngineError.Network(detail = message)
            else -> EngineError.Unknown(detail = message, cause = cause)
        }
        return EngineResult.Failed(error)
    }

    /**
     * 写 sidecar（.meta.json），供收件箱 DownloadMonitor 按 tweetId 配对；yt-dlp 路径无发布时间（JSON null 占位）。
     * 2026-11-11：quality 改由调用方传实测档位（实证闸门通过后反推），不再写死 "best"。
     * （旧 DownloaderClient.writeSidecar:937-971 原样迁移。）
     */
    private fun writeSidecar(
        mediaFile: File,
        sourceUrl: String,
        tweetId: String,
        quality: String = "best",
        /** 视频在推文内的序号（2026-11-21 多视频治理：playlist 逐个落位时按序号写）。 */
        mediaIndex: Int = 1
    ) {
        val json = JSONObject()
            .put("url", sourceUrl)
            .put("tweetId", tweetId)
            .put("uploader", "unknown")
            .put("authorName", "")
            .put("title", "")
            .put("thumbnail", "")
            .put("quality", quality)
            .put("formatId", "ytdlp")
            .put("mediaIndex", mediaIndex)
            .put("mediaType", "VIDEO")
            .put("ext", "mp4")
            .put("publishedAt", JSONObject.NULL)
        // P3 审计修复（2026-11-21）：sidecar tmp+rename 原子写（同 InternalMediaDownloader）
        val sidecarFile = File(mediaFile.absolutePath + META_SUFFIX)
        val sidecarTmp = File.createTempFile("sidecar-", ".tmp", mediaFile.parentFile)
        try {
            sidecarTmp.writeText(json.toString())
            if (!sidecarTmp.renameTo(sidecarFile)) {
                sidecarTmp.copyTo(sidecarFile, overwrite = true)
                sidecarTmp.delete()
            }
        } catch (error: Exception) {
            sidecarTmp.delete()
            throw error
        }
    }

    /**
     * 成品规格用于画质标签：平均码率只作展示，不与源格式的名义码率作拒收比较。
     * MediaMetadataRetriever 读不出时返回 null，保留已完成的非空文件。
     * 返回 (码率bps, 宽, 高)。（旧 DownloaderClient.measureMediaSpecs:883-905 原样迁移。）
     */
    private fun measureMediaSpecs(file: File): Triple<Int, Int, Int>? {
        if (!file.exists() || file.length() <= 0L) return null
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()
            if (durationMs == null || durationMs <= 0L) return null
            val bitrate = ((file.length() * 8.0) / (durationMs / 1000.0)).toInt()
            val width = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0
            Triple(bitrate, width, height)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * 实测规格 → 档位标签（分辨率优先，短边判档）。
     * （旧 DownloaderClient.bitrateToQualityLabel:916-931 原样迁移。）
     */
    private fun bitrateToQualityLabel(bitrate: Int, width: Int = 0, height: Int = 0): String {
        // 短边 = 有效分辨率（竖屏取宽、横屏取高；缺一边取另一边）
        val shortSide = if (width > 0 && height > 0) minOf(width, height) else maxOf(width, height)
        return when {
            shortSide >= 2000 -> "2160p"
            shortSide >= 1000 -> "1080p"
            shortSide >= 700 -> "720p"
            shortSide >= 460 -> "480p"
            shortSide > 0 -> "360p"
            bitrate >= 2_000_000 -> "1080p"
            bitrate >= 832_000 -> "720p"
            bitrate >= 320_000 -> "480p"
            bitrate > 0 -> "360p"
            else -> "best"
        }
    }

    private companion object {
        const val META_SUFFIX = ".meta.json"
    }
}
