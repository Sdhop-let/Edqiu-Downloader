package com.ed.edqiu.orchestrator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EngineSelection 引擎选择策略纯函数测试（阶段 2）。
 * 样本全部虚构，不依赖任何既有类（orchestrator 包零外部依赖口径）。
 * 回归点：能力硬过滤 > 用户禁用 > 认证 > 健康度 > 用户指定 > 画质/合并/Range/限流的
 * 因子优先级，以及全候选不适用时的 NoEngineAvailable 失败语义。
 */
class EngineSelectionTest {

    // ==================== 样本构造 ====================

    private val tweetInput = MediaInput(
        rawUrl = "https://x.com/i/status/1234567890123",
        platform = Platform.X,
        postId = "1234567890123",
        normalizedUrl = "https://x.com/i/status/1234567890123",
        expectedMediaKinds = setOf(MediaKind.VIDEO),
    )

    private fun capability(
        engineId: String,
        platforms: Set<Platform> = setOf(Platform.X, Platform.BLUESKY),
        mediaKinds: Set<MediaKind> = setOf(MediaKind.VIDEO, MediaKind.IMAGE),
        requiresAuth: Boolean = false,
        maxQualityShortEdge: Int = 0,
        supportsMuxing: Boolean = false,
        supportsRange: Boolean = false,
        rateLimitRisk: RateLimitRisk = RateLimitRisk.NONE,
    ) = EngineCapability(
        engineId = engineId,
        platforms = platforms,
        mediaKinds = mediaKinds,
        requiresAuth = requiresAuth,
        maxQualityShortEdge = maxQualityShortEdge,
        supportsMuxing = supportsMuxing,
        supportsRangeResumption = supportsRange,
        rateLimitRisk = rateLimitRisk,
    )

    private fun health(
        engineId: String,
        available: Boolean = true,
        consecutiveFailures: Int = 0,
        recentSuccessRate: Double? = null,
        recentFailedPostIds: Set<String> = emptySet(),
        breakerNote: String? = null,
    ) = EngineHealthSnapshot(
        engineId = engineId,
        available = available,
        consecutiveFailures = consecutiveFailures,
        recentSuccessRate = recentSuccessRate,
        recentFailedPostIds = recentFailedPostIds,
        breakerNote = breakerNote,
    )

    private fun candidate(
        engineId: String,
        cap: EngineCapability = capability(engineId),
        h: EngineHealthSnapshot = health(engineId),
        authValid: Boolean? = null,
    ) = EngineSelection.Candidate(engineId, cap, h, authValid)

    private fun select(
        input: MediaInput = tweetInput,
        candidates: List<EngineSelection.Candidate>,
        preferred: String? = null,
        disabled: Set<String> = emptySet(),
    ): EngineSelection.Outcome =
        EngineSelection.selectEngine(input, candidates, preferred, disabled)

    private fun selectedId(outcome: EngineSelection.Outcome): String =
        (outcome as? EngineSelection.Outcome.Selected)?.engineId
            ?: error("期望 Selected，实际 $outcome")

    private fun selectedReasons(outcome: EngineSelection.Outcome): List<String> =
        (outcome as? EngineSelection.Outcome.Selected)?.reasons
            ?: error("期望 Selected，实际 $outcome")

    // ==================== 能力匹配（硬过滤）优先 ====================

    @Test fun capabilityMatchBeatsHealthScore() {
        // 甲健康度完美但只支持 IMAGE；乙连败 2 次但支持 VIDEO——能力硬过滤先行，乙当选
        val healthyButImageOnly = candidate(
            "healthy-image-only",
            cap = capability("healthy-image-only", mediaKinds = setOf(MediaKind.IMAGE)),
        )
        val strugglingVideo = candidate(
            "struggling-video",
            h = health("struggling-video", consecutiveFailures = 2),
        )
        assertEquals("struggling-video", selectedId(select(candidates = listOf(healthyButImageOnly, strugglingVideo))))
    }

    @Test fun platformMismatchExcluded() {
        val bskyOnly = candidate("bsky-only", cap = capability("bsky-only", platforms = setOf(Platform.BLUESKY)))
        val outcome = select(candidates = listOf(bskyOnly))
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        val reasons = (outcome as EngineSelection.Outcome.NoEngineAvailable).reasons
        assertTrue(reasons.single().contains("不支持平台 X"))
    }

    @Test fun mediaKindMismatchExcluded() {
        // 期望混合媒体但引擎只会视频——expectedMediaKinds 非空时做子集过滤
        val videoOnly = candidate("video-only", cap = capability("video-only", mediaKinds = setOf(MediaKind.VIDEO)))
        val mixedInput = tweetInput.copy(expectedMediaKinds = setOf(MediaKind.VIDEO, MediaKind.IMAGE))
        val outcome = select(mixedInput, listOf(videoOnly))
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        val reasons = (outcome as EngineSelection.Outcome.NoEngineAvailable).reasons
        assertTrue(reasons.single().contains("媒体类型不匹配"))
    }

    @Test fun unknownMediaKindsOnlyRequirePlatformMatch() {
        // expectedMediaKinds 为空（解析前未知内容）时只做平台匹配
        val imageOnly = candidate("image-only", cap = capability("image-only", mediaKinds = setOf(MediaKind.IMAGE)))
        val blindInput = tweetInput.copy(expectedMediaKinds = emptySet())
        assertEquals("image-only", selectedId(select(blindInput, listOf(imageOnly))))
    }

    // ==================== 用户禁用（一票排除） ====================

    @Test fun disabledEngineExcluded() {
        val a = candidate("engine-a")
        val b = candidate("engine-b")
        assertEquals("engine-b", selectedId(select(candidates = listOf(a, b), disabled = setOf("engine-a"))))
    }

    @Test fun disabledBeatsPreferred() {
        val only = candidate("engine-a")
        val outcome = select(candidates = listOf(only), preferred = "engine-a", disabled = setOf("engine-a"))
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        val reasons = (outcome as EngineSelection.Outcome.NoEngineAvailable).reasons
        assertTrue(reasons.single().contains("用户禁用"))
    }

    @Test fun preferredExcludedReasonNotedWhenFiltered() {
        // 用户指定的引擎被健康过滤（熔断）时，排除理由保留在 NoEngineAvailable 文案里
        val preferred = candidate(
            "preferred-broken",
            h = health("preferred-broken", available = false, breakerNote = "（连续失败 3 次，冷却 10 分钟）"),
        )
        val outcome = select(candidates = listOf(preferred), preferred = "preferred-broken")
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        val reasons = (outcome as EngineSelection.Outcome.NoEngineAvailable).reasons
        assertTrue(reasons.joinToString().contains("熔断"))
    }

    // ==================== 用户指定优先 ====================

    @Test fun preferredEngineWinsWhenEligible() {
        val a = candidate("engine-a", cap = capability("engine-a", maxQualityShortEdge = 2160))
        val b = candidate("engine-b", cap = capability("engine-b", maxQualityShortEdge = 1080))
        val outcome = select(candidates = listOf(a, b), preferred = "engine-b")
        assertEquals("engine-b", selectedId(outcome))
        assertTrue(selectedReasons(outcome).first().contains("用户指定引擎 engine-b"))
    }

    // ==================== 健康度（熔断/亲和/排序） ====================

    @Test fun breakerOpenEngineExcluded() {
        val broken = candidate(
            "broken",
            h = health("broken", available = false, breakerNote = "（连续失败 3 次，冷却 10 分钟）"),
        )
        val healthy = candidate("healthy")
        assertEquals("healthy", selectedId(select(candidates = listOf(broken, healthy))))
    }

    @Test fun affinityFailedEngineExcluded() {
        // 该推文 24h 内在 engine-a 失败过 → 本轮亲和跳过（DownloadEngineHealth.failedBefore 口径）
        val affinityBlocked = candidate(
            "engine-a",
            h = health("engine-a", recentFailedPostIds = setOf(tweetInput.postId)),
        )
        val fresh = candidate("engine-b")
        val outcome = select(candidates = listOf(affinityBlocked, fresh))
        assertEquals("engine-b", selectedId(outcome))
    }

    @Test fun higherSuccessRateWins() {
        val a = candidate("engine-a", h = health("engine-a", recentSuccessRate = 0.4))
        val b = candidate("engine-b", h = health("engine-b", recentSuccessRate = 0.9))
        val outcome = select(candidates = listOf(a, b))
        assertEquals("engine-b", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("近期成功率") })
    }

    @Test fun fewerConsecutiveFailuresWinsWhenRateUnknown() {
        val a = candidate("engine-a", h = health("engine-a", consecutiveFailures = 2))
        val b = candidate("engine-b", h = health("engine-b", consecutiveFailures = 0))
        val outcome = select(candidates = listOf(a, b))
        assertEquals("engine-b", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("无连续失败记录") })
    }

    // ==================== 认证有效性 ====================

    @Test fun authInvalidExcluded() {
        val needsAuth = candidate("auth-engine", cap = capability("auth-engine", requiresAuth = true), authValid = false)
        val plain = candidate("plain-engine")
        assertEquals("plain-engine", selectedId(select(candidates = listOf(needsAuth, plain))))
    }

    @Test fun authUnknownStillEligible() {
        // authValid=null（未知）按可用处理，与既有链「Cookie 可选」口径一致
        val needsAuth = candidate("auth-engine", cap = capability("auth-engine", requiresAuth = true), authValid = null)
        assertEquals("auth-engine", selectedId(select(candidates = listOf(needsAuth))))
    }

    // ==================== 画质/合并/Range/限流（健康度相同下的排序因子） ====================

    @Test fun higherQualityWinsOnHealthTie() {
        val q1080 = candidate("q1080", cap = capability("q1080", maxQualityShortEdge = 1080))
        val q2160 = candidate("q2160", cap = capability("q2160", maxQualityShortEdge = 2160))
        val outcome = select(candidates = listOf(q1080, q2160))
        assertEquals("q2160", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("画质档位更优") })
    }

    @Test fun muxingSupportWinsOnQualityTie() {
        val plain = candidate("plain", cap = capability("plain", maxQualityShortEdge = 1080))
        val muxer = candidate("muxer", cap = capability("muxer", maxQualityShortEdge = 1080, supportsMuxing = true))
        val outcome = select(candidates = listOf(plain, muxer))
        assertEquals("muxer", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("音视频合并") })
    }

    @Test fun rangeSupportWinsOnEarlierFactorTie() {
        val noRange = candidate("no-range", cap = capability("no-range", supportsRange = false))
        val withRange = candidate("with-range", cap = capability("with-range", supportsRange = true))
        val outcome = select(candidates = listOf(noRange, withRange))
        assertEquals("with-range", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("断点续传") })
    }

    @Test fun lowerRateLimitRiskWinsOnEarlierFactorTie() {
        val risky = candidate("risky", cap = capability("risky", rateLimitRisk = RateLimitRisk.HIGH))
        val calm = candidate("calm", cap = capability("calm", rateLimitRisk = RateLimitRisk.LOW))
        val outcome = select(candidates = listOf(risky, calm))
        assertEquals("calm", selectedId(outcome))
        assertTrue(selectedReasons(outcome).any { it.contains("限流风险低") })
    }

    // ==================== 失败语义 ====================

    @Test fun allCandidatesExcludedReportsPerCandidateReasons() {
        val disabled = candidate("disabled", cap = capability("disabled", platforms = setOf(Platform.BLUESKY)))
        val broken = candidate(
            "broken",
            h = health("broken", available = false, breakerNote = "（连续失败 3 次，冷却 10 分钟）"),
        )
        val affinity = candidate(
            "affinity",
            h = health("affinity", recentFailedPostIds = setOf(tweetInput.postId)),
        )
        val outcome = select(candidates = listOf(disabled, broken, affinity))
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        val reasons = (outcome as EngineSelection.Outcome.NoEngineAvailable).reasons
        // 逐候选排除理由：三个候选各一条（fromSkip 语义：编排层不烧重试额度）
        assertEquals(3, reasons.size)
        assertTrue(reasons[0].contains("不支持平台"))
        assertTrue(reasons[1].contains("熔断"))
        assertTrue(reasons[2].contains("亲和"))
    }

    @Test fun noCandidatesFailsCleanly() {
        val outcome = select(candidates = emptyList())
        assertTrue(outcome is EngineSelection.Outcome.NoEngineAvailable)
        assertTrue((outcome as EngineSelection.Outcome.NoEngineAvailable).reasons.isEmpty())
    }

    @Test fun selectionIsDeterministic() {
        // 纯函数口径：同输入同输出（因子全相等时按 engineId 字典序收尾）
        val a = candidate("engine-a", cap = capability("engine-a"))
        val b = candidate("engine-b", cap = capability("engine-b"))
        val first = select(candidates = listOf(a, b))
        val second = select(candidates = listOf(b, a))
        assertEquals(first, second)
        assertEquals("engine-a", selectedId(first))
    }

    // ==================== 理由文案生成 ====================

    @Test fun winnerReasonsAreHumanReadable() {
        val winner = candidate(
            "fxtwitter",
            cap = capability(
                "fxtwitter",
                platforms = setOf(Platform.X),
                mediaKinds = setOf(MediaKind.VIDEO, MediaKind.IMAGE),
                maxQualityShortEdge = 1080,
                supportsRange = true,
            ),
            h = health("fxtwitter", recentSuccessRate = 0.95),
        )
        val outcome = select(candidates = listOf(winner))
        val reasons = selectedReasons(outcome)
        assertTrue(reasons.first().contains("能力匹配"))
        assertTrue(reasons.any { it.contains("近期成功率优先（95%）") })
        assertTrue(reasons.any { it.contains("无连续失败记录") })
        assertTrue(reasons.any { it.contains("画质档位更优（短边 1080px）") })
        assertTrue(reasons.any { it.contains("断点续传") })
        assertTrue(reasons.any { it.contains("限流风险低") })
    }
}
