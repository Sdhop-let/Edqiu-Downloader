package com.ed.edqiu.orchestrator

/** 平台识别置信度。 */
enum class MatchConfidence {
    /** 确定命中（如 X status 严格口径 / Bluesky profile+post 形态）。 */
    EXACT,

    /** 弱匹配（host 命中但形态存疑），编排层可继续尝试其他 resolver。 */
    PROBABLE,
}

/**
 * 平台识别结果（PlatformResolver.canHandle 产物）。
 *
 * 波 2 映射 PostUrlParser.parse:37 的 PostRef 产物：
 * Tweet(id)/BskyPost(handle,rkey,url)/Instagram(shortcode) → 本类型字段。
 */
data class MatchResult(
    val resolverId: String,
    val platform: Platform,
    val confidence: MatchConfidence,
    /** 识别出的 postId（X=tweetId / Bluesky=rkey / IG=shortcode）；未识别为 null。 */
    val postId: String? = null,
)
