package com.ed.edqiu.domain

/**
 * 播放进度恢复策略（波1 2026-11-28，纯函数供单测）：
 * - 短视频（时长 < [SHORT_VIDEO_DURATION_MS]）永远从头播放，不记忆进度；
 * - 保存位置 < [MIN_RESUMABLE_POSITION_MS] 视为刚开头，从头播放；
 * - 已播过 [COMPLETED_RATIO] 比例视为看完（完成标记同口径），从头播放；
 * - 其余情况恢复到保存位置。
 */
object PlaybackResumePolicy {

    /** 短视频阈值：有效时长低于此值（ms）不恢复进度（从头播）。 */
    const val SHORT_VIDEO_DURATION_MS = 10_000L

    /** 最小可恢复位置：保存位置低于此值（ms）视为刚开头。 */
    const val MIN_RESUMABLE_POSITION_MS = 3_000L

    /** 完成判定比例：位置 ≥ 时长 × 此比例视为已看完。 */
    const val COMPLETED_RATIO = 0.95

    /**
     * 计算恢复位置（ms）。返回 0 = 从头播放。
     *
     * @param savedPositionMs playback_progress 落库位置
     * @param savedDurationMs 落库时长（0 = 未知）
     * @param mediaDurationMs 媒体库实体时长换算 ms（0 = 未知；实体 duration 单位为秒，调用方换算）
     */
    fun resumePositionMs(savedPositionMs: Long, savedDurationMs: Long, mediaDurationMs: Long): Long {
        val duration = maxOf(savedDurationMs, mediaDurationMs)
        if (duration in 1 until SHORT_VIDEO_DURATION_MS) return 0L
        if (savedPositionMs < MIN_RESUMABLE_POSITION_MS) return 0L
        if (duration > 0 && savedPositionMs >= (duration * COMPLETED_RATIO).toLong()) return 0L
        return savedPositionMs
    }

    /** 播放完成标记判定（ENDED 落库与恢复归零共用同一口径）。 */
    fun isCompleted(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        return positionMs >= (durationMs * COMPLETED_RATIO).toLong()
    }
}
