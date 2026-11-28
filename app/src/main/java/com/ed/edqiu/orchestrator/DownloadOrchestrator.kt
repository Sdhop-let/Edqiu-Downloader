package com.ed.edqiu.orchestrator

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 下载编排中心（阶段 2 目标接口，波 2 接线；本阶段仅定义）。
 *
 * 职责（对应 DownloaderClient.kt launch:82 / launchEngines:129 现状）：
 * 1. 平台分派：PlatformResolver.canHandle → resolve（替代 launch 内 when(PostRef) 分支）；
 * 2. 引擎选择：EngineSelection.selectEngine（替代三层固定 if/else 链）；
 * 3. 降级/重试：按 EngineError 分类决策（PostGone 终止、Cancelled 上抛、
 *    fromSkip 不烧额度）；健康记账仍走 DownloadEngineHealth；
 * 4. 状态观测：observeAll 供诊断 UI（任务书 5.5）。
 *
 * 「引擎切换不重复创建媒体记录」约束：同一 requestId 的重试复用同一 taskId 前缀序号；
 * 落盘/sidecar 幂等依赖 TweetMediaManifest.begin 键校验语义（TweetMediaManifest.kt:12）。
 */
interface DownloadOrchestrator {
    /** 已注册引擎（含未启用者；启用性由 preflight Blocked 表达，不靠注册表裁剪）。 */
    val engines: List<DownloadEngine>

    /** 已注册平台解析器（每平台一个）。 */
    val resolvers: List<PlatformResolver>

    /** 入队：立即建 OrchestratorState 并开始异步执行（返回 taskId，前缀经 TaskIdScheme）。 */
    fun enqueue(request: DownloadRequest): OrchestratorState

    fun pause(taskId: String)
    fun resume(taskId: String)
    fun cancel(taskId: String)

    /**
     * 手动重试（用户线口径：清该帖引擎亲和记忆，DownloaderClient.kt:101
     * manual clearTweetFailures 现状；不重置全局熔断——10 分钟自愈）。
     */
    fun retry(taskId: String)

    /** 全任务观测（任务 id → 状态）。 */
    fun observeAll(): StateFlow<Map<String, OrchestratorState>>

    /** 单任务观测（不存在时发 null）。 */
    fun observeTask(taskId: String): Flow<OrchestratorState?>
}
