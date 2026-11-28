package com.ed.edqiu.orchestrator

/**
 * 任务阶段（任务书 5.5 诊断 UI 口径：任务阶段/当前引擎/降级历史/重试计数）。
 * 与 DownloadStatus（PENDING/RESOLVING/DOWNLOADING/…）语义平行，诊断侧独立演进。
 */
enum class TaskPhase { PENDING, RESOLVING, SELECTING, DOWNLOADING, COMPLETED, FAILED, CANCELLED, PAUSED, RETRY_WAITING }

/** 一次降级事件（引擎 A 失败 → 换引擎 B，或引擎被 Skip 跳过）。 */
data class DegradationEvent(
    /** 触发降级的引擎（null=引擎链起点）。 */
    val fromEngineId: String?,
    /** 降级目标引擎（null=无可用引擎，链终止）。 */
    val toEngineId: String?,
    val error: EngineError,
    val atMs: Long,
)

/**
 * 编排层观测状态（给诊断 UI 消费；字段与任务书 5.5 对齐）。
 * 波 2 适配：与 data/model/DownloadTask（Bus 模型）并行存在，orchestrator 不改 Bus 模型；
 * taskId 保持 TaskIdScheme 前缀契约，诊断 UI 直接消费本类型。
 */
data class OrchestratorState(
    val taskId: String,
    val requestId: String,
    val platform: Platform,
    val postId: String,
    val lane: DownloadLane,
    val phase: TaskPhase,
    /** 当前执行引擎（未选定/已完成=null）。 */
    val currentEngineId: String? = null,
    val progress: Float = 0f,
    val etaSeconds: Long = 0L,
    /** 重试计数（fromSkip 跳过不计，DownloadRetryPolicy 烧额度口径）。 */
    val retryCount: Int = 0,
    /** 降级历史（引擎切换链，诊断 UI 可解释性展示）。 */
    val degradationHistory: List<DegradationEvent> = emptyList(),
    /** 引擎选择理由（EngineSelection 产物）。 */
    val selectionReasons: List<String> = emptyList(),
    val errorMessage: String? = null,
    val completedAt: Long? = null,
)
