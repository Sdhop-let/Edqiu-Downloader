package com.ed.edqiu.orchestrator

/**
 * 引擎向编排层回报进度的唯一出口（单向回调）。
 *
 * 波 2 约束：引擎适配器不得直接操作 DownloadTaskBus / DownloadCancellation / 收件箱聚合——
 * 现状 DownloaderClient.kt:108-126/398-492 里散落的 Bus add/updateTask 调用点，
 * 迁移后全部收敛进编排层的 Sink 实现内。
 */
interface DownloadSink {
    /** 阶段变更（[TaskPhase]）。 */
    fun onPhase(phase: TaskPhase)

    /** 进度（0..100）与 ETA 秒（对齐 DownloadTask.progress/etaSeconds 字段口径，DownloadTask.kt:16）。 */
    fun onProgress(progress: Float, etaSeconds: Long = 0)

    /** 成品落盘完成（仅在文件已存在且非空时调用——DownloaderClient.kt:608 存在性防御口径）。 */
    fun onCompleted(artifacts: List<DownloadedArtifact>)

    /**
     * 失败。
     * @param fromSkip true=本轮没有任何引擎真正执行（全部被熔断/亲和/未配置挡住），
     *   调用方对这类失败不烧 attemptCount、不推进退避（LaunchResult.Failed.fromSkip，
     *   DownloaderClient.kt:60/290 口径）。
     */
    fun onFailed(error: EngineError, fromSkip: Boolean)

    /** 用户主动取消：不是失败——不烧 attemptCount、不设 next_retry_at、不记熔断/亲和。 */
    fun onCancelled()
}
