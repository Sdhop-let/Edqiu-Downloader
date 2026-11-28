package com.ed.edqiu.data.repository

import android.content.Context
import android.os.Environment
import com.ed.edqiu.data.model.DownloadCancelledException
import com.ed.edqiu.data.model.DownloadStatus
import com.ed.edqiu.data.model.DownloadTask
import com.ed.edqiu.data.model.MediaType
import com.ed.edqiu.data.model.ProxySettings
import com.ed.edqiu.data.preferences.CookiePreferences
import com.ed.edqiu.data.preferences.ProxyPreferences
import com.ed.edqiu.data.preferences.ThirdPartyApiPreferences
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.downloader.BlueskyPostResolver
import com.ed.edqiu.downloader.HlsBetterSourceException
import com.ed.edqiu.downloader.InternalMediaDownloader
import com.ed.edqiu.downloader.TweetGoneException
import com.ed.edqiu.downloader.ThirdPartyApiResolver
import com.ed.edqiu.domain.PostRef
import com.ed.edqiu.domain.PostUrlParser
import com.ed.edqiu.service.YoutubeDLService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * 收件箱下载客户端：三层引擎链（2026-09-15 P0-1 解析链三层冗余）。
 *
 * - 引擎一 FXTwitter（[InternalMediaDownloader]）：最快，走可选代理；
 * - 引擎二 yt-dlp（[YoutubeDLService]）：重但稳，带代理 + Cookie，下载成功后写
 *   `.meta.json` sidecar（含 tweetId），供收件箱 [DownloadMonitor] 扫描匹配；
 * - 引擎三 第三方 API（[ThirdPartyApiResolver]）：前两层都失败后的付费兜底，
 *   **默认关闭**（设置页「网络与认证 → 第三方解析兜底」填入端点才启用）。
 *
 * 可靠性机制（[DownloadEngineHealth]）：
 * - 引擎熔断：**用户下载线**（[launch] manual=true）单引擎连续 3 次失败 → 冷却 10 分钟
 *   直接跳过，不再每次下载先撞一遍必死层；
 * - 订阅线（manual=false，后台自动下载）失败**只记推文亲和，不记全局熔断**——
 *   2026-10-17 双线隔离：订阅失败曾打满全局熔断器，误伤用户手动下载；
 * - 单推文亲和：24h 内失败过的引擎不再重复尝试（两线通用，自动重试直达可用引擎）；
 * - TweetGone 是确定性知识：永久失败不回退、不计熔断。
 *
 * 不再拉起外部下载器 Activity（旧逻辑 startActivity 自己包名 MainActivity 会把 App
 * 顶回前台造成「下载无反应/闪跳」）。
 */
class DownloaderClient(private val context: Context) {

    sealed interface LaunchResult {
        data class Downloaded(val files: List<InternalMediaDownloader.DownloadedFile>) : LaunchResult
        data object LaunchedExternal : LaunchResult

        /**
         * @param fromSkip true = 本轮没有任何引擎真正执行（全部被熔断/推文亲和跳过）。
         *   2026-11-11 断网死锁修复：调用方（SavedLinkRepository）对 fromSkip 失败不烧
         *   attemptCount、不推进退避——「跳过」不是真实失败，烧计数会把自动重试在断网期
         *   烧光，网络恢复后反而停摆。
         */
        data class Failed(val reason: String, val fromSkip: Boolean = false) : LaunchResult

        /** 推文已不存在（被删/私密/未公开）——永久失败，不再回退、不再重试。 */
        data object TweetGone : LaunchResult

        /**
         * 用户主动取消（2026-11-21 审计修复）：不是失败——不烧 attemptCount、不设
         * next_retry_at、不记熔断/亲和。旧实现取消与真失败同型（Failed("下载已取消")），
         * 账本记 FAILED 并挂 30s 自动重试，把用户刚取消的下载静默复活并烧光重试额度。
         */
        data object Cancelled : LaunchResult
    }

    private val internalDownloader = InternalMediaDownloader(context)

    /**
     * @param manual 是否用户下载线（用户点下载/详情页/重试= true；订阅轮询自动下载 = false）。
     *   仅 manual 的引擎失败计入全局熔断器（[DownloadEngineHealth]），订阅线失败不影响手动下载。
     */
    suspend fun launch(rawUrl: String, proxy: ProxySettings? = null, manual: Boolean = false): LaunchResult {
        // E-0.1.3 平台分派（PostUrlParser）：X 推文走既有三层引擎链；Bluesky 帖子走
        // AppView 专用链（图片直下 / 视频 yt-dlp HLS）；IG 已识别但通道待后续版本。
        return when (val ref = PostUrlParser.parse(rawUrl)) {
            is PostRef.Tweet -> launchTweet(rawUrl, ref.id, proxy, manual)
            is PostRef.BskyPost -> blueskyDownload(ref, proxy, manual)
            is PostRef.Instagram -> LaunchResult.Failed("Instagram 下载通道将在后续版本提供")
            null -> LaunchResult.Failed("链接中没有有效的推文 ID")
        }
    }

    private suspend fun launchTweet(
        rawUrl: String,
        tweetId: String,
        proxy: ProxySettings? = null,
        manual: Boolean = false,
    ): LaunchResult {
        val normalizedUrl = "https://x.com/i/status/$tweetId"

        // 2026-11-11 断网死锁修复（手动线）：用户点下载/详情页/重试 = 明确授权重探，
        // 先清该推文的引擎亲和记忆，保证手动重试永远真正触碰引擎链。旧实现 24h 亲和
        // 会把断网期失败过的全部引擎拉黑，手动重试空转成「近期失败过已跳过」。
        if (manual) DownloadEngineHealth.clearTweetFailures(tweetId)

        // 2026-10-22「下载无反馈」修复：引擎链启动期（FXTwitter API 分析 ~2s +
        // 熔断判定 + yt-dlp 二进制初始化 3-8s）内 Bus 无任何任务，收件箱卡片停在
        // PENDING 完全无变化——用户体感「点了没反应/背后另起通道」。立即注册
        // 「准备中」占位任务（0%），引擎自任务接管进度后本任务在 finally 移除；
        // InboxDownloadProgress 对同推文多任务取 max，占位 0% 不拖低真实进度。
        val pendingTaskId = "pending_$tweetId"
        DownloadTaskBus.add(
            DownloadTask(
                id = pendingTaskId,
                url = normalizedUrl,
                title = "准备下载",
                thumbnail = "",
                uploader = "unknown",
                formatId = "pending",
                quality = "",
                ext = "",
                status = DownloadStatus.DOWNLOADING
            )
        )
        try {
            return launchEngines(rawUrl, tweetId, normalizedUrl, proxy, manual)
        } finally {
            DownloadTaskBus.remove(pendingTaskId)
        }
    }

    private suspend fun launchEngines(
        rawUrl: String,
        tweetId: String,
        normalizedUrl: String,
        proxy: ProxySettings?,
        manual: Boolean
    ): LaunchResult {

        // 智能代理（2026-09-14 网络路径优化）：调用方未显式传 proxy 时，
        // 读取用户在设置里配置的代理（2026-09-15 P0-3 起支持 http / socks5 双类型）。
        val effectiveProxy = proxy ?: ProxyPreferences(context).getProxySettings().takeIf { it.enabled }
        val health = DownloadEngineHealth

        // 2026-11-11 断网死锁修复（自动线）：两个必跑引擎全部被挡（24h 亲和/全局熔断）
        // 时，亲和已无任何「直达可用引擎」的路由价值——自动解除拉黑，本轮真正重探。
        // 网络未恢复 → 真失败重新拉黑（下轮 retryDueDownloads 再解除再探，15 分钟一轮，
        // 天然变成断网探测心跳）；网络已恢复 → 首轮重试即成功。
        if (health.allEnginesBlockedForTweet(tweetId)) {
            health.clearTweetFailures(tweetId)
        }
        // 2026-11-11 fromSkip 跟踪：本轮是否有任何引擎真正执行过（含 HLS 路由/回退）。
        // 三层全被跳过时最终 Failed 带 fromSkip=true，由调用方决定不烧重试计数。
        var anyEngineExecuted = false

        // ---------- 引擎一：FXTwitter ----------
        var internalError: String? = null
        if (health.isEngineAvailable(DownloadEngineHealth.ENGINE_FXTWITTER) &&
            !health.failedBefore(tweetId, DownloadEngineHealth.ENGINE_FXTWITTER)
        ) {
            anyEngineExecuted = true
            internalError = internalDownloader.downloadTweet(normalizedUrl, effectiveProxy).fold(
                onSuccess = { files ->
                    if (files.isNotEmpty()) {
                        health.recordEngineSuccess(DownloadEngineHealth.ENGINE_FXTWITTER)
                        health.markTweetSuccess(tweetId)
                        return LaunchResult.Downloaded(files)
                    }
                    "推文中没有可下载的媒体"
                },
                onFailure = { error ->
                    // 推文已不存在：确定性知识，不计引擎失败、跳过全部回退（回退必败，纯浪费流量）
                    if (error is TweetGoneException) {
                        health.recordEngineSuccess(DownloadEngineHealth.ENGINE_FXTWITTER)
                        return LaunchResult.TweetGone
                    }
                    if (error is DownloadCancelledException || error is kotlinx.coroutines.CancellationException) {
                        return LaunchResult.Cancelled
                    }
                    if (error is com.ed.edqiu.downloader.PartialMediaDownloadException) {
                        // API 和已落盘媒体均有效，避免打熔断/亲和使下一轮绕去其他源整条重下。
                        health.recordEngineSuccess(DownloadEngineHealth.ENGINE_FXTWITTER)
                        return LaunchResult.Failed(error.message ?: "部分媒体等待续传")
                    }
                    // 2026-11-20 引擎重构后 HlsBetterSourceException 已无抛出点：下载前
                    // 格式探测与高画质源选择收敛进 InternalMediaDownloader（探测失败自动
                    // 回退直连源，不再跨引擎路由）。分支保留作历史路由通道，当前为死路径。
                    // 这是路由决策而非引擎故障：API 活着，不计熔断。
                    if (error is HlsBetterSourceException) {
                        health.recordEngineSuccess(DownloadEngineHealth.ENGINE_FXTWITTER)
                        val ytResult = ytdlpFallback(
                            normalizedUrl,
                            tweetId,
                            error.message ?: "存在 HLS 高画质源",
                            uploader = error.uploader,
                            formatSelector = error.formatSelector,
                            expectedStreams = error.streamCount
                        )
                        // 2026-10-25 宽路由保底：yt-dlp 拉流失败（无 HLS / 登录失效 / 网络）时
                        // 回退内部引擎直下 mp4——「拉不到最高画质」不能变成「什么都拿不到」。
                        // 用户主动取消（LaunchResult.Cancelled）不回退（尊重取消）
                        if (ytResult is LaunchResult.Failed) {
                            val files = internalDownloader
                                .downloadTweet(normalizedUrl, effectiveProxy, allowHlsRouting = false)
                                .getOrNull()
                                .orEmpty()
                            if (files.isNotEmpty()) {
                                health.recordEngineSuccess(DownloadEngineHealth.ENGINE_FXTWITTER)
                                return LaunchResult.Downloaded(files)
                            }
                        }
                        return ytResult
                    }
                    // 双线隔离（2026-10-17）：仅用户线失败计入全局熔断，
                    // 订阅线失败只记推文亲和（下方 markTweetFailed），不打熔断器
                    if (manual) {
                        health.recordEngineFailure(DownloadEngineHealth.ENGINE_FXTWITTER, error.message)
                    }
                    health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_FXTWITTER)
                    error.message ?: "内部下载失败"
                },
            )
        } else {
            // 2026-10-17：区分两种跳过——全局熔断（该说冷却）vs 本推文亲和（该说近期失败过），
            // 旧文案一律显示「引擎熔断中」，把普通重试跳过误报成熔断故障
            internalError = if (health.failedBefore(tweetId, DownloadEngineHealth.ENGINE_FXTWITTER)) {
                "FXTwitter 近期失败过已跳过"
            } else {
                "FXTwitter 引擎熔断中${health.engineBreakerNote(DownloadEngineHealth.ENGINE_FXTWITTER) ?: ""}"
            }
        }
        // ---------- 引擎二：yt-dlp（代理 + Cookie） ----------
        var ytdlpError: String? = null
        if (health.isEngineAvailable(DownloadEngineHealth.ENGINE_YTDLP) &&
            !health.failedBefore(tweetId, DownloadEngineHealth.ENGINE_YTDLP)
        ) {
            anyEngineExecuted = true
            when (val result = ytdlpFallback(normalizedUrl, tweetId, internalError)) {
                is LaunchResult.Downloaded -> {
                    // P3 审计修复（2026-11-21）：引擎二成功清熔断/亲和计数（此前只有
                    // 引擎一/三 recordEngineSuccess，yt-dlp 成功不影响任何账目）
                    health.recordEngineSuccess(DownloadEngineHealth.ENGINE_YTDLP)
                    health.markTweetSuccess(tweetId)
                    return result
                }
                is LaunchResult.TweetGone -> return result
                // 2026-11-21 审计修复：取消直接上抛——不记亲和（旧实现落 else 分支
                // markTweetFailed 把 yt-dlp 引擎拉黑 24h）、不进第三方兜底、不烧 attempt
                is LaunchResult.Cancelled -> return LaunchResult.Cancelled
                is LaunchResult.Failed -> {
                    ytdlpError = result.reason
                    health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_YTDLP)
                }
                else -> health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_YTDLP)
            }
        } else {
            ytdlpError = "近期失败过已跳过"
        }

        // ---------- 引擎三：第三方 API 兜底（默认关闭，设置页配置后启用） ----------
        val (thirdParty, thirdPartyExecuted) = thirdPartyFallback(normalizedUrl, tweetId, effectiveProxy, manual)
        if (thirdPartyExecuted) anyEngineExecuted = true
        return when (thirdParty) {
            is LaunchResult.Downloaded -> thirdParty
            else -> {
                val tpReason = (thirdParty as? LaunchResult.Failed)?.reason
                val message = buildString {
                    append("内部下载失败")
                    if (!internalError.isNullOrBlank()) append("（$internalError）")
                    if (!ytdlpError.isNullOrBlank()) append("；yt-dlp 回退失败（$ytdlpError）")
                    if (!tpReason.isNullOrBlank()) append("；$tpReason")
                }
                // P0-2 自救热修（2026-09-15 批次2）：三层真失败 → 解析规则大概率整体过时。
                // 每进程一次：运行时更新 yt-dlp 至最新（新 extractor 常能救回解析），成功清空全部熔断。
                // P3 审计修复（2026-11-21）：fromSkip（三层全被熔断/亲和跳过、无引擎真跑）时
                // 不消耗——自救热修的设计前提是「真失败→规则过时」，断网期首个全跳过请求
                // 白白烧掉每进程唯一一次机会，网络恢复后 extractor 真过时反而无热修可用。
                // 2026-10：16KB 内存页设备上更新 yt-dlp 二进制解决不了 ffmpeg 依赖库 4KB 对齐问题，
                // 自救热修必败，跳过以免白耗流量与时间（安全写法：cast 失败/null 视为非 16KB 设备）
                if (anyEngineExecuted &&
                    DownloadEngineHealth.shouldAttemptSelfHeal() &&
                    (context.applicationContext as? com.ed.edqiu.TwitterDownloaderApp)?.is16kPageDevice != true
                ) {
                    runCatching { YoutubeDLService.updateYoutubeDL(context) }
                        .onSuccess {
                            DownloadEngineHealth.clearAll()
                            android.util.Log.i("DownloaderClient", "yt-dlp self-heal updated OK, breakers cleared")
                        }
                        .onFailure { android.util.Log.w("DownloaderClient", "yt-dlp self-heal failed", it) }
                }
                // 2026-11-11：fromSkip = 三层引擎全部被跳过、没有任何引擎真正执行——
                // 调用方对这类失败不烧 attemptCount（跳过 ≠ 真失败）
                LaunchResult.Failed(message, fromSkip = !anyEngineExecuted)
            }
        }
    }

    // ==================== Bluesky 通道（E-0.1.3，AppView 解析 + 双路下载） ====================

    /**
     * Bluesky 帖子下载（2026-11-28）：
     * - 解析：[BlueskyPostResolver]（AppView 云控端点；PostNotFound = TweetGone 语义）；
     * - 图片：直连下载（[InternalMediaDownloader.downloadFile]），bskyMediaHosts 云控
     *   主机候选序重试；sidecar tweetId=rkey，收件箱配对不受纯数字 ID 口径影响；
     * - 视频：AppView 的 playlist 是 PDS blob HLS（m3u8）——交 [ytdlpFallback] 拉流
     *   合并（蓝视频转码单画质，无「更高画质源」，不进画质升级器）；
     * - 健康记账：独立 [DownloadEngineHealth.ENGINE_BSKY]，熔断/亲和/取消语义与 X 链同构。
     */
    private suspend fun blueskyDownload(
        ref: PostRef.BskyPost,
        proxy: ProxySettings?,
        manual: Boolean,
    ): LaunchResult {
        val health = DownloadEngineHealth
        val rkey = ref.rkey
        if (manual) health.clearTweetFailures(rkey)
        if (health.allEnginesBlockedForTweet(rkey)) health.clearTweetFailures(rkey)

        // 引擎被熔断/亲和跳过时无引擎真跑——fromSkip=true（调用方不烧重试额度）
        if (!health.isEngineAvailable(DownloadEngineHealth.ENGINE_BSKY) ||
            health.failedBefore(rkey, DownloadEngineHealth.ENGINE_BSKY)
        ) {
            val reason = if (health.failedBefore(rkey, DownloadEngineHealth.ENGINE_BSKY)) {
                "Bluesky 通道近期失败过已跳过"
            } else {
                "Bluesky 通道熔断中${health.engineBreakerNote(DownloadEngineHealth.ENGINE_BSKY) ?: ""}"
            }
            return LaunchResult.Failed(reason, fromSkip = true)
        }

        // 引擎链启动期占位（对齐 X 链「下载无反馈」修复：Bus 有任务，卡片不静止）。
        // id 用 pending_{rkey}（与 X 的 pending_{tweetId} 同构）——收件箱聚合正则
        // InboxDownloadProgress.TASK_ID 的 pending 组按它识别会话起点。
        val pendingTaskId = "pending_$rkey"
        DownloadTaskBus.add(
            DownloadTask(
                id = pendingTaskId,
                url = ref.url,
                title = "准备下载",
                thumbnail = "",
                uploader = ref.handle,
                formatId = "pending",
                quality = "",
                ext = "",
                status = DownloadStatus.DOWNLOADING
            )
        )
        try {
            val proxyUrl = proxy?.toProxyUrl()
                ?: ProxyPreferences(context).getProxySettings().takeIf { it.enabled }?.toProxyUrl()

            val post = runCatching { BlueskyPostResolver.resolve(ref.handle, rkey, proxyUrl) }.getOrElse { error ->
                when (error) {
                    is BlueskyPostResolver.PostNotFoundException -> {
                        // 确定性知识：不计引擎失败、不回退（对齐 X 链 TweetGone 口径）
                        health.recordEngineSuccess(DownloadEngineHealth.ENGINE_BSKY)
                        return LaunchResult.TweetGone
                    }
                    is kotlinx.coroutines.CancellationException -> return LaunchResult.Cancelled
                    else -> {
                        if (manual) {
                            health.recordEngineFailure(
                                DownloadEngineHealth.ENGINE_BSKY,
                                error.message
                            )
                        }
                        health.markTweetFailed(rkey, DownloadEngineHealth.ENGINE_BSKY)
                        return LaunchResult.Failed(
                            "Bluesky 解析失败：${error.message ?: "未知错误"}"
                        )
                    }
                }
            }

            val outputDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "Download")
            outputDir.mkdirs()
            val safeHandle = ref.handle.replace(Regex("[/\\:*?\"<>|]"), "_").ifBlank { "unknown" }
            val files = mutableListOf<InternalMediaDownloader.DownloadedFile>()
            var cancelledAny = false
            var lastError: String? = null

            for ((index, media) in post.medias.withIndex()) {
                val mediaIndex = index + 1
                if (media.kind == "video") {
                    // 蓝视频 = PDS blob HLS：喂 m3u8 给 yt-dlp 拉流合并（进度/取消/落位全复用）
                    when (val result = ytdlpFallback(
                        url = media.url,
                        tweetId = rkey,
                        internalError = null,
                        uploader = safeHandle,
                        formatSelector = "bestvideo+bestaudio/best",
                        expectedStreams = 2,
                    )) {
                        is LaunchResult.Downloaded -> files += result.files
                        is LaunchResult.Cancelled -> cancelledAny = true
                        is LaunchResult.Failed -> lastError = result.reason
                        else -> lastError = "yt-dlp HLS 拉流失败"
                    }
                } else {
                    // 图片：直连下载 + 主机候选序重试（bskyMediaHosts 云控）
                    val task = DownloadTask(
                        id = "xinvox_${rkey}_$mediaIndex",
                        url = ref.url,
                        title = post.caption ?: ref.url,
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
                        val filename = sanitizeName(
                            "${safeHandle}_${rkey}_${mediaIndex}_${media.kind}_${media.quality}.${media.ext}"
                        )
                        val target = File(outputDir, filename)
                        var downloadError: Throwable? = null
                        for (candidate in BlueskyPostResolver.mediaUrlCandidates(media.url)) {
                            try {
                                internalDownloader.downloadFile(candidate, target, proxy, taskId = task.id)
                                downloadError = null
                                break
                            } catch (error: Exception) {
                                downloadError = error
                                if (error is DownloadCancelledException ||
                                    error is kotlinx.coroutines.CancellationException ||
                                    DownloadCancellation.isCancelled(task.id) ||
                                    DownloadCancellation.isCancelled("session_$rkey")
                                ) break
                            }
                        }
                        downloadError?.let { throw it }
                        if (!target.isFile || target.length() == 0L) {
                            error("图片下载未产生有效文件")
                        }
                        internalDownloader.writeSidecar(
                            mediaFile = target,
                            sourceUrl = ref.url,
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
                        files += InternalMediaDownloader.DownloadedFile(
                            tweetId = rkey,
                            filePath = target.absolutePath,
                            downloadedAt = downloadedAt,
                            authorId = "@${post.authorHandle}",
                            authorName = post.authorName,
                            caption = post.caption,
                            thumbnailUrl = media.thumbnail ?: media.url,
                            publishedAt = post.publishedAt,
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
                            error is kotlinx.coroutines.CancellationException ||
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
                    health.markTweetFailed(rkey, DownloadEngineHealth.ENGINE_BSKY)
                    LaunchResult.Cancelled
                }
                files.isNotEmpty() && files.size >= post.medias.size -> {
                    health.recordEngineSuccess(DownloadEngineHealth.ENGINE_BSKY)
                    health.markTweetSuccess(rkey)
                    LaunchResult.Downloaded(files)
                }
                files.isNotEmpty() -> {
                    // 部分成功 ≠ 整单成功（对齐第三方兜底 P2 口径）：保持失败 + 亲和记账交重试补齐
                    if (manual) {
                        health.recordEngineFailure(DownloadEngineHealth.ENGINE_BSKY, lastError)
                    }
                    health.markTweetFailed(rkey, DownloadEngineHealth.ENGINE_BSKY)
                    LaunchResult.Failed("部分媒体下载成功（${files.size}/${post.medias.size}），将重试补齐")
                }
                else -> {
                    if (manual) {
                        health.recordEngineFailure(DownloadEngineHealth.ENGINE_BSKY, lastError)
                    }
                    health.markTweetFailed(rkey, DownloadEngineHealth.ENGINE_BSKY)
                    LaunchResult.Failed("Bluesky 下载失败：${lastError ?: "未知错误"}")
                }
            }
        } finally {
            DownloadTaskBus.remove(pendingTaskId)
        }
    }

    /** yt-dlp 回退下载：进度进下载中心、成功写 sidecar 供收件箱匹配。 */
    private suspend fun ytdlpFallback(
        url: String,
        tweetId: String,
        internalError: String?,
        uploader: String = "unknown",
        formatSelector: String = "bestvideo+bestaudio/best",
        expectedStreams: Int = 2,
    ): LaunchResult {
        return runCatching {
            val proxyUrl = ProxyPreferences(context).getProxySettings().toProxyUrl()
            val cookiePreferences = CookiePreferences(context)
            val cookieFile = if (cookiePreferences.hasCookies()) {
                YoutubeDLService.writeCookieFile(context, cookiePreferences.getAuthToken(), cookiePreferences.getCt0())
            } else null
            // 统一落盘到内部下载目录（与 InternalMediaDownloader 一致），确保收件箱监控能匹配到，
            // 避免自定义下载路径导致「下载了但收件箱显示未下载」
            val outputDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "Download")
            outputDir.mkdirs()

            val task = DownloadTask(
                id = "ytdlp_$tweetId",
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
            val launchResult = try { YoutubeDLService.downloadVideo(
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
                        return@fold LaunchResult.Failed(msg)
                    }
                    val safeUploader = uploader.replace(Regex("[/\\:*?\"<>|]"), "_").ifBlank { "unknown" }
                    val files = mutableListOf<InternalMediaDownloader.DownloadedFile>()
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
                        android.util.Log.i(
                            "DownloaderClient",
                            "yt-dlp 产物落位 tweet=$tweetId #${ordinal + 1}/${rawList.size}：" +
                                "实测 ${measured?.second ?: 0}x${measured?.third ?: 0} /" +
                                "${(measured?.first ?: 0) / 1000}kbps → 档位 $measuredQuality"
                        )
                        // 序号位从 ordinal+1 起找空闲规约名：正常场景 _1/_2/... 与视频序号对齐；
                        // 序号位被残留孤儿占用时递增后缀防覆盖（副作用：文件名序号可能后移，
                        // 但 sidecar mediaIndex 仍记录真实视频序号）
                        var nameIdx = ordinal + 1
                        var convention = File(outputDir, "${safeUploader}_${tweetId}_${nameIdx}_video_best.mp4")
                        while (convention.exists() && convention.absolutePath != rawFile.absolutePath) {
                            nameIdx++
                            convention = File(outputDir, "${safeUploader}_${tweetId}_${nameIdx}_video_best.mp4")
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
                        writeSidecar(File(path), url, tweetId, quality = measuredQuality, mediaIndex = ordinal + 1)
                        files += InternalMediaDownloader.DownloadedFile(
                            tweetId = tweetId,
                            filePath = path,
                            downloadedAt = System.currentTimeMillis(),
                            authorId = null,
                            authorName = null,
                            caption = null,
                            thumbnailUrl = null
                        )
                    }
                    if (invalidCount > 0 || files.isEmpty()) {
                        val msg = "yt-dlp 产物异常（${rawList.size} 个中 $invalidCount 个无效）"
                        DownloadTaskBus.updateTask(task.id) {
                            it.copy(status = DownloadStatus.FAILED, errorMessage = msg)
                        }
                        return@fold LaunchResult.Failed(msg)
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
                            outputPath = files.first().filePath,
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
                                internalDownloader.downloadTweet(
                                    rawUrl = url,
                                    proxy = settings,
                                    allowHlsRouting = false,
                                    skipVideos = true,
                                    // 独立前缀：不进收件箱聚合正则（bgimg 不匹配任何归并 ID），
                                    // 补拉期间卡片已由 DB DOWNLOADED 接管，不回拉 99%
                                    taskPrefix = "bgimg",
                                )
                            }.onFailure {
                                android.util.Log.w("DownloaderClient", "混合推文补拉图片失败（不影响视频）：$tweetId", it)
                            }
                        }
                    }
                    LaunchResult.Downloaded(files)
                },
                onFailure = { error ->
                    val cancelled = error is DownloadCancelledException ||
                        error is kotlinx.coroutines.CancellationException ||
                        DownloadCancellation.isCancelled(task.id) ||
                        DownloadCancellation.isCancelled("session_$tweetId")
                    DownloadTaskBus.updateTask(task.id) {
                        it.copy(
                            status = if (cancelled) DownloadStatus.CANCELLED else DownloadStatus.FAILED,
                            errorMessage = if (cancelled) "下载已取消" else (error.message ?: "yt-dlp 下载失败")
                        )
                    }
                    // 2026-11-21 审计修复：取消返回 Cancelled 语义（不再伪装成 Failed）
                    if (cancelled) LaunchResult.Cancelled
                    else LaunchResult.Failed(error.message ?: "未知错误")
                }
            ) } finally {
                DownloadCancellation.unregister(task.id)
                cookieFile?.let { runCatching { File(it).delete() } }
            }
            launchResult
        }.getOrElse { error ->
            if (error is DownloadCancelledException || error is kotlinx.coroutines.CancellationException ||
                DownloadCancellation.isCancelled("session_$tweetId")
            ) {
                LaunchResult.Cancelled
            } else {
                LaunchResult.Failed("yt-dlp 回退异常：${error.message ?: "未知错误"}")
            }
        }
    }

    /**
     * 第三方 API 兜底（P0-1 第三层）：解析直链 → 复用内部引擎的多线程分段下载器落盘 + 写 sidecar。
     * 未配置端点时静默关闭（返回 Failed 附说明）；配置后仍受熔断/单推文亲和约束。
     * 注意：任务 ID 前缀 tpapi_ 不在收件箱实时进度归并正则内（xinvox_/ytdlp_），
     * 下载中心仍可见任务，收件箱卡片以最终落库状态为准。
     *
     * @return (结果, 是否真正执行过解析/下载)。未配置或被熔断/亲和挡住 = false，
     *   供 launchEngines 的 fromSkip 判定（跳过 ≠ 真失败）。
     */
    private suspend fun thirdPartyFallback(
        url: String,
        tweetId: String,
        proxy: ProxySettings?,
        manual: Boolean,
    ): Pair<LaunchResult, Boolean> {
        val apiPrefs = ThirdPartyApiPreferences(context)
        if (!apiPrefs.isConfigured) {
            return LaunchResult.Failed("第三方 API 兜底未配置（设置 → 网络与认证）") to false
        }
        val health = DownloadEngineHealth
        if (!health.isEngineAvailable(DownloadEngineHealth.ENGINE_THIRD_PARTY) ||
            health.failedBefore(tweetId, DownloadEngineHealth.ENGINE_THIRD_PARTY)
        ) {
            return LaunchResult.Failed("第三方 API 兜底暂不可用（熔断/近期失败）") to false
        }

        val medias = ThirdPartyApiResolver()
            .resolve(tweetId, apiPrefs.getEndpoint(), apiPrefs.getApiKey(), proxy)
            .fold(
                onSuccess = { it },
                onFailure = { error ->
                    if (manual) {
                        health.recordEngineFailure(DownloadEngineHealth.ENGINE_THIRD_PARTY, error.message)
                    }
                    health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_THIRD_PARTY)
                    return LaunchResult.Failed("第三方 API 解析失败：${error.message ?: "未知错误"}") to true
                },
            )

        return withContext(Dispatchers.IO) {
            val outputDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "Download")
            outputDir.mkdirs()
            val files = mutableListOf<InternalMediaDownloader.DownloadedFile>()
            var lastError: String? = null
            // 2026-11-21 审计修复：取消语义——任一媒体被取消则整单 Cancelled（与引擎一
            // cancelledAny 同口径），绝不带取消进入「部分成功即终局」判定
            var cancelledAny = false

            medias.forEachIndexed { index, media ->
                val mediaIndex = index + 1
                val target = File(outputDir, sanitizeName("tpapi_${tweetId}_$mediaIndex.${media.ext}"))
                val task = DownloadTask(
                    id = "tpapi_${tweetId}_$mediaIndex",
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
                    internalDownloader.downloadFile(media.url, target, proxy, taskId = task.id)
                    internalDownloader.writeSidecar(
                        mediaFile = target,
                        sourceUrl = url,
                        tweetId = tweetId,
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
                    files += InternalMediaDownloader.DownloadedFile(
                        tweetId = tweetId,
                        filePath = target.absolutePath,
                        downloadedAt = downloadedAt,
                        authorId = null,
                        authorName = null,
                        caption = null,
                        thumbnailUrl = media.thumbnail ?: media.url,
                        publishedAt = null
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
                        error is kotlinx.coroutines.CancellationException ||
                        DownloadCancellation.isCancelled(task.id) ||
                        DownloadCancellation.isCancelled("session_$tweetId")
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

            if (cancelledAny) {
                return@withContext LaunchResult.Cancelled to true
            }
            if (files.isNotEmpty() && files.size >= medias.size) {
                health.recordEngineSuccess(DownloadEngineHealth.ENGINE_THIRD_PARTY)
                health.markTweetSuccess(tweetId)
                LaunchResult.Downloaded(files) to true
            } else if (files.isNotEmpty()) {
                // P2 审计修复（2026-11-21）：部分成功 ≠ 整单成功——旧实现只下到 1 个媒体
                // 也置 DOWNLOADED + attempt 清零，后续请求被 AlreadyDownloaded 短路，
                // 缺的媒体永不补（引擎一有 PartialMediaDownloadException 续传语义，引擎三
                // 漏掉同一语义）。保持 FAILED + 亲和记账交重试补齐；已落盘文件 sidecar 在位。
                health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_THIRD_PARTY)
                LaunchResult.Failed("第三方兜底部分成功（${files.size}/${medias.size}），将重试补齐") to true
            } else {
                if (manual) {
                    health.recordEngineFailure(DownloadEngineHealth.ENGINE_THIRD_PARTY, lastError)
                }
                health.markTweetFailed(tweetId, DownloadEngineHealth.ENGINE_THIRD_PARTY)
                LaunchResult.Failed("第三方 API 链接下载失败：${lastError ?: "未知错误"}") to true
            }
        }
    }

    private fun sanitizeName(name: String): String = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")

    /**
     * 成品规格用于画质标签：平均码率只作展示，不与源格式的名义码率作拒收比较。
     * MediaMetadataRetriever 读不出时返回 null，保留已完成的非空文件。
     * 返回 (码率bps, 宽, 高)。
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
     * 实测规格 → 档位标签（2026-11-11 升级为分辨率优先）：2160p 档（Premium+ 创作者
     * 4K60 内容）此前被 ≥2M→1080p 的纯码率映射吞掉——实测 8Mbps 的 4K 产物被标成
     * "1080p"，标签失真。现 height 实测值（MediaMetadataRetriever）优先判档，
     * height 读不出才退回码率映射。
     *
     * 2026-11-11 真机实测修正：判档用 min(宽, 高)——720×1280 竖屏视频的 height=1280
     * 被旧逻辑误标 "1080p"（实测 1112kbps 也印证它是 720p 档）。分辨率档位以短边为准。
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

    /**
     * 写 sidecar（.meta.json），供收件箱 DownloadMonitor 按 tweetId 配对；yt-dlp 路径无发布时间（JSON null 占位）。
     * 2026-11-11：quality 改由调用方传实测档位（实证闸门通过后反推），不再写死 "best"。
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

    private companion object {
        const val META_SUFFIX = ".meta.json"
    }
}
