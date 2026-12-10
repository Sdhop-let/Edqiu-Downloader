package com.ed.edqiu.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.ed.edqiu.ui.theme.GlassTokens
import com.ed.edqiu.ui.theme.ThemeEffects

/**
 * 全局液态玻璃背景（Kyant0/AndroidLiquidGlass "Backdrop" 库驱动）。
 *
 * 由 [com.ed.edqiu.ui.navigation.AppNav.EdqiuApp]（外层，捕获 GlassBackground + 外层 NavHost）
 * 与 [com.ed.edqiu.navigation.AppNavigation]（内层 shell，捕获页面内容）分层提供，
 * 玻璃组件从 CompositionLocal 就近取用：
 * - 底部导航栏 → 内层 shellBackdrop（折射正下方的列表内容）
 * - 胶囊反馈 → 外层 appBackdrop
 *
 * 玻璃组件必须位于捕获链（Modifier.layerBackdrop 节点）之外，否则会把上一帧
 * 自己的绘制采样回来造成 alpha 逐帧累积（玻璃逐步变实色）。
 */
val LocalAppBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * 舞台 backdrop（2026-10-24「独立舞台架构」）：捕获 [GlassBackground] 的背景层——
 * 壁纸锐源 + 可读性 scrim（无页面级 blur）。
 *
 * 存在意义：卡片/吸顶条等**捕获链内元素**不能采样 LocalAppBackdrop（shellBackdrop
 * 捕获 NavHost 页面内容，链内含卡片自身 → 递归捕获 → RenderThread SIGSEGV，
 * 2026-10-22 两次实机判决）；但它们采样舞台链是安全的——舞台链内只有静态壁纸，
 * 不含任何卡片，与生产环境稳定的底栏（链内采样链外 shellBackdrop）结构同位。
 *
 * 锐源（不经 28dp 页面虚化）是关键：折射要弯折「可辨识内容」才有液态感，
 * 采预模糊层则无素材可弯。弹窗（独立窗口）取不到 → null → 自动回退程序化玻璃。
 */
val LocalStageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** 悬浮玻璃明暗风格。Dark 对应媒体/胶囊场景的深色玻璃语义。 */
enum class OverlayGlassStyle { Light, Dark }

/**
 * 当前是否可走 Backdrop 真折射路径（Android 13+ 且液态玻璃开启且 backdrop 可用）。
 * 供 [GlassOverlaySurface] 之外的定制玻璃（如胶囊反馈深玻璃）做路径分支。
 */
@Composable
fun rememberRealGlassAvailable(): Boolean {
    val backdrop = LocalAppBackdrop.current
    val liquidGlass = ThemeEffects.LiquidGlassEnabled.current
    return backdrop != null && liquidGlass && Build.VERSION.SDK_INT >= 33
}

/**
 * 真液态玻璃悬浮层（iOS 26 Liquid Glass 质感，Backdrop 真折射）。
 *
 * 效果链（库文档规定顺序）：vibrancy（饱和度增强）→ blur（磨砂）→ lens（边缘折射，Android 13+）。
 * Android 13+ 且液态玻璃开关开启且 backdrop 可用时走真折射；
 * 否则回退现有视觉：
 * - [OverlayGlassStyle.Light] → [GlassSurface] 渐变模拟玻璃（L2）
 * - [OverlayGlassStyle.Dark] → 深色玻璃（半透深底 + 高光描边）
 *
 * @param shape 必须 CornerBasedShape（lens 折射要求）
 * @param blurRadius 磨砂强度；传 null（默认）时按全局「模糊强度」滑块取值
 *   （4-18dp，ThemeEffects.GlassFrostStrength），底栏等所有真玻璃表面统一跟随；
 *   特殊场景（如视频控制层需要固定观感）可显式传固定值
 * @param lensHeight 边缘折射带高度，需 ≤ 最小圆角半径
 * @param lensAmount 折射位移量
 */
@Composable
fun GlassOverlaySurface(
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = RoundedCornerShape(GlassTokens.CardCorner),
    style: OverlayGlassStyle = OverlayGlassStyle.Light,
    blurRadius: Dp? = null,
    // 2026-10-21 对齐液态玻璃教程：玻璃深度 14→18dp（Depth=20 的对应物），
    // 深度=边缘折射带宽度，边缘折射感更强
    lensHeight: Dp = 18.dp,
    lensAmount: Dp = 18.dp,
    // 2026-10-22「底部透字」：透明度增强——在全局透明度滑块基础上额外拉高
    // 有效 t（表面色更薄、内容更透）。底栏这类「需要看清滚过内容」的表面用，
    // 播放器控制层等需要实面的表面保持 0（默认不受影响）
    transparencyBoost: Float = 0f,
    // 2026-10-22：外圈描边开关（用户反馈底栏不要描边）——false 时跳过色散
    // 暖/冷双色轮廓描边，玻璃外壳干净无轮廓线。底栏传 false，其余表面默认 true
    showEdgeAccent: Boolean = true,
    // 2026-10-24：顶光白洗开关（用户反馈 tab 栏边缘不要白线描边）——false 时跳过
    // 沿光源方向的白色渐变洗光（顶部亮缘观感的主要来源）。底栏传 false，
    // 播放器控制层等保持默认 true
    showSheen: Boolean = true,
    // Backdrop 默认会附加轮廓高光与投影。悬浮底栏单独关掉它们，避免出现双层白边。
    showHighlight: Boolean = true,
    showShadow: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = LocalAppBackdrop.current
    val liquidGlass = ThemeEffects.LiquidGlassEnabled.current
    // 磨砂度随「磨砂强度」取值（GlassTokens.frostBlur：0%=通透见底 4dp，100%=重磨砂 18dp）
    val effectiveBlur = blurRadius ?: GlassTokens.frostBlur(ThemeEffects.GlassFrostStrength.current)
    // Android 13+（RuntimeShader/AGSL 折射）；31/32 设备走回退——RenderEffect 离屏渲染
    // 曾因 v1.4.8 白框事故被禁（当时归因 ColorOS，2026-10-22 实机实验证伪该归因）；
    // 回退路径保留渐变模拟是兼容与性能保守选择，非 OS 限制
    val canReal = backdrop != null && liquidGlass && Build.VERSION.SDK_INT >= 33

    // 2026-09-21 投影已整体移除：原 elevated 参数（12dp shadow）在玻璃透明后
    // 会从背后透出成"长方形色块"，故连同参数一并删除（真折射/深色回退两条路径都改）。
    if (canReal) {
        RealGlassOverlay(
            modifier = modifier,
            shape = shape,
            style = style,
            blurRadius = effectiveBlur,
            lensHeight = lensHeight,
            lensAmount = lensAmount,
            transparencyBoost = transparencyBoost,
            showEdgeAccent = showEdgeAccent,
            showSheen = showSheen,
            showHighlight = showHighlight,
            showShadow = showShadow,
            backdrop = backdrop,
            content = content
        )
    } else {
        FallbackGlassOverlay(
            modifier = modifier,
            shape = shape,
            style = style,
            content = content
        )
    }
}

/** 真折射路径：AGSL 折射 + RenderEffect 磨砂 + 莫奈色表面。 */
@Composable
private fun RealGlassOverlay(
    modifier: Modifier,
    shape: CornerBasedShape,
    style: OverlayGlassStyle,
    blurRadius: Dp,
    lensHeight: Dp,
    lensAmount: Dp,
    transparencyBoost: Float,
    showEdgeAccent: Boolean,
    showSheen: Boolean,
    showHighlight: Boolean,
    showShadow: Boolean,
    backdrop: Backdrop,
    content: @Composable BoxScope.() -> Unit
) {
    val darkTheme = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    // 三参数独立（2026-09-28 拆分）：透明度 t 控表面色 alpha，折射 r 控边缘位移；
    // 磨砂度已由 blurRadius 承载
    // 2026-10-22：t 叠加 transparencyBoost（底栏透字），封顶 1
    val t = (ThemeEffects.GlassTransparency.current.coerceIn(0f, 1f) + transparencyBoost)
        .coerceIn(0f, 1f)
    val r = ThemeEffects.GlassRefractionStrength.current.coerceIn(0f, 1f)
    // 玻璃外观（v1.8.0）：压暗程度 + 亮边强度；默认中性元，不改变既有观感
    val dim = ThemeEffects.effectiveDim(ThemeEffects.GlassDimAmount.current, darkTheme)
    val lightStrength = ThemeEffects.GlassEdgeLightStrength.current.coerceIn(0f, 1.6f)
    // 2026-10-21 对齐液态玻璃教程：新增光源角度/亮度/色散三参数（全局设置驱动）
    val lightIntensity = ThemeEffects.GlassLightIntensity.current.coerceIn(0f, 1f)
    val dispersion = ThemeEffects.GlassDispersion.current.coerceIn(0f, 1f)
    val lightAngle = ThemeEffects.GlassLightAngle.current
    // 指向光源的单位向量（屏幕 y 向下）：dx = -cos(θ)，dy = sin(θ)。
    // 推导验证 θ=-45°（光源在左上）：rad=-0.785，cos=0.707，sin=-0.707
    // → dx=-0.707, dy=-0.707，即指向左上 ✓
    val rad = (lightAngle * PI / 180.0).toFloat()
    val lightDx = -cos(rad)
    val lightDy = sin(rad)
    // 表面色随透明度降低覆盖率；Dark 风格（媒体条）保持可读下限。
    val surface = when (style) {
        OverlayGlassStyle.Light ->
            if (darkTheme) GlassTokens.DarkGlassBase.copy(alpha = 0.54f - 0.40f * t)
            else Color.White.copy(alpha = 0.50f - 0.42f * t)
        OverlayGlassStyle.Dark -> Color(0xFF14181C).copy(alpha = 0.80f - 0.28f * t)
    }
    // 压暗：只压 RGB、保留 alpha——保持半透明语义，避免把「透」压成「实」
    val drawnSurface = if (dim > 0f) {
        Color(
            red = surface.red * (1f - dim),
            green = surface.green * (1f - dim),
            blue = surface.blue * (1f - dim),
            alpha = surface.alpha
        )
    } else {
        surface
    }

    // 顺序：clip（内容裁剪）→ drawBackdrop（按 shape 绘制折射层）
    // 2026-09-21 投影已移除：原 shadow 在 clip 之前，玻璃透明后投影外扩暴露成色块。
    val m = modifier.clip(shape)
    // effects lambda 是绘制期（非 Composable 上下文），全局参数在组合期读取后捕获
    val dispersionOn = ThemeEffects.GlassDispersion.current > 0f

    Box(
        modifier = m.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                // Kyant0 iOS 26 复刻效果链（顺序为库文档规定）：饱和度提升 → 磨砂 → 边缘折射。
                // vibrancy 的饱和度增益是"如水般通透"的核心；lens 位移随「折射强度」
                // 0.2x-1.6x 缩放——低强度水面平静，高强度边缘如水滴折动。
                // 2026-10-24 液态试点：色散滑块 >0 时切库 RefractionWithDispersion
                // 七光谱采样（边缘彩虹色差）；底栏大平面不开 depthEffect（径向扭曲只适合小曲面）
                vibrancy()
                blur(blurRadius.toPx())
                lens(
                    lensHeight.toPx(),
                    lensAmount.toPx() * (0.2f + 1.4f * r),
                    chromaticAberration = dispersionOn
                )
            },
            highlight = if (showHighlight) ({ Highlight.Default }) else ({ Highlight.Default.copy(alpha = 0f) }),
            shadow = if (showShadow) ({ Shadow.Default }) else ({ Shadow.Default.copy(alpha = 0f) }),
            onDrawSurface = { drawRect(drawnSurface) }
        )
    ) {
        // 2026-10-21 对齐液态玻璃教程：顶部窄镜面高光由固定竖直渐变改为沿光源方向的
        // linearGradient（亮端贴光源侧），alpha 乘 GlassLightIntensity（0-1 亮度）。
        // background 拿不到 size，改用 drawBehind 在 DrawScope 内现场构造 Brush，
        // lightAngle 重组时 drawBehind lambda 捕获新值自动重绘，实时跟随。
        // 2026-10-24：showSheen=false（tab 栏）跳过整层白洗——用户反馈 tab 栏边缘
        // 不要白线描边，透字玻璃壳由 drawBackdrop 采样本身承担质感
        if (showSheen) {
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val l = 60f
                        val topAlpha = ((if (style == OverlayGlassStyle.Dark) 0.14f else 0.10f) *
                            lightStrength * lightIntensity).coerceIn(0f, 1f)
                        val midAlpha = (0.02f * lightStrength * lightIntensity).coerceIn(0f, 1f)
                        // 渐变第 0 色标位于 start：start 取光源方向点，让高光亮端贴光源侧
                        val brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = topAlpha),
                                Color.White.copy(alpha = midAlpha),
                                Color.Transparent
                            ),
                            start = Offset(cx + lightDx * l, cy + lightDy * l),
                            end = Offset(cx - lightDx * l, cy - lightDy * l)
                        )
                        drawRect(brush)
                    }
            )
        }
        // 2026-10-21 对齐液态玻璃教程：色散内描边——棱镜色散（Dispersion）模拟。
        // 暖/冷双层描边沿轮廓：暖层向光源方向偏移 1.5px、冷层反向偏移，
        // 模拟不同波长光在玻璃边缘的分离折射；alpha = 0.09 × 色散强度
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    // showEdgeAccent=false（底栏）：跳过描边，外壳干净无轮廓线
                    if (showEdgeAccent && dispersion > 0f) {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        // Outline → Path 轻量转换（本文件内自实现，不依赖 GlassSurface）
                        val outlinePath = when (outline) {
                            is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                            is Outline.Generic -> outline.path
                        }
                        val stroke = Stroke(width = 1.5.dp.toPx())
                        val warmAlpha = (0.09f * dispersion).coerceIn(0f, 1f)
                        // 暖色边缘（长波长）：向光源方向偏移
                        translate(left = lightDx * 1.5f, top = lightDy * 1.5f) {
                            drawPath(
                                outlinePath,
                                Color(0xFFFF6B4A).copy(alpha = warmAlpha),
                                style = stroke
                            )
                        }
                        // 冷色边缘（短波长）：反向偏移
                        translate(left = -lightDx * 1.5f, top = -lightDy * 1.5f) {
                            drawPath(
                                outlinePath,
                                Color(0xFF4AC8FF).copy(alpha = warmAlpha),
                                style = stroke
                            )
                        }
                    }
                }
        )
        content()
    }
}

/** 回退路径：非 Android 13+ / 玻璃开关关闭 / backdrop 不可用。 */
@Composable
private fun FallbackGlassOverlay(
    modifier: Modifier,
    shape: CornerBasedShape,
    style: OverlayGlassStyle,
    content: @Composable BoxScope.() -> Unit
) {
    when (style) {
        OverlayGlassStyle.Light ->
            GlassSurface(
                modifier = modifier,
                tier = GlassTier.L2,
                shape = shape,
                content = content
            )
        OverlayGlassStyle.Dark -> FallbackDarkGlassSurface(
            modifier = modifier,
            shape = shape,
            content = content
        )
    }
}

/** 深色玻璃回退：半透黑底、顶部高光与内描边。 */
@Composable
private fun FallbackDarkGlassSurface(
    modifier: Modifier,
    shape: CornerBasedShape,
    content: @Composable BoxScope.() -> Unit
) {
    // 2026-09-21 投影已移除（原 12dp shadow，投影透出成因同上）。
    Box(modifier = modifier.clip(shape).background(Color.Black.copy(alpha = GlassTokens.MediaGlassBlackAlpha))) {
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.12f),
                            Color.White.copy(alpha = 0.03f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = 120f
                    )
                )
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.15f),
                            Color.White.copy(alpha = 0.04f),
                            Color.White.copy(alpha = 0.025f)
                        ),
                        startY = 0f,
                        endY = 60f
                    )
                )
        )
        content()
    }
}
