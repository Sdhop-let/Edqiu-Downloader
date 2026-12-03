package com.ed.edqiu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Edqiu 主题入口（2026-10-10 固定配色重构；2026-10-21 强调色功能移除）。
 *
 * 演进史：
 * - 旧方案（~v1.6.5）：强调色种子 × 6 种 TonalStyle × 2 种 MonetSpec 自由组合派生；
 * - 单一色源方案（v1.6.6~v1.8.0）：壁纸取色开 = 系统 Monet / 壁纸主色种子派生，
 *   关 = 强调色种子 materialkolor 派生全套；
 * - 固定配色方案（v1.9.x）：Monet 壁纸动态取色彻底移除；经典样式继续使用固定 iOS 中性面；
 * - COUI 风格作为独立可选 palette/shapes，使用相同 Material 3 令牌，不修改字号或玻璃强度设置；
 * - 深浅色仍由 ThemeMode 单独控制，未设置风格的旧用户保持经典样式。
 *
 * 固定配色不由壁纸驱动；玻璃材质参数仍由用户偏好独立控制。
 */
@Composable
fun EdqiuTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    themeStyle: ThemeStyle = ThemeStyle.CLASSIC,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> darkTheme || systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme: ColorScheme = when (themeStyle) {
        ThemeStyle.CLASSIC -> if (dark) fixedDarkColorScheme() else fixedLightColorScheme()
        ThemeStyle.COUI -> if (dark) couiDarkColorScheme() else couiLightColorScheme()
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = if (themeStyle == ThemeStyle.COUI) CouiShapes else Shapes,
        content = content
    )
}

/**
 * 状态语义色（iOS 系统色，固定不随主题取色）：
 * 未下载 = iOS 橙 / 已下载 = iOS 绿 / 失败 = iOS 红 / 已删除 = iOS 灰。
 * 用法约定：彩色文本或圆点 + 同色 12% 底（StatusPill/StatusBadge），与 iOS 系统一致。
 */
@Composable
fun statusColor(status: com.ed.edqiu.data.model.LinkStatus): Color {
    // 语义色必须跟随应用最终解析后的主题，而非仅跟随系统外观；
    // 否则用户手动切换 LIGHT/DARK 时会拿到错误亮度的状态色。
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (status) {
        com.ed.edqiu.data.model.LinkStatus.PENDING ->
            if (dark) StatusPendingDark else StatusPending
        com.ed.edqiu.data.model.LinkStatus.DOWNLOADED ->
            if (dark) StatusDownloadedDark else StatusDownloaded
        com.ed.edqiu.data.model.LinkStatus.FAILED ->
            if (dark) StatusFailedDark else StatusFailed
        com.ed.edqiu.data.model.LinkStatus.DELETED ->
            if (dark) StatusGoneDark else StatusGone
    }
}
