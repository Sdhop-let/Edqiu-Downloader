package com.ed.edqiu.orchestrator

/**
 * 平台解析器：URL → 平台识别（canHandle）→ 媒体清单解析（resolve）。
 *
 * 波 2 映射（复用不重造）：
 * - X：domain/PostUrlParser.kt:18（正则口径）+ InternalMediaDownloader.fetchTweetJson
 *   （FXTwitter API）组合为 X 平台 resolver；
 * - Bluesky：downloader/BlueskyPostResolver.kt:31 resolve（AppView 两步：resolveHandle→did、
 *   getPosts→媒体清单）直接适配；
 * - Instagram：PostUrlParser 已识别 PostRef.Instagram——canHandle 返回 EXACT，但引擎侧无
 *   候选，EngineSelection 返回 NoEngineAvailable，保持「识别不下载」占位（PostUrlParser.kt:11）。
 */
interface PlatformResolver {
    val resolverId: String
    val platform: Platform

    /**
     * 平台解析是否融合于引擎执行内（波 2 增量属性，默认 false）：
     * - X：FXTwitter API 解析发生在 [com.ed.edqiu.downloader.InternalMediaDownloader.downloadTweet]
     *   内部（无独立解析阶段）；
     * - Bluesky：AppView 解析融合于 bsky 引擎（解析失败的健康记账时序与下载同体，
     *   DownloaderClient.blueskyDownload:349 口径）——独立 resolve 会造成重复网络请求。
     * true 时编排层跳过独立 resolve 阶段（MediaInput.expectedMediaKinds 保持空集，只做平台匹配）。
     */
    val fusedResolution: Boolean get() = false

    /** 平台识别（纯函数口径；波 2 委托 PostUrlParser.parse）。 */
    fun canHandle(rawUrl: String): MatchResult

    /**
     * 解析帖子媒体清单。
     * @throws 对应既有解析异常映射：PostGone（帖子不存在/删除）、Timeout/Network（网络失败）、
     *   NoMedia（纯文字/引用帖）——见 [EngineError] 分类表。
     */
    suspend fun resolve(input: MediaInput, options: ResolveOptions): ResolveResult
}
