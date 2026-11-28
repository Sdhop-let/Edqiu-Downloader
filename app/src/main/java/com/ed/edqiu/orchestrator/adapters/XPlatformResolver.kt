package com.ed.edqiu.orchestrator.adapters

import com.ed.edqiu.domain.PostRef
import com.ed.edqiu.domain.PostUrlParser
import com.ed.edqiu.orchestrator.MatchConfidence
import com.ed.edqiu.orchestrator.MatchResult
import com.ed.edqiu.orchestrator.MediaInput
import com.ed.edqiu.orchestrator.Platform
import com.ed.edqiu.orchestrator.PlatformResolver
import com.ed.edqiu.orchestrator.ResolveOptions
import com.ed.edqiu.orchestrator.ResolveResult

/**
 * 步骤②（设计文档 §5-2）：X/Twitter 平台 resolver——包装 [PostUrlParser]（正则口径原样复用）。
 *
 * 平台识别：PostRef.Tweet(id) → EXACT + postId；非 X 链接 → platform=UNKNOWN（编排层视为
 * 「本 resolver 不处理」，继续尝试其他 resolver）。
 *
 * 解析：X 平台**无独立解析阶段**——FXTwitter API 解析融合在
 * [com.ed.edqiu.downloader.InternalMediaDownloader.downloadTweet] 内部（fxtwitter 引擎 Adapter
 * 同样原样调用它），故 [fusedResolution]=true；resolve 永不被编排层调用。
 *
 * 回滚方式：删除本文件（设计 §5 步骤 2「回滚=删文件」；DownloaderClient 门面自身保留
 * PostUrlParser.parse 做请求组装，不经过本类）。
 */
class XPlatformResolver : PlatformResolver {

    override val resolverId: String = "x-posturl"
    override val platform: Platform = Platform.X

    /** X 解析融合于引擎执行内（InternalMediaDownloader.downloadTweet 自带 FXTwitter API 解析）。 */
    override val fusedResolution: Boolean = true

    override fun canHandle(rawUrl: String): MatchResult =
        when (val ref = PostUrlParser.parse(rawUrl)) {
            is PostRef.Tweet -> MatchResult(
                resolverId = resolverId,
                platform = Platform.X,
                confidence = MatchConfidence.EXACT,
                postId = ref.id,
            )
            // BskyPost/Instagram/无匹配：不是本 resolver 的平台，UNKNOWN 表示「不处理」
            else -> MatchResult(
                resolverId = resolverId,
                platform = Platform.UNKNOWN,
                confidence = MatchConfidence.PROBABLE,
                postId = null,
            )
        }

    /**
     * X 平台无独立解析阶段（解析融合于 fxtwitter/ytdlp 引擎执行内），编排层永不调用本方法。
     * 保留接口实现的完整性；误用时快速失败并给出迁移说明。
     */
    override suspend fun resolve(input: MediaInput, options: ResolveOptions): ResolveResult =
        throw UnsupportedOperationException(
            "X 平台无独立解析阶段：FXTwitter 解析融合于引擎执行内" +
                "（InternalMediaDownloader.downloadTweet），编排层应跳过 resolve（fusedResolution=true）"
        )
}
