package com.ed.edqiu.ui.screens.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.log.LogRedactor
import com.ed.edqiu.orchestrator.DownloadLane
import com.ed.edqiu.orchestrator.DownloadOrchestrator
import com.ed.edqiu.orchestrator.EngineError
import com.ed.edqiu.orchestrator.MediaKind
import com.ed.edqiu.orchestrator.OrchestratorState
import com.ed.edqiu.orchestrator.Platform
import com.ed.edqiu.orchestrator.RateLimitRisk
import com.ed.edqiu.orchestrator.TaskPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 下载诊断页 UI 状态（任务书 5.5 下载监控中心）。
 *
 * 数据源契约：
 * - 任务数据 = DownloadOrchestrator.observeAll()（波 1 接口，实装归 impl-orchestrator）；
 * - 引擎健康 = DownloadEngineHealth 内存单例只读快照（无 Flow 源，VM 3s 轮询刷新）；
 * - **不编造数据**：编排器未上报的字段（字节进度/实时速度/成功率/最近检查时间）
 *   一律显示「等待数据 / 暂无」，由 UI 层如实呈现。
 */
data class DiagnosticsUiState(
    /** 编排器是否已接线（false = AppContainer 装配未完成，页面显示「数据源未接线」提示）。 */
    val wired: Boolean,
    val tasks: List<TaskDiagnostics> = emptyList(),
    val engines: List<EngineDiagnostics> = emptyList(),
)

/** 单任务诊断数据（编排器原始观测态 + 脱敏摘要）。 */
data class TaskDiagnostics(
    val taskId: String,
    val phase: TaskPhase,
    val platformLabel: String,
    val postId: String,
    /** 数据源摘要：平台 + 帖子 id，**不含完整 URL**；任何外串先过 LogRedactor。 */
    val dataSourceSummary: String,
    val laneLabel: String,
    val currentEngineId: String?,
    /** 0f..1f；编排器未上报细分字节时 UI 只展示百分比。 */
    val progress: Float,
    val etaSeconds: Long,
    val retryCount: Int,
    /** 降级历史（引擎切换链，每条已脱敏）。 */
    val degradationChain: List<String>,
    val errorMessage: String?,
)

/** 单引擎诊断卡数据（DownloadEngineHealth 只读快照 + 静态能力标签）。 */
data class EngineDiagnostics(
    val engineId: String,
    val displayName: String,
    /** isEngineAvailable 口径（冷却期内 = false）。 */
    val available: Boolean,
    /** engineBreakerNote（未熔断 = null）。 */
    val breakerNote: String?,
    /** 近期成功率；暂无统计源恒为 null → UI 显示「暂无」。 */
    val recentSuccessRate: Double?,
    /** 引擎级最近错误；暂无读取口恒为 null → UI 显示「暂无」。 */
    val lastError: String?,
    val platformLabels: List<String>,
    val mediaKindLabels: List<String>,
    val requiresAuth: Boolean,
    val supportsMuxing: Boolean,
    val supportsRangeResumption: Boolean,
    val rateLimitRiskLabel: String,
)

// ================= 展示口径（VM 报告与 UI 共用，避免两处文案漂移） =================

fun taskPhaseLabel(phase: TaskPhase): String = when (phase) {
    TaskPhase.PENDING -> "等待中"
    TaskPhase.RESOLVING -> "解析中"
    TaskPhase.SELECTING -> "选择引擎"
    TaskPhase.DOWNLOADING -> "下载中"
    TaskPhase.COMPLETED -> "已完成"
    TaskPhase.FAILED -> "失败"
    TaskPhase.CANCELLED -> "已取消"
    TaskPhase.PAUSED -> "已暂停"
    TaskPhase.RETRY_WAITING -> "重试等待"
}

fun platformLabel(platform: Platform): String = when (platform) {
    Platform.X -> "X（Twitter）"
    Platform.BLUESKY -> "Bluesky"
    Platform.INSTAGRAM -> "Instagram"
    Platform.UNKNOWN -> "未知平台"
}

fun laneLabel(lane: DownloadLane): String = when (lane) {
    DownloadLane.USER -> "用户下载"
    DownloadLane.SUBSCRIPTION -> "订阅自动"
}

fun engineDisplayName(engineId: String?): String = when (engineId) {
    null -> "未选定"
    "fxtwitter" -> "FXTwitter 直连"
    "ytdlp" -> "yt-dlp"
    "thirdparty" -> "第三方 API"
    "bsky" -> "Bluesky 通道"
    else -> engineId
}

fun errorCategoryLabel(error: EngineError): String = when (error) {
    is EngineError.PostGone -> "帖子不存在"
    is EngineError.PartialIncomplete -> "部分媒体缺失"
    EngineError.Cancelled -> "已取消"
    is EngineError.AuthFailed -> "认证失效"
    is EngineError.RateLimited -> "限流"
    is EngineError.Timeout -> "超时"
    is EngineError.Network -> "网络错误"
    is EngineError.NoMedia -> "无可下载媒体"
    is EngineError.IntegrityFailed -> "完整性校验失败"
    is EngineError.EngineCrash -> "引擎崩溃"
    is EngineError.Unknown -> "未知错误"
}

/** 是否仍在推进中（排在前排展示）。 */
fun TaskPhase.isActivePhase(): Boolean = this in setOf(
    TaskPhase.PENDING, TaskPhase.RESOLVING, TaskPhase.SELECTING,
    TaskPhase.DOWNLOADING, TaskPhase.PAUSED, TaskPhase.RETRY_WAITING,
)

class DiagnosticsViewModel(
    private val orchestrator: DownloadOrchestrator?,
) : ViewModel() {

    /** DownloadEngineHealth 无 Flow 源（内存单例），用 3s 心跳驱动健康快照重组。 */
    private val healthTick = MutableStateFlow(0L)

    private val tasksSource: Flow<Map<String, OrchestratorState>> =
        orchestrator?.observeAll() ?: MutableStateFlow(emptyMap())

    val uiState: StateFlow<DiagnosticsUiState> =
        combine(tasksSource, healthTick) { tasks, _ -> buildUiState(tasks) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = DiagnosticsUiState(wired = orchestrator != null),
            )

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(3_000)
                healthTick.value = System.currentTimeMillis()
            }
        }
    }

    // ---- 任务操作（透传 DownloadOrchestrator；未接线时静默空操作） ----

    fun pause(taskId: String) { orchestrator?.pause(taskId) }

    fun resume(taskId: String) { orchestrator?.resume(taskId) }

    fun cancel(taskId: String) { orchestrator?.cancel(taskId) }

    /** 手动重试（编排器清该帖引擎亲和记忆，不重置全局熔断）。 */
    fun retry(taskId: String) { orchestrator?.retry(taskId) }

    /**
     * 汇总当前任务与引擎状态为诊断报告文本。
     * **先经 LogRedactor.redact() 再返回**——调用方拿到的字符串已脱敏，
     * 可直接入剪贴板（不落日志、不存文件）。
     */
    fun buildDiagnosticReport(): String {
        val state = uiState.value
        val sb = StringBuilder()
        sb.appendLine("== Edqiu 下载诊断 ==")
        sb.appendLine(
            "生成时间：" +
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        )
        if (!state.wired) {
            sb.appendLine("编排器未接线：无任务数据（等待装配完成）")
        }
        sb.appendLine()
        sb.appendLine("== 任务 ${state.tasks.size} 个 ==")
        state.tasks.forEach { t ->
            sb.appendLine("- [${taskPhaseLabel(t.phase)}] ${t.taskId}")
            sb.appendLine("  数据源：${t.dataSourceSummary}（${t.laneLabel}）")
            sb.appendLine(
                "  当前引擎：${engineDisplayName(t.currentEngineId)} · " +
                    "重试 ${t.retryCount} 次 · 进度 ${(t.progress * 100).toInt()}%"
            )
            if (t.degradationChain.isNotEmpty()) {
                sb.appendLine("  降级链：${t.degradationChain.joinToString("；")}")
            }
            t.errorMessage?.let { sb.appendLine("  错误：$it") }
        }
        sb.appendLine()
        sb.appendLine("== 引擎 ${state.engines.size} 个 ==")
        state.engines.forEach { e ->
            sb.appendLine(
                "- ${e.displayName} (${e.engineId})：" + if (e.available) "可用" else "熔断冷却中"
            )
            e.breakerNote?.let { sb.appendLine("  熔断：$it") }
            sb.appendLine(
                "  成功率：${e.recentSuccessRate?.let { "${(it * 100).toInt()}%" } ?: "暂无"} · " +
                    "能力：${e.platformLabels.joinToString("/")} · ${e.mediaKindLabels.joinToString("/")}"
            )
            e.lastError?.let { sb.appendLine("  最近错误：$it") }
        }
        return LogRedactor.redact(sb.toString())
    }

    // ---- 状态构建 ----

    private fun buildUiState(tasks: Map<String, OrchestratorState>): DiagnosticsUiState {
        val engines = orchestrator?.engines.orEmpty().map { engine ->
            val cap = engine.capabilities
            EngineDiagnostics(
                engineId = engine.id,
                displayName = engineDisplayName(engine.id),
                available = DownloadEngineHealth.isEngineAvailable(engine.id),
                breakerNote = DownloadEngineHealth.engineBreakerNote(engine.id),
                // 暂无统计源（EngineHealthSnapshot.recentSuccessRate 波 2 初期口径恒 null）
                recentSuccessRate = null,
                // DownloadEngineHealth 未暴露引擎级 lastError 读口，如实显示「暂无」
                lastError = null,
                platformLabels = cap.platforms.map { platformLabel(it) },
                mediaKindLabels = cap.mediaKinds.map { kind ->
                    if (kind == MediaKind.VIDEO) "视频" else "图片"
                },
                requiresAuth = cap.requiresAuth,
                supportsMuxing = cap.supportsMuxing,
                supportsRangeResumption = cap.supportsRangeResumption,
                rateLimitRiskLabel = when (cap.rateLimitRisk) {
                    RateLimitRisk.NONE -> "限流风险：无"
                    RateLimitRisk.LOW -> "限流风险：低"
                    RateLimitRisk.MEDIUM -> "限流风险：中"
                    RateLimitRisk.HIGH -> "限流风险：高"
                },
            )
        }

        val taskList = tasks.values
            .sortedWith(
                compareByDescending<OrchestratorState> { it.phase.isActivePhase() }
                    .thenBy { it.taskId }
            )
            .map { s ->
                TaskDiagnostics(
                    taskId = s.taskId,
                    phase = s.phase,
                    platformLabel = platformLabel(s.platform),
                    postId = s.postId,
                    // 数据源摘要：平台 + 帖子 id；不做完整 URL 展示，字符串仍过一次脱敏兜底
                    dataSourceSummary =
                        LogRedactor.redact("${platformLabel(s.platform)} · 帖子 ${s.postId}"),
                    laneLabel = laneLabel(s.lane),
                    currentEngineId = s.currentEngineId,
                    progress = s.progress,
                    etaSeconds = s.etaSeconds,
                    retryCount = s.retryCount,
                    degradationChain = s.degradationHistory.map { event ->
                        LogRedactor.redact(
                            "${event.fromEngineId?.let(::engineDisplayName) ?: "引擎链起点"}" +
                                " → ${event.toEngineId?.let(::engineDisplayName) ?: "无可用引擎"}" +
                                "（${errorCategoryLabel(event.error)}）"
                        )
                    },
                    errorMessage = s.errorMessage?.let(LogRedactor::redact),
                )
            }

        return DiagnosticsUiState(
            wired = orchestrator != null,
            tasks = taskList,
            engines = engines,
        )
    }

    companion object {
        /**
         * 创建工厂。
         *
         * **装配由 impl 步骤 ⑥/主控收尾接线**：AppContainer 暴露 DownloadOrchestrator
         * 实例后，将 AppNav.kt diagnosticsContent 中的 null 占位替换为
         * `container.orchestrator`。接线前页面如实显示「数据源未接线」提示。
         */
        fun factory(orchestrator: DownloadOrchestrator?): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { DiagnosticsViewModel(orchestrator) }
            }
    }
}
