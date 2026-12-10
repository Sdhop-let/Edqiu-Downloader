package com.ed.edqiu.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid Glass 设计令牌表（阶段 7 任务书 10.1「统一设计系统」：只收敛，不重画）。
 *
 * 与本表的分工边界：
 * - **运行时可调**的玻璃参数（透明度/磨砂/折射/描边粗细/光源角度亮度色散/压暗等）
 *   由用户设置承载：SettingsRepository.flow → AppNav → [ThemeEffects] CompositionLocal
 *   全局实时跟随，是真正的「运行时令牌」，不在本表重复；
 * - 本表只收**与用户偏好无关的结构性常量**——此前散落在 GlassSurface / LiquidGlass /
 *   AppNav 等文件里的同值魔数（磨砂半径映射、深色玻璃基色、圆角、折射带深度），
 *   收敛为单一事实来源。各玻璃组件从此取值。
 */
object GlassTokens {

    // ===== 圆角 =====

    /** 玻璃卡片默认圆角（GlassSurface / GlassOverlaySurface 默认 shape）。 */
    val CardCorner = 24.dp

    // ===== 磨砂半径 =====

    /**
     * 真玻璃磨砂半径映射：磨砂强度 frost 0→4dp、1→18dp。轻磨砂保留背景细节，
     * 让材质主要依靠折射与方向高光呈现液态感。
     * 2026-12-10 泛白回补（中档）：SPAN 8→14，frost 满档 12dp→18dp，
     * 亮壁纸透进卡面时磨砂更实，压制卡片发灰发白。
     */
    const val FROST_BLUR_MIN = 4f
    const val FROST_BLUR_SPAN = 14f

    /** 由磨砂强度（0-1）算真玻璃磨砂半径。 */
    fun frostBlur(frost: Float): Dp =
        (FROST_BLUR_MIN + FROST_BLUR_SPAN * frost.coerceIn(0f, 1f)).dp

    /** 亮壁纸下提高磨砂强度，避免亮色细节穿透玻璃后降低文字可读性。 */
    fun wallpaperAdjustedFrost(frost: Float, wallpaperLuminance: Float): Float {
        val boost = 1f + (wallpaperLuminance - 0.5f).coerceIn(0f, 0.35f) * 0.9f
        return (frost.coerceIn(0f, 1f) * boost).coerceIn(0f, 1f)
    }

    /** 悬浮底栏固定轻磨砂（2026-10-22「底部透字」定版 8dp，不随全局滑块）。 */
    val TabBarBlur = 8.dp

    // ===== 折射 =====

    /**
     * 边缘折射带深度（液态玻璃教程 Depth 对应物）：卡片与浮层统一 18dp。
     * 折射位移量随「折射强度」滑块缩放（0.2x-1.6x），深度本身恒定。
     */
    val RefractionBand = 18.dp

    // ===== 深色玻璃基色 =====

    /** 深色主题玻璃表面基色（GlassSurface 深色卡面 与 RealGlassOverlay 浅色风格深色档共用）。 */
    val DarkGlassBase = Color(0xFF1A1D21)

    /** 媒体/播放器深色玻璃底（MediaGlassSurface 与 FallbackDarkGlassSurface 共用）。2026-12-10 泛白回补 0.60→0.58。 */
    const val MediaGlassBlackAlpha = 0.58f
}
