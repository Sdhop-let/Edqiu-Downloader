package com.ed.edqiu.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 波2 手势策略矩阵测试（2026-11-29）：纯函数层——双击分区/seek 换算/边缘接管区/
 * 倍速档位循环/PiP 宽高比钳制/字幕格式白名单。
 */
class PlayerGesturePolicyTest {

    // ---------- 双击分区 ----------

    @Test
    fun `double tap on right half seeks forward`() {
        val w = 1080f
        assertEquals(PlayerGesturePolicy.DOUBLE_TAP_SEEK_MS, PlayerGesturePolicy.doubleTapSeekDeltaMs(w * 0.75f, w))
    }

    @Test
    fun `double tap on left half seeks backward`() {
        val w = 1080f
        assertEquals(-PlayerGesturePolicy.DOUBLE_TAP_SEEK_MS, PlayerGesturePolicy.doubleTapSeekDeltaMs(w * 0.25f, w))
    }

    @Test
    fun `double tap at exact center is forward`() {
        val w = 1080f
        assertTrue(PlayerGesturePolicy.isForwardSide(w / 2f, w))
    }

    // ---------- 水平拖拽 seek 换算 ----------

    @Test
    fun `horizontal drag full screen equals 90 seconds`() {
        assertEquals(90_000L, PlayerGesturePolicy.seekDeltaMs(1080f, 1080f))
    }

    @Test
    fun `horizontal drag left is negative seek`() {
        assertEquals(-45_000L, PlayerGesturePolicy.seekDeltaMs(-540f, 1080f))
    }

    @Test
    fun `seek delta with zero width is zero`() {
        assertEquals(0L, PlayerGesturePolicy.seekDeltaMs(500f, 0f))
    }

    // ---------- 边缘竖滑接管区（误触保护） ----------

    @Test
    fun `top 20 percent is brightness zone`() {
        assertEquals(
            PlayerGesturePolicy.EdgeZone.BRIGHTNESS,
            PlayerGesturePolicy.edgeZoneOf(0f, 2000f)
        )
        assertEquals(
            PlayerGesturePolicy.EdgeZone.BRIGHTNESS,
            PlayerGesturePolicy.edgeZoneOf(400f, 2000f)
        )
    }

    @Test
    fun `bottom 20 percent is volume zone`() {
        assertEquals(
            PlayerGesturePolicy.EdgeZone.VOLUME,
            PlayerGesturePolicy.edgeZoneOf(1600f, 2000f)
        )
        assertEquals(
            PlayerGesturePolicy.EdgeZone.VOLUME,
            PlayerGesturePolicy.edgeZoneOf(2000f, 2000f)
        )
    }

    @Test
    fun `middle 60 percent passes through to pager`() {
        assertNull(PlayerGesturePolicy.edgeZoneOf(1000f, 2000f))
        assertNull(PlayerGesturePolicy.edgeZoneOf(410f, 2000f))
        assertNull(PlayerGesturePolicy.edgeZoneOf(1590f, 2000f))
    }

    @Test
    fun `zero height has no zone`() {
        assertNull(PlayerGesturePolicy.edgeZoneOf(0f, 0f))
    }

    // ---------- 倍速档位 ----------

    @Test
    fun `speed options cover required gears`() {
        assertEquals(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f), PlayerGesturePolicy.SPEED_OPTIONS)
    }

    @Test
    fun `speed cycle advances through gears and wraps`() {
        assertEquals(0.75f, PlayerGesturePolicy.nextSpeed(0.5f))
        assertEquals(1f, PlayerGesturePolicy.nextSpeed(0.75f))
        assertEquals(2f, PlayerGesturePolicy.nextSpeed(1.5f))
        assertEquals(3f, PlayerGesturePolicy.nextSpeed(2f))
        assertEquals(0.5f, PlayerGesturePolicy.nextSpeed(3f))
    }

    @Test
    fun `unknown speed falls back to first gear`() {
        assertEquals(0.5f, PlayerGesturePolicy.nextSpeed(2.7f))
    }

    // ---------- PiP 宽高比钳制 ----------

    @Test
    fun `pip aspect ratio clamps to system bounds`() {
        // 竖版极限 9:16 = 0.5625（在系统约束 0.418 内不裁）
        assertEquals(0.5625f, PlayerGesturePolicy.pipAspectRatio(9, 16), 0.001f)
        // 超宽裁到 2.39
        assertEquals(2.39f, PlayerGesturePolicy.pipAspectRatio(1000, 100), 0.001f)
        // 超窄裁到 0.418
        assertEquals(0.418f, PlayerGesturePolicy.pipAspectRatio(100, 1000), 0.001f)
    }

    @Test
    fun `pip aspect ratio invalid size falls back to 16-9`() {
        assertEquals(16f / 9f, PlayerGesturePolicy.pipAspectRatio(0, 16), 0.001f)
        assertEquals(16f / 9f, PlayerGesturePolicy.pipAspectRatio(16, -1), 0.001f)
    }

    // ---------- 字幕格式白名单 ----------

    @Test
    fun `subtitle whitelist accepts srt vtt ttml`() {
        assertTrue("srt" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
        assertTrue("vtt" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
        assertTrue("ttml" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
    }

    @Test
    fun `subtitle whitelist rejects unsupported formats`() {
        assertFalse("ass" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
        assertFalse("ssa" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
        assertFalse("mp4" in PlayerGesturePolicy.SUPPORTED_SUBTITLE_EXTENSIONS)
    }
}
