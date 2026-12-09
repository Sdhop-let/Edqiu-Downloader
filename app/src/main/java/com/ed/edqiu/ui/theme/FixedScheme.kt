package com.ed.edqiu.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * 固定 iOS 式配色体系（2026-10-10 全量重构：Monet 壁纸动态取色移除；
 * 2026-10-21 强调色功能移除；2026-12-09 「月白 · 石墨」素白主题 v2 落地——
 * 旧 iOS 绿青双色场退役，界面转无彩灰阶，语义色（状态橙/绿/红）成为全场唯一彩色焦点）。
 *
 * 设计原则（iOS HIG + 素白定稿）：
 * 1. 中性面固定——浅色 = 纯白背景 + 微暖灰阶层级（#F5F4F2 系）；深色 = 纯黑 + 石墨层级；
 * 2. 强调色（tint）全局固定「月白 · 石墨」对（[FIXED_ACCENT]）：浅色石墨按钮白字、
 *    深色月白按钮黑字，永远不影响背景与文字层次；
 * 3. 语义色（错误/成功/警告/状态）固定为 iOS 系统色，不随强调色变化；
 * 4. tint 派生用固定映射规则（lerp），零色彩引擎依赖，效果可预测：
 *    - 浅色容器 = accent 混白 84%，深色容器 = accent 混黑 62%；
 *    - 深浅两态各自使用 [AccentPair] 中对应的 accent 原值（黑白反相不走提亮规则）；
 *    - onPrimary 按亮度自动取黑/白（石墨 #333338 白字 8.9:1，月白 #D1D1D6 黑字）。
 */

// ===== 固定强调色（2026-12-09 定案：「月白 · 石墨」素白 v2，全局唯一，不可配置） =====

/** 浅深两态强调色对：黑白反相体系各取原值。 */
data class AccentPair(val light: Color, val dark: Color)

/**
 * 全局固定强调色对。
 * - 浅色 = 石墨 #333338（v2 打磨：旧近黑 #1C1C1E 视觉过沉，提到石墨降重，
 *   白字对比 8.9:1 仍达 AAA）；
 * - 深色 = 月白 #D1D1D6（v2 打磨：旧 #F2F2F7 黑底上刺眼，降为浅银灰）。
 */
val FIXED_ACCENT = AccentPair(
    light = Color(0xFF333338),
    dark = Color(0xFFD1D1D6)
)

// ===== tint 派生（固定映射表，无引擎） =====

/** 单个强调色的四个 tint 角色（primary 族）。 */
data class TintRoles(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val inversePrimary: Color
)

/**
 * 从固定强调色对派生 tint 角色（[FIXED_ACCENT] 唯一事实来源，深浅两态各自固定）。
 * 2026-12-09 素白 v2：accent 变为深浅各自定色的 [AccentPair]，黑白反相不走
 * 「深色提亮 10%」规则（那是彩色 tint 的深色适配）；容器派生 lerp 规则不变。
 */
fun tintRoles(dark: Boolean): TintRoles {
    val accent = if (dark) FIXED_ACCENT.dark else FIXED_ACCENT.light
    val primary = accent
    val onPrimary = if (primary.luminance() > 0.55f) Color.Black else Color.White
    val container = if (dark) lerp(accent, Color.Black, 0.62f) else lerp(accent, Color.White, 0.84f)
    val onContainer = if (dark) lerp(accent, Color.White, 0.72f) else lerp(accent, Color.Black, 0.62f)
    return TintRoles(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = container,
        onPrimaryContainer = onContainer,
        inversePrimary = if (dark) accent else lerp(accent, Color.White, 0.10f)
    )
}

// ===== 固定中性面（不随强调色变化） =====

/** 浅色固定 ColorScheme：纯白背景 + 微暖灰阶层级 + 石墨 tint 注入（2026-12-09 素白 v2）。 */
fun fixedLightColorScheme(): ColorScheme {
    val t = tintRoles(dark = false)
    return lightColorScheme(
        primary = t.primary,
        onPrimary = t.onPrimary,
        primaryContainer = t.primaryContainer,
        onPrimaryContainer = t.onPrimaryContainer,
        inversePrimary = t.inversePrimary,
        // 次级 = iOS systemGray（次要按钮/占位），容器用 iOS fill 四级灰
        secondary = Color(0xFF8E8E93),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE5E5EA),
        onSecondaryContainer = Color(0xFF000000),
        // 三级 = 中性灰（2026-12-09 素白 v2：旧 iOS teal 青 #30B0C7 退役）——
        // 用于完成度渐变次色与色场次斑，与主石墨构成银灰渐变
        tertiary = Color(0xFFAEAEB2),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFEFEFF1),
        onTertiaryContainer = Color(0xFF424246),
        // 中性面（背景纯白不动；容器层微暖 #F5F4F2 系，v2 打磨）
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF000000),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF000000),
        surfaceVariant = Color(0xFFE7E5E2),
        // 2026-10-25 壁纸舞台对比度加固：原 #8A8A8E 在亮色壁纸照片上可读性差（用户实报
        // 「灰色文字可观度不高」），加深到 iOS secondaryLabel 加浓档
        onSurfaceVariant = Color(0xFF5C5C61),
        surfaceTint = t.primary,
        outline = Color(0xFFC8C6C3),
        outlineVariant = Color(0xFFE7E5E2),
        // 语义色 = iOS 系统色，固定
        error = Color(0xFFFF3B30),
        onError = Color.White,
        errorContainer = Color(0xFFFFE5E3),
        onErrorContainer = Color(0xFF8B0006),
        inverseSurface = Color(0xFF1C1C1E),
        inverseOnSurface = Color(0xFFF2F2F7),
        scrim = Color.Black,
        surfaceDim = Color(0xFFDEDDD9),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF8F7F5),
        surfaceContainer = Color(0xFFF5F4F2),
        surfaceContainerHigh = Color(0xFFEDEBE8),
        surfaceContainerHighest = Color(0xFFE5E3E0)
    )
}

/** 深色固定 ColorScheme：iOS 纯黑基底 + 石墨层级 + 月白 tint 注入（2026-12-09 素白 v2）。 */
fun fixedDarkColorScheme(): ColorScheme {
    val t = tintRoles(dark = true)
    return darkColorScheme(
        primary = t.primary,
        onPrimary = t.onPrimary,
        primaryContainer = t.primaryContainer,
        onPrimaryContainer = t.onPrimaryContainer,
        inversePrimary = t.inversePrimary,
        secondary = Color(0xFF8E8E93),
        onSecondary = Color.Black,
        secondaryContainer = Color(0xFF2C2C2E),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFF636366),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFF262628),
        onTertiaryContainer = Color(0xFFD3D3D4),
        background = Color(0xFF000000),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF2C2C2E),
        // 2026-10-25 壁纸舞台对比度加固：深色主题黑 scrim 压暗壁纸后，灰字提亮一档
        onSurfaceVariant = Color(0xFFB0B0B8),
        surfaceTint = t.primary,
        outline = Color(0xFF545458),
        outlineVariant = Color(0xFF38383A),
        error = Color(0xFFFF453A),
        onError = Color.White,
        errorContainer = Color(0xFF5C0A08),
        onErrorContainer = Color(0xFFFFDAD6),
        inverseSurface = Color(0xFFF2F2F7),
        inverseOnSurface = Color(0xFF1C1C1E),
        scrim = Color.Black,
        surfaceDim = Color(0xFF000000),
        surfaceBright = Color(0xFF2C2C2E),
        surfaceContainerLowest = Color(0xFF000000),
        surfaceContainerLow = Color(0xFF131315),
        surfaceContainer = Color(0xFF1C1C1E),
        surfaceContainerHigh = Color(0xFF242427),
        surfaceContainerHighest = Color(0xFF2C2C2E)
    )
}

/**
 * COUI-inspired palettes adapted to the app's Material 3 design tokens. Palette choice
 * is separate from light/dark mode and does not modify typography or glass settings.
 */
fun couiLightColorScheme(): ColorScheme = fixedLightColorScheme().copy(
    primary = Color(0xFFC2410C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFEDD5),
    onPrimaryContainer = Color(0xFF7C2D12),
    inversePrimary = Color(0xFFEA580C),
    secondary = Color(0xFF4D6673),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7E8EE),
    onSecondaryContainer = Color(0xFF193541),
    tertiary = Color(0xFF2F7D68),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD5F2E8),
    onTertiaryContainer = Color(0xFF123F34),
    background = Color(0xFFFAF8F5),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF0ECE7),
    onSurfaceVariant = Color(0xFF55514D),
    surfaceTint = Color(0xFFC2410C),
    outline = Color(0xFFB7AEA5),
    outlineVariant = Color(0xFFDED8D1),
    surfaceDim = Color(0xFFE7E1DB),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCFAF8),
    surfaceContainer = Color(0xFFF7F3EF),
    surfaceContainerHigh = Color(0xFFF0ECE7),
    surfaceContainerHighest = Color(0xFFE8E2DC)
)

fun couiDarkColorScheme(): ColorScheme = fixedDarkColorScheme().copy(
    primary = Color(0xFFFF9D73),
    onPrimary = Color(0xFF321000),
    primaryContainer = Color(0xFF65331E),
    onPrimaryContainer = Color(0xFFFFE2D4),
    inversePrimary = Color(0xFFAD3E16),
    secondary = Color(0xFFA8C9D4),
    onSecondary = Color(0xFF18343E),
    secondaryContainer = Color(0xFF254954),
    onSecondaryContainer = Color(0xFFD6F2FA),
    tertiary = Color(0xFF7BD4B4),
    onTertiary = Color(0xFF07392D),
    tertiaryContainer = Color(0xFF164C3D),
    onTertiaryContainer = Color(0xFFC3F0DC),
    background = Color(0xFF101114),
    surface = Color(0xFF16171B),
    surfaceVariant = Color(0xFF2A2928),
    onSurfaceVariant = Color(0xFFC8BDB6),
    surfaceTint = Color(0xFFFF9D73),
    outline = Color(0xFF786F69),
    outlineVariant = Color(0xFF46403D),
    surfaceDim = Color(0xFF10100F),
    surfaceBright = Color(0xFF39302C),
    surfaceContainerLowest = Color(0xFF0B0B0D),
    surfaceContainerLow = Color(0xFF191817),
    surfaceContainer = Color(0xFF1E1B19),
    surfaceContainerHigh = Color(0xFF292321),
    surfaceContainerHighest = Color(0xFF352B27)
)

/** Appearance palette; classic remains the stable default for old and new installs. */
enum class ThemeStyle(internal val storageValue: String, val label: String) {
    CLASSIC("classic", "经典"),
    COUI("coui", "COUI");

    companion object {
        fun fromStorage(value: String?): ThemeStyle =
            entries.firstOrNull { it.storageValue == value } ?: CLASSIC
    }
}

/**
 * 主题模式（自 MonetColor.kt 迁入，语义不变）。
 */
enum class ThemeMode(internal val storageValue: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun fromStorage(v: String?): ThemeMode = entries.firstOrNull { it.storageValue == v } ?: SYSTEM
    }
}
