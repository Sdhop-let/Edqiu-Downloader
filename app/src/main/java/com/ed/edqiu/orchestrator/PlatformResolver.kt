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

    /** 平台识别（纯函数口径；波 2 委托 PostUrlParser.parse）。 */
    fun canHandle(rawUrl: String): MatchResult

    /**
     * 解析帖子媒体清单。
     * @throws 对应既有解析异常映射：PostGone（帖子不存在/删除）、Timeout/Network（网络失败）、
     *   NoMedia（纯文字/引用帖）——见 [EngineError] 分类表。
     */
    suspend fun resolve(input: MediaInput, options: ResolveOptions): ResolveResult
}
