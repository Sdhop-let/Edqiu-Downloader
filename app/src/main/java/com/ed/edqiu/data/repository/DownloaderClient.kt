package com.ed.edqiu.data.repository

import android.content.Context
import com.ed.edqiu.data.model.ProxySettings
import com.ed.edqiu.data.preferences.ProxyPreferences
import com.ed.edqiu.domain.PostRef
import com.ed.edqiu.domain.PostUrlParser
import com.ed.edqiu.downloader.InternalMediaDownloader
import com.ed.edqiu.orchestrator.DefaultDownloadOrchestrator
import com.ed.edqiu.orchestrator.DownloadLane
import com.ed.edqiu.orchestrator.DownloadRequest
import com.ed.edqiu.orchestrator.MediaInput
import com.ed.edqiu.orchestrator.Platform
import com.ed.edqiu.orchestrator.ResolveOptions

/**
 * 收件箱下载客户端门面（阶段 2 步骤⑥切换点，设计文档 PHASE2_ORCHESTRATOR_DESIGN §5）。
 *
 * 波 2 起，三层引擎链（引擎一 FXTwitter / 引擎二 yt-dlp / 引擎三 第三方 API 兜底）、
 * Bluesky 双路下载、熔断/亲和记账、降级与自救热修全部由
 * [DefaultDownloadOrchestrator] 接管；
 * 本类收薄为**门面**：平台分派（[PostUrlParser]）→ DownloadRequest 组装 →
 * 编排结果映射回 [LaunchResult] 四分支。
 *
 * **对外 API 签名不变**（SavedLinkRepository.launch 调用点零改动）；
 * **切换点前后行为零差异**（铁律）：
 * - LaunchResult 四分支语义原样保留（Downloaded/Failed(fromSkip)/TweetGone/Cancelled）；
 * - 失败文案聚合格式由编排层逐字复刻（内部下载失败（…）；yt-dlp 回退失败（…）；…）；
 * - Bus 任务/通知/媒体扫描路径在引擎 Adapter 内不变。
 *
 * 回滚方式：revert 步骤⑥提交即恢复旧 launchEngines 链（编排层与引擎 Adapter 完全解耦）。
 */
class DownloaderClient(
    private val context: Context,
    private val orchestrator: DefaultDownloadOrchestrator,
) {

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
         * next_retry_at、不记熔断/亲和。
         */
        data object Cancelled : LaunchResult
    }

    /**
     * @param manual 是否用户下载线（用户点下载/详情页/重试= true；订阅轮询自动下载 = false）。
     *   仅 manual 的引擎失败计入全局熔断器（[com.ed.edqiu.downloader.DownloadEngineHealth]），
     *   订阅线失败不影响手动下载。
     */
    suspend fun launch(rawUrl: String, proxy: ProxySettings? = null, manual: Boolean = false): LaunchResult {
        // E-0.1.3 平台分派（PostUrlParser 口径原样保留）：X 推文走编排引擎链；
        // Bluesky 帖子走 bsky 引擎；IG 已识别但通道待后续版本。
        return when (val ref = PostUrlParser.parse(rawUrl)) {
            null -> LaunchResult.Failed("链接中没有有效的推文 ID")
            is PostRef.Instagram -> LaunchResult.Failed("Instagram 下载通道将在后续版本提供")
            is PostRef.Tweet -> runOrchestrated(
                MediaInput(
                    rawUrl = rawUrl,
                    platform = Platform.X,
                    postId = ref.id,
                    // 旧 launchTweet:96 规范化口径
                    normalizedUrl = "https://x.com/i/status/${ref.id}",
                ),
                proxy,
                manual,
            )
            is PostRef.BskyPost -> runOrchestrated(
                MediaInput(
                    rawUrl = rawUrl,
                    platform = Platform.BLUESKY,
                    postId = ref.rkey,
                    // 帖子页官方形态（PostUrlParser.parse 生成口径）
                    normalizedUrl = ref.url,
                    authorHandle = ref.handle,
                ),
                proxy,
                manual,
            )
        }
    }

    /** 请求组装（智能代理口径 = 旧 launchEngines:139 / blueskyDownload:346）+ 结果映射。 */
    private suspend fun runOrchestrated(
        input: MediaInput,
        proxy: ProxySettings?,
        manual: Boolean,
    ): LaunchResult {
        // 智能代理（2026-09-14 网络路径优化）：调用方未显式传 proxy 时，读用户设置代理
        val smartProxyUrl = proxy?.toProxyUrl()
            ?: ProxyPreferences(context).getProxySettings().takeIf { it.enabled }?.toProxyUrl()
        val request = DownloadRequest(
            // 幂等键：平台 + 帖子 id（同一帖重试/降级复用同一 taskId 前缀序号，
            // 「引擎切换不重复创建媒体记录」验收口径）
            requestId = "${input.platform.name}:${input.postId}",
            input = input,
            options = ResolveOptions(
                lane = if (manual) DownloadLane.USER else DownloadLane.SUBSCRIPTION,
                proxyUrl = smartProxyUrl,
            ),
        )
        return when (val outcome = orchestrator.runToEnd(request)) {
            is DefaultDownloadOrchestrator.Outcome.Completed ->
                LaunchResult.Downloaded(outcome.artifacts.map { artifact ->
                    // DownloadedArtifact → DownloadedFile 逐字段逆映射（无损）
                    InternalMediaDownloader.DownloadedFile(
                        tweetId = artifact.postId,
                        filePath = artifact.filePath,
                        downloadedAt = artifact.downloadedAt,
                        authorId = artifact.authorId,
                        authorName = artifact.authorName,
                        caption = artifact.caption,
                        thumbnailUrl = artifact.thumbnailUrl,
                        publishedAt = artifact.publishedAt,
                    )
                })
            DefaultDownloadOrchestrator.Outcome.TweetGone -> LaunchResult.TweetGone
            DefaultDownloadOrchestrator.Outcome.Cancelled -> LaunchResult.Cancelled
            is DefaultDownloadOrchestrator.Outcome.Failed ->
                LaunchResult.Failed(outcome.message, outcome.fromSkip)
        }
    }
}
