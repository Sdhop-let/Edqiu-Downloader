package com.ed.edqiu.orchestrator

/**
 * 引擎预检结果（download 前调用，编排层据此决策「跑/跳/挡」）。
 *
 * 语义映射既有链路：
 * - [Skip] ← DownloadEngineHealth.isEngineAvailable=false（熔断冷却，DownloadEngineHealth.kt:43）
 *   或 failedBefore=true（24h 推文亲和，DownloadEngineHealth.kt:59）；
 * - [Blocked] ← 第三方 API 未配置（ThirdPartyApiPreferences.isConfigured 门控，
 *   DownloaderClient.kt:750）或认证态缺失（requiresAuth 且 CookiePreferences.hasCookies=false）
 *   或能力不符（平台/媒体类型不支持）。
 *
 * Skip/Blocked 都不是失败：编排层对全部被挡的请求以 fromSkip=true 收尾
 * （「跳过 ≠ 真失败」，DownloaderClient.kt:290 口径，不烧重试额度）。
 */
sealed interface EnginePreflight {
    /** 可执行（可附说明，如「Cookie 已生效」）。 */
    data class Ready(val notes: List<String> = emptyList()) : EnginePreflight

    /** 被健康度跳过（熔断/亲和）——本轮换下一引擎，不计失败。 */
    data class Skip(val reason: String, val breakerOpen: Boolean) : EnginePreflight

    /** 结构性不可用（未配置/认证缺失/能力不符）——本轮换下一引擎，也不计失败。 */
    data class Blocked(val reasons: List<String>) : EnginePreflight
}
