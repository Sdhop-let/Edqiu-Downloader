package com.ed.edqiu.orchestrator

/**
 * 一次下载请求（orchestrator.enqueue 的入参）。
 * 波 2 由 SavedLinkRepository.requestDownload → DownloaderClient.launch 的调用点组装。
 */
data class DownloadRequest(
    /**
     * 请求 id（编排层的幂等键）。≠ Bus taskId：Bus 任务 id 由编排层按 TaskIdScheme
     * 前缀契约生成；同一 requestId 的重试/降级复用同一 taskId 前缀序号，
     * 保证「引擎切换不重复创建媒体记录」（验收口径）。
     */
    val requestId: String,
    val input: MediaInput,
    val options: ResolveOptions = ResolveOptions(),
    /** 已有解析产物时跳过解析阶段（订阅线预解析、重试补齐等场景）。 */
    val resolved: ResolveResult? = null,
    /** 用户指定引擎（诊断 UI/设置手动切换）；禁用名单优先于指定。 */
    val preferredEngineId: String? = null,
    val disabledEngineIds: Set<String> = emptySet(),
)
