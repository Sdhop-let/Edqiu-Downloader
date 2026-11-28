package com.ed.edqiu.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放进度恢复策略 + 节流器单测（波1 2026-11-28）：
 * 短视频从头 / 刚开头从头 / 已看完从头 / 其余恢复保存位置；节流窗口合并。
 */
class PlaybackResumePolicyTest {

    // ── 恢复位置判定 ──

    @Test
    fun shortVideoAlwaysRestarts() {
        // 短视频（时长 < 10s）无论保存位置多少都从头
        assertEquals(
            0L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 8_000L,
                savedDurationMs = 9_000L,
                mediaDurationMs = 0L
            )
        )
        assertEquals(
            0L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 8_000L,
                savedDurationMs = 0L,
                mediaDurationMs = 9_000L
            )
        )
    }

    @Test
    fun positionBelowMinThresholdRestarts() {
        assertEquals(
            0L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = PlaybackResumePolicy.MIN_RESUMABLE_POSITION_MS - 1,
                savedDurationMs = 600_000L,
                mediaDurationMs = 600_000L
            )
        )
    }

    @Test
    fun positionAtMinThresholdResumes() {
        assertEquals(
            PlaybackResumePolicy.MIN_RESUMABLE_POSITION_MS,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = PlaybackResumePolicy.MIN_RESUMABLE_POSITION_MS,
                savedDurationMs = 600_000L,
                mediaDurationMs = 600_000L
            )
        )
    }

    @Test
    fun watchedNearlyToEndRestarts() {
        // 已播过 95% 视为看完（完成标记），恢复时归零
        assertEquals(
            0L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 571_000L, // > 600s × 95% = 570s
                savedDurationMs = 600_000L,
                mediaDurationMs = 0L
            )
        )
    }

    @Test
    fun midWatchPositionResumes() {
        assertEquals(
            300_000L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 300_000L,
                savedDurationMs = 600_000L,
                mediaDurationMs = 0L
            )
        )
    }

    @Test
    fun entityDurationFillsUnknownSavedDuration() {
        // 落库时长缺失（0）时用媒体库实体时长补判短视频/完成
        assertEquals(
            0L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 8_000L,
                savedDurationMs = 0L,
                mediaDurationMs = 9_000L
            )
        )
        assertEquals(
            300_000L,
            PlaybackResumePolicy.resumePositionMs(
                savedPositionMs = 300_000L,
                savedDurationMs = 0L,
                mediaDurationMs = 600_000L
            )
        )
    }

    // ── 完成标记判定 ──

    @Test
    fun isCompletedMatchesThreshold() {
        assertTrue(PlaybackResumePolicy.isCompleted(600_000L, 600_000L))
        assertTrue(PlaybackResumePolicy.isCompleted(570_000L, 600_000L))
        assertFalse(PlaybackResumePolicy.isCompleted(569_999L, 600_000L))
        assertFalse(PlaybackResumePolicy.isCompleted(0L, 0L))
        assertFalse(PlaybackResumePolicy.isCompleted(600_000L, 0L))
    }

    // ── 节流器 ──

    @Test
    fun throttleAllowsFirstWriteThenMergesWithinInterval() {
        val throttle = ProgressThrottle(intervalMs = 5_000L)
        assertTrue(throttle.shouldWrite(1_000L))
        assertFalse(throttle.shouldWrite(1_500L))
        assertFalse(throttle.shouldWrite(5_999L))
        assertTrue(throttle.shouldWrite(6_000L))
    }

    @Test
    fun throttleResetAllowsImmediateWrite() {
        val throttle = ProgressThrottle(intervalMs = 5_000L)
        assertTrue(throttle.shouldWrite(1_000L))
        assertFalse(throttle.shouldWrite(2_000L))
        throttle.reset()
        assertTrue(throttle.shouldWrite(2_100L))
    }
}
