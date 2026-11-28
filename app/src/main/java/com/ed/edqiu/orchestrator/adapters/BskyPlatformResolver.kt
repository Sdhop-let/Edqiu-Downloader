package com.ed.edqiu.orchestrator.adapters

import com.ed.edqiu.domain.PostRef
import com.ed.edqiu.domain.PostUrlParser
import com.ed.edqiu.downloader.BlueskyPostResolver
import com.ed.edqiu.orchestrator.MatchConfidence
import com.ed.edqiu.orchestrator.MatchResult
import com.ed.edqiu.orchestrator.MediaInput
import com.ed.edqiu.orchestrator.MediaKind
import com.ed.edqiu.orchestrator.Platform
import com.ed.edqiu.orchestrator.PlatformResolver
import com.ed.edqiu.orchestrator.ResolveOptions
import com.ed.edqiu.orchestrator.ResolveResult
import com.ed.edqiu.orchestrator.ResolvedMedia

/**
 * 步骤②（设计文档 §5-2）：Bluesky 平台 resolver——包装 [PostUrlParser]（识别）与
 * [BlueskyPostResolver]（AppView 解析）。
 *
 * 解析：bsky 的 AppView 解析**融合在 bsky 引擎 Adapter 内**（旧 blueskyDownload 的解析
 * 失败健康记账与下载同体，DownloaderClient.kt:349 口径），故 [fusedResolution]=true——
 * 编排层若独立调用 resolve 会对 getPosts 发起重复网络请求。本方法的实现供未来非融合
 * 场景（如订阅线预解析）使用，当前编排层不消费。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 2「回滚=删文件」）。
 */
class BskyPlatformResolver : PlatformResolver {

    override val resolverId: String = "bsky-appview"
    override val platform: Platform = Platform.BLUESKY

    /** AppView 解析融合于 BskyDownloadEngine（避免 getPosts 重复请求）。 */
    override val fusedResolution: Boolean = true

    override fun canHandle(rawUrl: String): MatchResult =
        when (val ref = PostUrlParser.parse(rawUrl)) {
            is PostRef.BskyPost -> MatchResult(
                resolverId = resolverId,
                platform = Platform.BLUESKY,
                confidence = MatchConfidence.EXACT,
                postId = ref.rkey,
            )
            else -> MatchResult(
                resolverId = resolverId,
                platform = Platform.UNKNOWN,
                confidence = MatchConfidence.PROBABLE,
                postId = null,
            )
        }

    /**
     * AppView 两步解析（resolveHandle→did、getPosts→媒体清单），委托
     * [BlueskyPostResolver.resolve]（did 进程内缓存，不重造）。
     *
     * @throws BlueskyPostResolver.PostNotFoundException 帖子不存在/删除/私密不可见（主链路引擎映射 PostGone）
     * @throws BlueskyPostResolver.NoMediaException 帖子存在但无本帖媒体（主链路引擎映射 NoMedia）
     * @throws BlueskyPostResolver.RateLimitedException AppView 匿名限流（主链路引擎映射 RateLimited）
     * @throws BlueskyPostResolver.ResolveException 网络/结构失败（主链路引擎映射 Network/Unknown）
     */
    override suspend fun resolve(input: MediaInput, options: ResolveOptions): ResolveResult {
        val handle = input.authorHandle
            ?: throw BlueskyPostResolver.ResolveException("MediaInput 缺少 authorHandle（Bluesky 解析入参）")
        val post = BlueskyPostResolver.resolve(handle, input.postId, options.proxyUrl)
        return ResolveResult(
            postId = input.postId,
            platform = Platform.BLUESKY,
            authorHandle = post.authorHandle,
            authorName = post.authorName,
            avatarUrl = post.avatarUrl,
            caption = post.caption,
            publishedAt = post.publishedAt,
            medias = post.medias.map { media ->
                ResolvedMedia(
                    url = media.url,
                    kind = if (media.kind == "video") MediaKind.VIDEO else MediaKind.IMAGE,
                    ext = media.ext,
                    quality = media.quality,
                    thumbnailUrl = media.thumbnail,
                )
            },
        )
    }
}
