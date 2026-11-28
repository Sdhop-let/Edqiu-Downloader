package com.ed.edqiu.orchestrator

/**
 * 引擎健康度快照（orchestrator 自有只读类型）。
 *
 * **复用而非替代** downloader/DownloadEngineHealth（object 内存态，熔断/亲和唯一真源，
 * DownloadEngineHealth.kt:19）：波 2 适配器在每次引擎选择前从 DownloadEngineHealth 读取
 * 映射成本快照（isEngineAvailable / engineBreakerNote / failedBefore），编排层不写回——
 * recordEngineSuccess / recordEngineFailure / markTweetFailed 等写路径仍由引擎适配器在
 * 既有调用点执行，避免双写漂移。
 *
 * recentSuccessRate 波 2 初期可恒为 null（当前无历史统计源），选择排序因子自动退化为
 * consecutiveFailures 单因子；后续若在 DownloadEngineHealth 侧补成功计数，适配器无需改接口。
 */
data class EngineHealthSnapshot(
    val engineId: String,
    /** 引擎当前可用（冷却期内=false，isEngineAvailable 口径）。 */
    val available: Boolean = true,
    /** 连续失败次数（recordEngineFailure 累计，达 3 次进入 10 分钟冷却）。 */
    val consecutiveFailures: Int = 0,
    /** 熔断描述（engineBreakerNote，未熔断=null；形如「（连续失败 3 次，冷却 10 分钟）」）。 */
    val breakerNote: String? = null,
    /** 近期成功率 0.0..1.0（暂无统计源时=null）。 */
    val recentSuccessRate: Double? = null,
    /** 最近一次错误摘要（EngineState.lastError）。 */
    val lastError: String? = null,
    /**
     * 该引擎 24h 内失败过的帖子 id 集合（failedBefore 亲和口径）。
     * 引擎粒度的快照：编排层按当前 postId 做集合包含判断。
     */
    val recentFailedPostIds: Set<String> = emptySet(),
)
