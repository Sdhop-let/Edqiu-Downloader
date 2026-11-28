package com.ed.edqiu.domain

/**
 * 播放页手势策略（波2 2026-11-29）：纯函数判定层，供 PlayerGestureOverlay 与
 * 单元测试共用。所有阈值集中在常量区，行为矩阵：
 *  - 双击：左 1/2 = 快退 10s，右 1/2 = 快进 10s（不依赖总开关，始终可用）；
 *  - 长按：临时 2x，松手恢复（依赖总开关 + 隐私模式让位）；
 *  - 水平拖拽：快进/快退，整屏宽 = 90s（依赖总开关）；
 *  - 竖直拖拽：仅当起始点位于画面顶部/底部边缘区（各 20%）时接管为亮度/音量，
 *    画面中部竖滑放行 VerticalPager 翻页（误触保护：区域限制 + 总开关默认关）。
 */
object PlayerGesturePolicy {

    /** 双击 seek 步长（毫秒）。 */
    const val DOUBLE_TAP_SEEK_MS = 10_000L

    /** 长按临时倍速。 */
    const val TEMP_SPEED = 2f

    /** 水平拖拽 seek 换算：拖过整屏宽 = 90 秒。 */
    const val SEEK_SECONDS_PER_SCREEN = 90f

    /** 边缘竖滑接管区高度比例（顶部 20% / 底部 20%）。 */
    const val EDGE_ZONE_FRACTION = 0.2f

    /** 倍速档位（持久化 + 面板展示共用）。 */
    val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)

    /** 双击落点分区：true = 右半屏（快进），false = 左半屏（快退）。 */
    fun isForwardSide(x: Float, width: Float): Boolean = x >= width / 2f

    /**
     * 双击 seek 方向（毫秒）：右半屏 +10s，左半屏 -10s。
     */
    fun doubleTapSeekDeltaMs(x: Float, width: Float): Long =
        if (isForwardSide(x, width)) DOUBLE_TAP_SEEK_MS else -DOUBLE_TAP_SEEK_MS

    /**
     * 竖滑起始点是否命中边缘接管区（误触保护）：
     * 顶部 [0, 20%] = 亮度，[80%, 100%] = 音量，中部 60% 放行翻页。
     */
    fun edgeZoneOf(y: Float, height: Float): EdgeZone? {
        if (height <= 0f) return null
        val t = (y / height).coerceIn(0f, 1f)
        return when {
            t <= EDGE_ZONE_FRACTION -> EdgeZone.BRIGHTNESS
            t >= 1f - EDGE_ZONE_FRACTION -> EdgeZone.VOLUME
            else -> null
        }
    }

    /** 水平拖拽位移（px）→ seek 偏移（毫秒）：右拖 +，左拖 -。 */
    fun seekDeltaMs(dragPx: Float, screenWidthPx: Float): Long {
        if (screenWidthPx <= 0f) return 0L
        val seconds = dragPx / screenWidthPx * SEEK_SECONDS_PER_SCREEN
        return (seconds * 1000f).toLong()
    }

    /** 倍速档位循环（控制 chip 单击沿用旧循环语义，档位对齐 SPEED_OPTIONS）。 */
    fun nextSpeed(current: Float): Float {
        val index = SPEED_OPTIONS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
        return SPEED_OPTIONS[(index + 1).coerceAtLeast(0) % SPEED_OPTIONS.size]
    }

    /**
     * PiP 画面宽高比钳制（系统约束：0.418 - 2.39，超出会被 IllegalArgumentException 拒绝）。
     * 无效宽高回退 16:9。
     */
    fun pipAspectRatio(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) return 16f / 9f
        return (width.toFloat() / height.toFloat()).coerceIn(0.418f, 2.39f)
    }

    /** 边缘竖滑接管区类型。 */
    enum class EdgeZone { BRIGHTNESS, VOLUME }

    /** 本地字幕支持格式（Media3 core 内建解析器：SubRip / WebVTT / TTML）。 */
    val SUPPORTED_SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ttml")
}
