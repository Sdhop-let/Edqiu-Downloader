package com.ed.edqiu.orchestrator

/**
 * 可解释的引擎选择策略（纯函数：无 IO、无全局状态、输入相同则输出相同——可单测）。
 *
 * 输入：候选引擎（能力快照 + 健康快照 + 认证态）+ 用户偏好。
 * 输出：选中引擎 + 人类可读选择理由列表；或全候选不适用 + 逐候选排除理由。
 *
 * 排序因子（按优先级；对应任务书 5.2/5.4）：
 * 1. **用户禁用**（一票排除，禁用优先于指定）；
 * 2. **能力匹配**（硬过滤）：平台 ∈ capabilities.platforms，且
 *    input.expectedMediaKinds ⊆ mediaKinds（expectedMediaKinds 为空时只做平台匹配）；
 * 3. **认证有效性**：requiresAuth 且 authValid=false → 排除（null=未知，按可用处理）；
 * 4. **健康度**（硬过滤 + 排序）：熔断 available=false → 排除；24h 亲和
 *    （recentFailedPostIds 含 postId）→ 排除；剩余按 recentSuccessRate（降序，null 视为
 *    0.5 中性）→ consecutiveFailures（升序）；
 * 5. **用户指定**：通过 1-4 的 preferredEngineId 直接当选；
 * 6. **清晰度/合并**：maxQualityShortEdge 降序 → supportsMuxing 降序
 *    （对应「有声源不得回退为纯视频」，VideoSourcePolicy.kt:3）；
 * 7. **Range 断点续传**支持者优先；
 * 8. **限流风险**低者优先。
 *
 * 失败语义：无候选通过 1-4 时返回 NoEngineAvailable（附逐候选排除理由），编排层按
 * fromSkip=true 收尾——「跳过 ≠ 真失败」，不烧 attemptCount（DownloaderClient.kt:290 口径）。
 *
 * 波 2 接线位置：替换 DownloaderClient.launchEngines:129 的三层固定 if/else 链。
 */
object EngineSelection {

    /** 选择输入：能力快照 + 健康快照 + 认证态三合一。 */
    data class Candidate(
        val engineId: String,
        val capabilities: EngineCapability,
        val health: EngineHealthSnapshot,
        /** 该引擎认证态当前是否有效（requiresAuth=false 时忽略；null=未知，按可用处理）。 */
        val authValid: Boolean? = null,
    )

    sealed interface Outcome {
        /** 选中引擎 + 人类可读选择理由（每条一个因子）。 */
        data class Selected(val engineId: String, val reasons: List<String>) : Outcome

        /** 全候选不适用：reasons 为逐候选排除理由（编排层按 fromSkip=true 收尾）。 */
        data class NoEngineAvailable(val reasons: List<String>) : Outcome
    }

    /**
     * 引擎选择。
     * @param preferredEngineId 用户指定引擎（须通过能力/健康过滤；被禁用时失效）。
     * @param disabledEngineIds 用户禁用名单（一票排除）。
     */
    fun selectEngine(
        input: MediaInput,
        candidates: List<Candidate>,
        preferredEngineId: String? = null,
        disabledEngineIds: Set<String> = emptySet(),
    ): Outcome {
        val exclusions = mutableListOf<String>()
        val eligible = mutableListOf<Candidate>()
        for (candidate in candidates) {
            val reason = exclusionReason(input, candidate, disabledEngineIds)
            if (reason == null) {
                eligible += candidate
            } else {
                exclusions += "${candidate.engineId}：$reason"
            }
        }
        if (eligible.isEmpty()) {
            return Outcome.NoEngineAvailable(exclusions.toList())
        }

        // 用户指定优先（禁用/能力/健康过滤已在上一步生效）
        if (preferredEngineId != null) {
            val preferred = eligible.firstOrNull { it.engineId == preferredEngineId }
            if (preferred != null) {
                val reasons = mutableListOf("用户指定引擎 $preferredEngineId")
                reasons += fitnessReasons(input, preferred)
                return Outcome.Selected(preferredEngineId, reasons.toList())
            }
            exclusions += "用户指定的引擎 $preferredEngineId 未通过能力/健康过滤"
        }

        val ranked = eligible.sortedWith(
            compareByDescending<Candidate> { it.health.recentSuccessRate ?: NEUTRAL_SUCCESS_RATE }
                .thenBy { it.health.consecutiveFailures }
                .thenByDescending { it.capabilities.maxQualityShortEdge }
                .thenByDescending { it.capabilities.supportsMuxing }
                .thenByDescending { it.capabilities.supportsRangeResumption }
                .thenBy { it.capabilities.rateLimitRisk.ordinal }
                // 终序：字典序保证纯函数在因子全相等时仍确定
                .thenBy { it.engineId }
        )
        val winner = ranked.first()
        val reasons = fitnessReasons(input, winner)
        return Outcome.Selected(winner.engineId, reasons)
    }

    /** 单候选排除判定：返回排除理由，null=可用。 */
    private fun exclusionReason(
        input: MediaInput,
        candidate: Candidate,
        disabledEngineIds: Set<String>,
    ): String? {
        if (candidate.engineId in disabledEngineIds) return "用户禁用"
        val cap = candidate.capabilities
        if (input.platform !in cap.platforms) return "不支持平台 ${input.platform}"
        if (input.expectedMediaKinds.isNotEmpty() && !cap.mediaKinds.containsAll(input.expectedMediaKinds)) {
            val needed = input.expectedMediaKinds.joinToString("/") { it.name }
            val supported = cap.mediaKinds.joinToString("/") { it.name }
            return "媒体类型不匹配（需要 $needed，引擎支持 $supported）"
        }
        if (cap.requiresAuth && candidate.authValid == false) return "认证态失效"
        if (!candidate.health.available) {
            return candidate.health.breakerNote?.let { "引擎熔断中$it" } ?: "引擎熔断冷却中"
        }
        if (input.postId in candidate.health.recentFailedPostIds) {
            return "该帖子 24h 内在此引擎失败过（亲和跳过）"
        }
        return null
    }

    /** 选中理由生成：逐因子人类可读文案（诊断 UI 直接展示）。 */
    private fun fitnessReasons(input: MediaInput, winner: Candidate): List<String> {
        val reasons = mutableListOf<String>()
        val cap = winner.capabilities
        if (input.expectedMediaKinds.isNotEmpty()) {
            val kinds = cap.mediaKinds.joinToString("/") { it.name }
            reasons += "能力匹配：平台 ${input.platform}，媒体 $kinds"
        }
        winner.health.recentSuccessRate?.let { rate ->
            reasons += "近期成功率优先（${(rate * 100).toInt()}%）"
        }
        if (winner.health.consecutiveFailures == 0) {
            reasons += "无连续失败记录"
        } else {
            reasons += "连续失败较少（${winner.health.consecutiveFailures} 次）"
        }
        if (cap.maxQualityShortEdge > 0) {
            reasons += "画质档位更优（短边 ${cap.maxQualityShortEdge}px）"
        }
        if (cap.supportsMuxing) reasons += "支持音视频合并（不回退纯视频）"
        if (cap.supportsRangeResumption) reasons += "支持断点续传（Range）"
        if (cap.rateLimitRisk == RateLimitRisk.NONE || cap.rateLimitRisk == RateLimitRisk.LOW) {
            reasons += "限流风险低（${cap.rateLimitRisk.name}）"
        }
        return reasons
    }

    private const val NEUTRAL_SUCCESS_RATE = 0.5
}
