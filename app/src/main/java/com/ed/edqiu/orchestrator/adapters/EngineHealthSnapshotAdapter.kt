package com.ed.edqiu.orchestrator.adapters

import com.ed.edqiu.downloader.DownloadEngineHealth
import com.ed.edqiu.orchestrator.EngineHealthSnapshot

/**
 * 步骤①（设计文档 PHASE2_ORCHESTRATOR_DESIGN §5-1，波 2）：
 * [DownloadEngineHealth]（唯一健康真源，object 内存态）→ [EngineHealthSnapshot] 只读映射。
 *
 * 铁律：**只读**——本适配器不调用 record*、mark*、clear* 任何写路径；
 * 写路径仍由各引擎 Adapter 在既有执行点调用（避免双写漂移，设计 §3.1 注意事项）。
 * recentSuccessRate 波 2 初期恒 null（DownloadEngineHealth 无成功统计源，不伪造数据）。
 *
 * 回滚方式：删除本文件 + DownloadEngineHealth 三个只读访问器（consecutiveFailuresOf/
 * lastErrorOf/recentFailedPostIds），无任何行为耦合（设计 §5 步骤 1「回滚=删文件」）。
 */
object EngineHealthSnapshotAdapter {

    /**
     * 读取引擎健康快照。
     * @param postId 当前请求的帖子 id（亲和集合按引擎粒度整体带出，编排层做包含判断）。
     */
    fun snapshot(engineId: String, postId: String? = null): EngineHealthSnapshot {
        val health = DownloadEngineHealth
        return EngineHealthSnapshot(
            engineId = engineId,
            available = health.isEngineAvailable(engineId),
            consecutiveFailures = health.consecutiveFailuresOf(engineId),
            breakerNote = health.engineBreakerNote(engineId),
            recentSuccessRate = null,
            lastError = health.lastErrorOf(engineId),
            recentFailedPostIds = health.recentFailedPostIds(engineId),
        )
    }
}
