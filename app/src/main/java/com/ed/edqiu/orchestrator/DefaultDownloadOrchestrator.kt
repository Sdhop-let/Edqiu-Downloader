package com.ed.edqiu.orchestrator

import com.ed.edqiu.data.model.DownloadStatus
import com.ed.edqiu.data.model.DownloadTask
import com.ed.edqiu.data.repository.DownloadCancellation
import com.ed.edqiu.data.repository.DownloadTaskBus
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.orchestrator.adapters.EngineHealthSnapshotAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 下载编排中心默认实现（设计文档 PHASE2_ORCHESTRATOR_DESIGN §5 步骤⑥——**唯一切换点**）。
 *
 * ## 链序决策（行为保真，评审重点）
 *
 * [EngineSelection] 完整参与：用户禁用一票排除、用户指定引擎经能力/健康过滤后置链首、
 * 逐因子理由（selectionReasons）写入 [OrchestratorState] 供诊断 UI。
 * 但**健康中性期（recentSuccessRate=null 无统计源）不采用其画质/Range/限流排序结果做链序**：
 * 排序因子会把 ytdlp（2160p/muxing）提到链首，产生「先走慢引擎」的可见行为漂移，
 * 违反波 2 零行为差异铁律。故执行链序 = 平台兼容序（X: fxtwitter→ytdlp→thirdparty；
 * BLUESKY: bsky 独立单引擎，对应旧 launchEngines:129 / blueskyDownload:306 固定次序），
 * 每引擎执行前经 preflight（熔断/亲和/未配置判定与 DownloadEngineHealth 同源）。
 * 待 DownloadEngineHealth 补成功统计后可在本单点切换为 EngineSelection 全排序（风险 3 缓解预留）。
 *
 * ## 失败消息聚合（与旧 launchEngines:264-269 逐字对齐）
 *
 * fxtwitter 段 = 「内部下载失败（{msg}）」、ytdlp 段 = 「；yt-dlp 回退失败（{msg}）」、
 * thirdparty 段 = 「；{msg}」；bsky 单引擎链 = 裸消息。全链被挡（熔断/亲和/未配置）时
 * fromSkip=true（「跳过 ≠ 真失败」，旧 :290 口径，不烧重试额度）。
 *
 * ## 自救热修（设计 §6 风险 8：调用点收敛单处）
 *
 * X 链尾、任一引擎真跑过且 [DownloadEngineHealth.shouldAttemptSelfHeal] 命中时调用
 * 注入的 [selfHeal]（16KB 页设备跳过条件在装配处 lambda 内保留，旧 :277-287 口径）。
 *
 * ## 回滚方式
 *
 * revert 步骤⑥提交即恢复旧 launchEngines（本类与前 5 步 Adapter 完全解耦：
 * Adapter 仅被本类与测试消费）。
 */
class DefaultDownloadOrchestrator(
    override val engines: List<DownloadEngine>,
    override val resolvers: List<PlatformResolver>,
    /** 异步入口（enqueue/retry）执行作用域；null 时这两个入口不可用（门面 runToEnd 不依赖）。 */
    private val scope: CoroutineScope? = null,
    /** 自救热修 lambda（X 链尾调用；装配处实现 16KB 页设备跳过 + updateYoutubeDL + clearAll）。 */
    private val selfHeal: (suspend () -> Unit)? = null,
    /** 引擎认证态查询（requiresAuth 引擎消费；null=未知按可用，EngineSelection 语义）。 */
    private val authValidOf: (engineId: String) -> Boolean? = { null },
) : DownloadOrchestrator {

    /** 编排终局（门面 DownloaderClient 映射回 LaunchResult 四分支，语义逐一对应）。 */
    sealed interface Outcome {
        data class Completed(val artifacts: List<DownloadedArtifact>) : Outcome

        /** 推文已不存在：永久失败（映射 LaunchResult.TweetGone，saved_links DELETED 口径）。 */
        data object TweetGone : Outcome

        /** 用户取消（映射 LaunchResult.Cancelled：不烧额度、不记熔断/亲和）。 */
        data object Cancelled : Outcome

        data class Failed(val message: String, val fromSkip: Boolean) : Outcome
    }

    private val statesMutable = MutableStateFlow<Map<String, OrchestratorState>>(emptyMap())
    private val requests = ConcurrentHashMap<String, DownloadRequest>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val cancelledTaskIds = ConcurrentHashMap.newKeySet<String>()
    private val pausedTaskIds = ConcurrentHashMap.newKeySet<String>()
    /** 阶段轨迹（诊断 UI + Fake 回归 F1 断言用）。 */
    private val phaseHistories = ConcurrentHashMap<String, List<TaskPhase>>()

    override fun observeAll(): StateFlow<Map<String, OrchestratorState>> = statesMutable.asStateFlow()

    override fun observeTask(taskId: String): Flow<OrchestratorState?> =
        statesMutable.map { it[taskId] }

    /** 单任务阶段轨迹（诊断 UI 可选消费）。 */
    fun phaseHistory(taskId: String): List<TaskPhase> = phaseHistories[taskId] ?: emptyList()

    // ==================== 异步入口（诊断/未来队列消费；门面走 runToEnd） ====================

    override fun enqueue(request: DownloadRequest): OrchestratorState {
        val taskId = TaskIdScheme.pending(request.input.postId)
        val initial = initState(request, taskId)
        scope?.launch { runToEnd(request) }
        return initial
    }

    override fun pause(taskId: String) {
        pausedTaskIds += taskId
        setPhase(taskId, TaskPhase.PAUSED)
    }

    override fun resume(taskId: String) {
        pausedTaskIds -= taskId
        setPhase(taskId, TaskPhase.DOWNLOADING)
    }

    override fun cancel(taskId: String) {
        val state = statesMutable.value[taskId] ?: return
        val postId = state.postId
        cancelledTaskIds += taskId
        // 任务级 + session_{postId} 推文级双信号（DownloadCancellation.cancel 既有语义）；
        // 当前引擎可注册进程级取消（ytdlp → ytdlp_{postId}，YoutubeDLService.cancelDownload:203）
        DownloadCancellation.cancel(taskId)
        DownloadCancellation.cancel("session_$postId")
        statesMutable.value[taskId]?.currentEngineId?.let { engineId ->
            engines.firstOrNull { it.id == engineId }?.cancel(postId)
        }
        setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
    }

    override fun retry(taskId: String) {
        val request = requests[taskId] ?: return
        // 手动重试口径：清该帖引擎亲和记忆，不重置全局熔断（10 分钟自愈，接口 KDoc 口径）
        DownloadEngineHealth.clearTweetFailures(request.input.postId)
        cancelledTaskIds -= taskId
        scope?.launch { runToEnd(request) }
    }

    // ==================== 同步编排主体（步骤⑥切换点） ====================

    /**
     * 同步跑完整编排链（门面 DownloaderClient.launch 调用；SavedLinkRepository 持有
     * per-tweet mutex，本层 per-requestId 去重锁为第二道防线——同一 URL 并发入队时串行）。
     */
    suspend fun runToEnd(request: DownloadRequest): Outcome {
        val lock = locks.getOrPut(request.requestId) { Mutex() }
        return lock.withLock { runChain(request) }
    }

    private suspend fun runChain(request: DownloadRequest): Outcome {
        val input = request.input
        val postId = input.postId
        val manual = request.options.countTowardBreaker
        val taskId = TaskIdScheme.pending(postId)
        requests[taskId] = request
        cancelledTaskIds -= taskId
        initState(request, taskId)

        val health = DownloadEngineHealth
        // 旧 launchTweet:101 / blueskyDownload:313 起点语义（回滚=revert 步骤⑥）：
        // 手动线明确授权重探——先清该帖亲和记忆；
        // 全引擎被挡时亲和无路由价值——自动解除拉黑（2026-11-11 断网死锁修复口径）
        if (manual) health.clearTweetFailures(postId)
        if (health.allEnginesBlockedForTweet(postId)) health.clearTweetFailures(postId)

        // 引擎链启动期占位：X 链在进入引擎循环前建占位（旧 launchTweet:108「下载无反馈」修复）；
        // bsky 通道在被跳过时不建占位（旧 blueskyDownload:317-331 次序）→ 懒建
        val pendingUpfront = input.platform == Platform.X
        if (pendingUpfront) addPendingTask(input, taskId)

        try {
            // ---------- SELECTING：EngineSelection（禁用/指定/健康排除 + 可解释理由） ----------
            setPhase(taskId, TaskPhase.SELECTING)
            val candidates = engines.map { engine ->
                EngineSelection.Candidate(
                    engineId = engine.id,
                    capabilities = engine.capabilities,
                    health = EngineHealthSnapshotAdapter.snapshot(engine.id, postId),
                    authValid = authValidOf(engine.id),
                )
            }
            val selection = EngineSelection.selectEngine(
                input, candidates, request.preferredEngineId, request.disabledEngineIds,
            )
            val selectionReasons = when (selection) {
                is EngineSelection.Outcome.Selected -> selection.reasons
                is EngineSelection.Outcome.NoEngineAvailable -> selection.reasons
            }
            updateState(taskId) { it.copy(selectionReasons = selectionReasons) }

            var chain = buildChain(input.platform, request.disabledEngineIds, request.preferredEngineId, selection)
            if (chain.isEmpty()) {
                // 全部被用户禁用/平台无引擎（IG 占位语义由门面先行处理，不进本路径）
                val message = selectionReasons.joinToString("；").ifBlank { "无可用下载引擎" }
                setStateTerminal(taskId, TaskPhase.FAILED, message)
                return Outcome.Failed(message, fromSkip = true)
            }

            // ---------- RESOLVING：独立解析（融合型平台跳过——见 PlatformResolver.fusedResolution） ----------
            var effectiveRequest = request
            val resolver = resolvers.firstOrNull { it.platform == input.platform }
            if (request.resolved == null && resolver != null && !resolver.fusedResolution) {
                setPhase(taskId, TaskPhase.RESOLVING)
                val resolved = try {
                    resolver.resolve(input, request.options)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
                    return Outcome.Cancelled
                } catch (error: Exception) {
                    val error0 = mapResolveError(error)
                    if (error0 is EngineError.PostGone) {
                        setStateTerminal(taskId, TaskPhase.FAILED, error0.detail ?: "帖子不存在")
                        return Outcome.TweetGone
                    }
                    val message = "解析失败：${error0.detail ?: "未知错误"}"
                    setStateTerminal(taskId, TaskPhase.FAILED, message)
                    return Outcome.Failed(message, fromSkip = false)
                }
                effectiveRequest = request.copy(resolved = resolved)
                // 解析产物修正媒体类型预期（引擎选择媒体过滤更准；空集保持平台匹配）
                if (resolved.medias.isNotEmpty()) {
                    effectiveRequest = effectiveRequest.copy(
                        input = effectiveRequest.input.copy(
                            expectedMediaKinds = resolved.medias.map { it.kind }.toSet(),
                        ),
                    )
                    val reselection = EngineSelection.selectEngine(
                        effectiveRequest.input, candidates,
                        request.preferredEngineId, request.disabledEngineIds,
                    )
                    chain = buildChain(
                        input.platform, request.disabledEngineIds, request.preferredEngineId, reselection,
                    )
                }
            }

            // ---------- 引擎循环（降级规则：仅可换引擎错误降级；消息聚合与旧链逐字对齐） ----------
            var anyExecuted = false
            var retryCount = 0
            var lastTriedEngineId: String? = null
            val pieces = mutableListOf<String>()

            for ((index, engine) in chain.withIndex()) {
                if (cancelledTaskIds.contains(taskId)) {
                    setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
                    return Outcome.Cancelled
                }
                while (pausedTaskIds.contains(taskId)) {
                    kotlinx.coroutines.delay(200)
                    if (cancelledTaskIds.contains(taskId)) {
                        setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
                        return Outcome.Cancelled
                    }
                }

                val snapshot = EngineHealthSnapshotAdapter.snapshot(engine.id, postId)
                val preflight = engine.preflight(effectiveRequest, snapshot)
                if (preflight !is EnginePreflight.Ready) {
                    // 跳过/被挡不是失败：记聚合片段 + 降级事件（Skip 语义见 EnginePreflight KDoc）
                    val reason = when (preflight) {
                        is EnginePreflight.Skip -> preflight.reason
                        is EnginePreflight.Blocked -> preflight.reasons.firstOrNull().orEmpty()
                        else -> ""
                    }
                    pieces += pieceFor(engine.id, reason)
                    updateState(taskId) {
                        it.copy(degradationHistory = it.degradationHistory + DegradationEvent(
                            fromEngineId = lastTriedEngineId, toEngineId = engine.id,
                            error = EngineError.Unknown(detail = reason.takeIf { r -> r.isNotBlank() } ?: "引擎被跳过"),
                            atMs = System.currentTimeMillis(),
                        ))
                    }
                    continue
                }
                // bsky 等懒建占位通道：preflight 通过后才建（旧 blueskyDownload:317-331 次序——
                // 被熔断/亲和跳过时不建占位任务）
                if (!pendingUpfront) addPendingTask(input, taskId)

                anyExecuted = true
                lastTriedEngineId = engine.id
                // 任务书 4.1：每次迁移记录——DOWNLOADING 须走 setPhase 进 phaseHistories
                //（此前用 updateState 只改 state 不进历史，F1 Fake 回归抓出）。
                setPhase(taskId, TaskPhase.DOWNLOADING)
                updateState(taskId) { it.copy(currentEngineId = engine.id) }

                val result = engine.download(effectiveRequest, OrchestratorSink(taskId, engine.id))
                when (result) {
                    is EngineResult.Completed -> {
                        setStateTerminal(taskId, TaskPhase.COMPLETED, null)
                        return Outcome.Completed(result.artifacts)
                    }
                    is EngineResult.Cancelled -> {
                        setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
                        return Outcome.Cancelled
                    }
                    is EngineResult.Failed -> {
                        val error = result.error
                        when {
                            // 确定性知识：链立即终止不回退、不计熔断（记账在引擎内已完成）
                            error is EngineError.PostGone -> {
                                setStateTerminal(taskId, TaskPhase.FAILED, error.detail ?: "推文不存在")
                                return Outcome.TweetGone
                            }
                            // 帖子存在但没有可下载媒体：确定性知识，终止
                            error is EngineError.NoMedia -> {
                                setStateTerminal(taskId, TaskPhase.FAILED, error.detail ?: "没有可下载媒体")
                                return Outcome.Failed(error.detail ?: "没有可下载媒体", fromSkip = false)
                            }
                            error is EngineError.Cancelled -> {
                                setStateTerminal(taskId, TaskPhase.CANCELLED, EngineError.Cancelled.detail)
                                return Outcome.Cancelled
                            }
                            // 部分媒体等待续传：重试仅补缺项，禁止跨引擎重下整条（引擎一 Partial 语义，
                            // 旧 :177-181 早退裸文案；链中后段引擎保持聚合片段——旧 thirdparty P2 口径）
                            error is EngineError.PartialIncomplete -> {
                                val message = if (index == 0) {
                                    (error.detail ?: "部分媒体等待续传")
                                } else {
                                    pieces += pieceFor(engine.id, error.detail.orEmpty())
                                    aggregatePieces(pieces, selectionReasons)
                                }
                                setStateTerminal(taskId, TaskPhase.FAILED, message)
                                return Outcome.Failed(message, fromSkip = false)
                            }
                            // 可换引擎错误：降级（重试额度语义在调用方 DownloadRetryPolicy，
                            // fromSkip 不烧；此处 retryCount 只做编排观测）
                            else -> {
                                retryCount++
                                pieces += pieceFor(engine.id, error.detail.orEmpty())
                                updateState(taskId) {
                                    it.copy(
                                        retryCount = retryCount,
                                        errorMessage = error.detail,
                                        degradationHistory = it.degradationHistory + DegradationEvent(
                                            fromEngineId = engine.id,
                                            toEngineId = chain.getOrNull(index + 1)?.id,
                                            error = error,
                                            atMs = System.currentTimeMillis(),
                                        ),
                                    )
                                }
                                // 降级前清理临时文件保证幂等（保留 Range 续传分片——.p<i> 段是
                                // 引擎一断点续传资产，清理会破坏续传行为；仅清 sidecar tmp 残留）
                                cleanupTempResidue(postId)
                            }
                        }
                    }
                    is EngineResult.Partial -> {
                        // Partial 保持失败交重试补齐，不置 COMPLETED（部分成功 ≠ 整单成功）
                        retryCount++
                        pieces += pieceFor(engine.id, result.error.detail.orEmpty())
                        updateState(taskId) {
                            it.copy(
                                retryCount = retryCount,
                                errorMessage = result.error.detail,
                                degradationHistory = it.degradationHistory + DegradationEvent(
                                    fromEngineId = engine.id,
                                    toEngineId = chain.getOrNull(index + 1)?.id,
                                    error = result.error,
                                    atMs = System.currentTimeMillis(),
                                ),
                            )
                        }
                        cleanupTempResidue(postId)
                    }
                }
            }

            // ---------- 链尾：自救热修（单处收敛，条件与旧 :277-287 逐条对齐） ----------
            if (input.platform == Platform.X && anyExecuted && DownloadEngineHealth.shouldAttemptSelfHeal()) {
                selfHeal?.invoke()
            }

            // fromSkip = 本轮没有任何引擎真正执行（全被熔断/亲和/未配置挡住）——不烧重试额度
            val message = aggregatePieces(pieces, selectionReasons)
            setStateTerminal(taskId, TaskPhase.FAILED, message)
            return Outcome.Failed(message, fromSkip = !anyExecuted)
        } finally {
            DownloadTaskBus.remove(taskId)
        }
    }

    // ==================== 链构造与消息聚合 ====================

    /**
     * 执行链 = 平台兼容序（见类 KDoc「链序决策」），用户禁用一票排除，
     * 用户指定引擎经 EngineSelection 过滤通过后置链首。
     */
    private fun buildChain(
        platform: Platform,
        disabledEngineIds: Set<String>,
        preferredEngineId: String?,
        selection: EngineSelection.Outcome,
    ): List<DownloadEngine> {
        val byId = engines.associateBy { it.id }
        val legacyIds = when (platform) {
            Platform.X -> listOf(
                DownloadEngineHealth.ENGINE_FXTWITTER,
                DownloadEngineHealth.ENGINE_YTDLP,
                DownloadEngineHealth.ENGINE_THIRD_PARTY,
            )
            Platform.BLUESKY -> listOf(DownloadEngineHealth.ENGINE_BSKY)
            Platform.INSTAGRAM, Platform.UNKNOWN -> emptyList()
        }
        val legacy = legacyIds.mapNotNull { byId[it] }
        // 前向兼容：兼容序之外、能力覆盖该平台的引擎按注册序追加
        val rest = engines.filter { it !in legacy && platform in it.capabilities.platforms }
        var chain = (legacy + rest).filter { it.id !in disabledEngineIds }
        val selected = selection as? EngineSelection.Outcome.Selected
        if (preferredEngineId != null && selected?.engineId == preferredEngineId) {
            val preferred = chain.firstOrNull { it.id == preferredEngineId }
            if (preferred != null) {
                chain = listOf(preferred) + (chain - preferred)
            }
        }
        return chain
    }

    /** 失败消息聚合片段（引擎身份 → 旧 launchEngines:264-269 文案格式，逐字对齐）。 */
    private fun pieceFor(engineId: String, message: String): String = when (engineId) {
        DownloadEngineHealth.ENGINE_FXTWITTER -> "内部下载失败（${message.ifBlank { "内部下载失败" }}）"
        DownloadEngineHealth.ENGINE_YTDLP -> if (message.isBlank()) "" else "；yt-dlp 回退失败（$message）"
        else -> if (message.isBlank()) "" else "；$message"
    }

    /** 聚合终文案：片段顺序拼接；全空退选择理由；仍空退通用文案。 */
    private fun aggregatePieces(pieces: List<String>, selectionReasons: List<String>): String {
        val joined = pieces.filter { it.isNotBlank() }.joinToString("")
        return when {
            joined.isNotBlank() -> joined
            selectionReasons.isNotEmpty() -> selectionReasons.joinToString("；")
            else -> "下载失败"
        }
    }

    /** 解析异常 → 封闭分类（PostGone/Cancelled 在 runChain 内特判，其余退可降级 Unknown）。 */
    private fun mapResolveError(error: Exception): EngineError = when (error) {
        is com.ed.edqiu.downloader.BlueskyPostResolver.PostNotFoundException ->
            EngineError.PostGone(detail = error.message)
        is com.ed.edqiu.downloader.TweetGoneException ->
            EngineError.PostGone(detail = error.message)
        else -> EngineError.Unknown(detail = error.message, cause = error)
    }

    // ==================== Bus 占位与状态 ====================

    /** 「准备下载」占位任务（旧 launchTweet:109-121 / blueskyDownload:332-344 字段逐字一致）。 */
    private fun addPendingTask(input: MediaInput, taskId: String) {
        DownloadTaskBus.add(
            DownloadTask(
                id = taskId,
                url = input.normalizedUrl ?: input.rawUrl,
                title = "准备下载",
                thumbnail = "",
                uploader = input.authorHandle ?: "unknown",
                formatId = "pending",
                quality = "",
                ext = "",
                status = DownloadStatus.DOWNLOADING
            )
        )
    }

    private fun initState(request: DownloadRequest, taskId: String): OrchestratorState {
        val state = OrchestratorState(
            taskId = taskId,
            requestId = request.requestId,
            platform = request.input.platform,
            postId = request.input.postId,
            lane = request.options.lane,
            phase = TaskPhase.PENDING,
        )
        statesMutable.update { it + (taskId to state) }
        phaseHistories[taskId] = listOf(TaskPhase.PENDING)
        return state
    }

    private fun setPhase(taskId: String, phase: TaskPhase) {
        updateState(taskId) { it.copy(phase = phase) }
        phaseHistories.merge(taskId, listOf(phase)) { old, add -> old + add }
    }

    private fun setStateTerminal(taskId: String, phase: TaskPhase, errorMessage: String?) {
        updateState(taskId) {
            it.copy(
                phase = phase,
                errorMessage = errorMessage,
                completedAt = System.currentTimeMillis(),
            )
        }
        phaseHistories.merge(taskId, listOf(phase)) { old, add -> old + add }
    }

    private fun updateState(taskId: String, transform: (OrchestratorState) -> OrchestratorState) {
        statesMutable.update { tasks -> tasks[taskId]?.let { tasks + (taskId to transform(it)) } ?: tasks }
    }

    /**
     * 降级前幂等清理（任务书「降级前清理临时文件」）：只清 sidecar tmp 残留；
     * **刻意保留**引擎一 Range 续传分片（.p<i> 段）——清理它们会破坏断点续传行为
     * （行为保真铁律；落盘幂等本身由 TweetMediaManifest 键校验与确定性 taskId 保证）。
     */
    private fun cleanupTempResidue(postId: String) {
        // tmp 文件由 writeSidecar 原子写失败路径自行删除（InternalMediaDownloader/YtdlpEngine），
        // 编排层无固定 tmp 目录可枚举，当前为空实现占位——后续若引入共享 tmp 目录，在此收敛。
    }

    /** 引擎→编排层单向回调（Sink 实现：进度/阶段转发 OrchestratorState，供诊断 UI 观测）。 */
    private inner class OrchestratorSink(
        private val taskId: String,
        private val engineId: String,
    ) : DownloadSink {
        override fun onPhase(phase: TaskPhase) {
            setPhase(taskId, phase)
        }

        override fun onProgress(progress: Float, etaSeconds: Long) {
            updateState(taskId) {
                it.copy(progress = progress, etaSeconds = etaSeconds, currentEngineId = engineId)
            }
        }

        override fun onCompleted(artifacts: List<DownloadedArtifact>) {
            updateState(taskId) { it.copy(progress = 100f) }
        }

        override fun onFailed(error: EngineError, fromSkip: Boolean) {
            updateState(taskId) { it.copy(errorMessage = error.detail) }
        }

        override fun onCancelled() {
            updateState(taskId) { it.copy(phase = TaskPhase.CANCELLED) }
        }
    }
}
