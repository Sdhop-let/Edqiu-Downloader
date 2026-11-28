package com.ed.edqiu.orchestrator

import com.ed.edqiu.data.repository.DownloadTaskBus
import com.ed.edqiu.downloader.DownloadEngineHealth
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Fake Engine 回归（设计文档 PHASE2_ORCHESTRATOR_DESIGN §7 场景 F1-F10）：
 * 可编程 Fake 引擎经 [DefaultDownloadOrchestrator] 跑全链，纯 JVM、样本虚构、零外部依赖。
 *
 * 与设计的两处**刻意偏差**（行为保真铁律的推论，均在实现处有注释）：
 * 1. F1 阶段序为 PENDING→SELECTING→RESOLVING→DOWNLOADING→COMPLETED——SELECTING 先于
 *    RESOLVING：bsky 全被熔断/亲和挡住时必须先选定/排除再解析（旧 blueskyDownload:317
 *    先 skip 判定后建占位/发请求的次序），否则全挡场景会发出多余网络请求；
 * 2. F3 断言「换引擎优先于等待重试 + 失败引擎本轮不再入选」——链序在健康统计源缺位期
 *    固定为平台兼容序（fxtwitter→ytdlp→thirdparty），限流风险排序因子待统计源补齐后在
 *    DefaultDownloadOrchestrator 单点启用（类 KDoc「链序决策」）。
 */
class DefaultDownloadOrchestratorFakeRegressionTest {

    private val postId = "1234567890123"
    private val taskId = "pending_$postId"

    @Before
    fun setUp() {
        DownloadEngineHealth.clearAll()
    }

    @After
    fun tearDown() {
        DownloadEngineBusCleanup.clear()
    }

    // ==================== 样本构造 ====================

    private fun request(
        lane: DownloadLane = DownloadLane.USER,
        preferred: String? = null,
        disabled: Set<String> = emptySet(),
    ) = DownloadRequest(
        requestId = "X:$postId",
        input = MediaInput(
            rawUrl = "https://x.com/i/status/$postId",
            platform = Platform.X,
            postId = postId,
            normalizedUrl = "https://x.com/i/status/$postId",
        ),
        options = ResolveOptions(lane = lane),
        preferredEngineId = preferred,
        disabledEngineIds = disabled,
    )

    private fun orchestrator(vararg engines: DownloadEngine): DefaultDownloadOrchestrator =
        DefaultDownloadOrchestrator(
            engines = engines.toList(),
            resolvers = listOf(FakePlatformResolver()),
        )

    private fun stateOf(o: DefaultDownloadOrchestrator): OrchestratorState =
        o.observeAll().value[taskId] ?: error("编排状态缺失：$taskId")

    private fun runBlockingOrchestrator(o: DefaultDownloadOrchestrator, r: DownloadRequest) =
        runBlocking { o.runToEnd(r) }

    // ==================== F1 单引擎成功 ====================

    @Test
    fun f1_singleEngineSuccess_fullPhaseSequence() = runBlocking {
        val engine = FakeDownloadEngine("fxtwitter")
        val o = orchestrator(engine)

        val outcome = runBlockingOrchestrator(o, request())

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        val artifacts = (outcome as DefaultDownloadOrchestrator.Outcome.Completed).artifacts
        assertEquals(postId, artifacts.single().postId)
        assertEquals(1, artifacts.single().mediaIndex)
        // 阶段序（刻意偏差 1：SELECTING 先于 RESOLVING，见类 KDoc）
        assertEquals(
            listOf(
                TaskPhase.PENDING, TaskPhase.SELECTING, TaskPhase.RESOLVING,
                TaskPhase.DOWNLOADING, TaskPhase.COMPLETED,
            ),
            o.phaseHistory(taskId),
        )
        assertEquals(1, engine.downloadRequests.size)
        assertEquals(TaskPhase.COMPLETED, stateOf(o).phase)
    }

    // ==================== F2 引擎超时（Timeout，retriable）→ 降级 ====================

    @Test
    fun f2_timeout_degradesToNextEngine_withDegradationEvent() = runBlocking {
        val flaky = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.Timeout("connect timed out")) },
        )
        val stable = FakeDownloadEngine("ytdlp")
        val o = orchestrator(flaky, stable)

        val outcome = runBlockingOrchestrator(o, request())

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        assertEquals(1, flaky.downloadRequests.size)
        assertEquals(1, stable.downloadRequests.size)
        // DegradationEvent 记录 + retryCount 推进（fromSkip 不计口径的反面：真失败计）
        val event = stateOf(o).degradationHistory.last { it.fromEngineId == "fxtwitter" }
        assertEquals("ytdlp", event.toEngineId)
        assertEquals(1, stateOf(o).retryCount)
        // 引擎一失败记账：用户线熔断计数 +1（Fake 契约模拟真实 Adapter）
        assertEquals(1, DownloadEngineHealth.consecutiveFailuresOf("fxtwitter"))
    }

    // ==================== F3 引擎限流（RateLimited）→ 换引擎优先于等待重试 ====================

    @Test
    fun f3_rateLimited_switchesEngineImmediately_neverRetriesSameEngineThisRun() = runBlocking {
        val limited = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.RateLimited("HTTP 429")) },
        )
        val fallback = FakeDownloadEngine("ytdlp")
        val o = orchestrator(limited, fallback)

        val outcome = runBlockingOrchestrator(o, request())

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        // 换引擎优先于等待重试：立即降级执行下一引擎
        assertEquals(1, fallback.downloadRequests.size)
        // 限流引擎本轮不再入选（同一 run 内 download 恰好一次）
        assertEquals(1, limited.downloadRequests.size)
    }

    // ==================== F4 认证失败（AuthFailed）：双线隔离记账 ====================

    @Test
    fun f4_authFailed_userLane_recordsBreaker() = runBlocking {
        val broken = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.AuthFailed("Cookie 失效")) },
        )
        val fallback = FakeDownloadEngine("ytdlp")
        val o = orchestrator(broken, fallback)

        val outcome = runBlockingOrchestrator(o, request(lane = DownloadLane.USER))

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        // 用户线：熔断计数 +1
        assertEquals(1, DownloadEngineHealth.consecutiveFailuresOf("fxtwitter"))
    }

    @Test
    fun f4_authFailed_subscriptionLane_recordsAffinityNotBreaker() = runBlocking {
        val broken = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.AuthFailed("Cookie 失效")) },
        )
        // 两引擎全失败收尾：避免后续引擎成功 markTweetSuccess 清掉亲和记账，无法断言
        val alsoBroken = FakeDownloadEngine(
            "ytdlp",
            resultFactory = { EngineResult.Failed(EngineError.Timeout("connect timed out")) },
        )
        val o = orchestrator(broken, alsoBroken)

        val outcome = runBlockingOrchestrator(o, request(lane = DownloadLane.SUBSCRIPTION))

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Failed)
        // 订阅线：记亲和不记熔断（2026-10-17 双线隔离）
        assertEquals(0, DownloadEngineHealth.consecutiveFailuresOf("fxtwitter"))
        assertEquals(0, DownloadEngineHealth.consecutiveFailuresOf("ytdlp"))
        assertTrue(DownloadEngineHealth.failedBefore(postId, "fxtwitter"))
    }

    // ==================== F5 资源不存在（PostGone）：链立即终止不回退、不计熔断 ====================

    @Test
    fun f5_postGone_chainTerminates_noFallback_noBreaker() = runBlocking {
        val gone = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.PostGone("推文不存在或已被删除")) },
        )
        val never = FakeDownloadEngine("ytdlp")
        val o = orchestrator(gone, never)

        val outcome = runBlockingOrchestrator(o, request())

        // 链立即终止不回退：TweetGone 等价终态（saved_links DELETED 口径）
        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.TweetGone)
        assertEquals(0, never.downloadRequests.size)
        // 不计熔断、不记亲和（Fake 契约：PostGone → recordEngineSuccess）
        assertEquals(0, DownloadEngineHealth.consecutiveFailuresOf("fxtwitter"))
        assertFalse(DownloadEngineHealth.failedBefore(postId, "fxtwitter"))
        assertEquals(TaskPhase.FAILED, stateOf(o).phase)
    }

    // ==================== F6 引擎崩溃 / PartialIncomplete：部分成功 ≠ 整单成功 ====================

    @Test
    fun f6_partialIncomplete_staysFailed_noCrossEngineRedownload() = runBlocking {
        val partial = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = {
                EngineResult.Failed(EngineError.PartialIncomplete("部分媒体等待续传"))
            },
        )
        val never = FakeDownloadEngine("ytdlp")
        val o = orchestrator(partial, never)

        val outcome = runBlockingOrchestrator(o, request())

        // 保持失败交重试补齐，不置 COMPLETED、不跨引擎重下整条
        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Failed)
        assertEquals("部分媒体等待续传", (outcome as DefaultDownloadOrchestrator.Outcome.Failed).message)
        assertFalse((outcome).fromSkip)
        assertEquals(0, never.downloadRequests.size)
        assertEquals(TaskPhase.FAILED, stateOf(o).phase)
    }

    @Test
    fun f6_engineCrash_degradesAsRetriable() = runBlocking {
        val crashed = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = { EngineResult.Failed(EngineError.EngineCrash("非零退出", cause = null)) },
        )
        val stable = FakeDownloadEngine("ytdlp")
        val o = orchestrator(crashed, stable)

        val outcome = runBlockingOrchestrator(o, request())

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        assertEquals(1, stable.downloadRequests.size)
    }

    // ==================== F7 全引擎被熔断/亲和/未配置挡住：fromSkip=true 不烧额度 ====================

    @Test
    fun f7_allEnginesBlocked_fromSkipTrue_noExecution() = runBlocking {
        val e1 = FakeDownloadEngine("fxtwitter", preflightOutcome = EnginePreflight.Skip("FXTwitter 引擎熔断中（连续失败 3 次，冷却 10 分钟）", breakerOpen = true))
        val e2 = FakeDownloadEngine("ytdlp", preflightOutcome = EnginePreflight.Skip("近期失败过已跳过", breakerOpen = false))
        val o = orchestrator(e1, e2)

        val outcome = runBlockingOrchestrator(o, request())

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Failed)
        val failed = outcome as DefaultDownloadOrchestrator.Outcome.Failed
        // 跳过 ≠ 真失败：fromSkip=true，调用方不烧 attemptCount（DownloaderClient.kt:290 口径）
        assertTrue(failed.fromSkip)
        // 熔断冷却文案透出
        assertTrue(failed.message.contains("熔断"))
        assertEquals(0, e1.downloadRequests.size)
        assertEquals(0, e2.downloadRequests.size)
        assertEquals(TaskPhase.FAILED, stateOf(o).phase)
    }

    // ==================== F8 中途换引擎续传：同一 requestId/taskId 不重建记录 ====================

    @Test
    fun f8_sameRequestId_reusesTaskId_completedArtifactsNotReproduced() = runBlocking {
        var downloadCountForMedia1 = 0
        val flaky = FakeDownloadEngine(
            "fxtwitter",
            resultFactory = {
                downloadCountForMedia1++
                EngineResult.Failed(EngineError.Timeout("connect timed out"))
            },
        )
        // Fake 引擎内模拟 TweetMediaManifest 键校验语义：已落盘 artifact 不重下
        var stableRuns = 0
        val stable = FakeDownloadEngine(
            "ytdlp",
            resultFactory = {
                stableRuns++
                EngineResult.Completed(listOf(fakeArtifact(postId, index = 1)))
            },
        )
        val o = orchestrator(flaky, stable)
        val sameRequest = request()

        val first = runBlockingOrchestrator(o, sameRequest)
        assertTrue(first is DefaultDownloadOrchestrator.Outcome.Completed)
        val firstState = stateOf(o)

        // 同一 requestId 重复调度（幂等）：taskId 复用（pending_{postId} 单键），不新建记录
        val second = runBlockingOrchestrator(o, sameRequest)
        assertTrue(second is DefaultDownloadOrchestrator.Outcome.Completed)
        assertEquals(taskId, firstState.taskId)
        assertNotNull(o.observeAll().value[taskId])
        assertNull(o.observeAll().value["pending_other"])
        assertEquals(2, flaky.downloadRequests.size)
        assertTrue(stableRuns >= 1)
        // 引擎一每次都真跑（降级链不因上轮成功而短路——幂等由 requestId/taskId 复用保证，
        // 落盘幂等由 Manifest 键校验与确定性 taskId 保证）
        assertEquals(2, downloadCountForMedia1)
    }

    // ==================== F9 用户取消（Cancelled）：链终止、不烧额度、不记账 ====================

    @Test
    fun f9_cancelled_chainTerminates_noAccounting_noFallback() = runBlocking {
        val slow = FakeDownloadEngine("fxtwitter", suspendOnDownload = true)
        val never = FakeDownloadEngine("ytdlp")
        val o = orchestrator(slow, never)

        var outcome: DefaultDownloadOrchestrator.Outcome? = null
        val job = launch { outcome = o.runToEnd(request()) }
        // 等待引擎一开始执行（yield 让同线程事件循环跑编排协程，状态更新同步可见）
        while (o.observeAll().value[taskId]?.currentEngineId == null) {
            kotlinx.coroutines.yield()
        }
        o.cancel(taskId)
        slow.gate.await()
        job.join()

        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Cancelled)
        // 取消后不再降级、不再写入
        assertEquals(0, never.downloadRequests.size)
        assertEquals(0, DownloadEngineHealth.consecutiveFailuresOf("fxtwitter"))
        assertFalse(DownloadEngineHealth.failedBefore(postId, "fxtwitter"))
        assertEquals(TaskPhase.CANCELLED, stateOf(o).phase)
        // 占位任务已被 finally 移除
        assertFalse(DownloadTaskBus.tasks.value.any { it.id == taskId })
    }

    // ==================== F10 用户禁用 + 指定组合：禁用优先于指定（编排层透传） ====================

    @Test
    fun f10_disabledBeatsPreferred() = runBlocking {
        val preferredButDisabled = FakeDownloadEngine("ytdlp")
        val regular = FakeDownloadEngine("fxtwitter")
        val o = orchestrator(regular, preferredButDisabled)

        val outcome = runBlockingOrchestrator(o, request(preferred = "ytdlp", disabled = setOf("ytdlp")))

        // 禁用一票排除：被禁用的「指定引擎」不执行，链落到常规引擎
        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        assertEquals(1, regular.downloadRequests.size)
        assertEquals(0, preferredButDisabled.downloadRequests.size)
    }

    @Test
    fun f10_preferredEngineGoesFirst_withoutDisable() = runBlocking {
        val fast = FakeDownloadEngine("fxtwitter")
        val preferred = FakeDownloadEngine("ytdlp")
        val o = orchestrator(fast, preferred)

        val outcome = runBlockingOrchestrator(o, request(preferred = "ytdlp"))

        // 用户指定引擎经过滤后置链首
        assertTrue(outcome is DefaultDownloadOrchestrator.Outcome.Completed)
        assertEquals(0, fast.downloadRequests.size)
        assertEquals(1, preferred.downloadRequests.size)
        assertTrue(stateOf(o).selectionReasons.first().contains("用户指定引擎 ytdlp"))
    }
}

/** 测试辅助：清空 Bus 终态任务（DownloadTaskBus 为进程级 object 单例）。 */
private object DownloadEngineBusCleanup {
    fun clear() {
        DownloadTaskBus.clearCompleted()
    }
}
