package com.ed.edqiu.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.ed.edqiu.ui.util.rememberReduceMotion

/**
 * 液态玻璃（Liquid Glass）底部导航 — 悬浮胶囊样式。
 *
 * - 半透明折射玻璃外壳，选中项叠加独立镜片
 * - 胶囊尺寸与单个 Tab 按钮完全贴合
 * - 高度 50dp，圆角 16dp
 * - 按压：胶囊 tween 50ms 立即到位
 * - 松手：spring 弹性回弹落定
 */
data class LiquidTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon
)

@Composable
fun LiquidTabBar(
    tabs: List<LiquidTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    /** 红点归属的 Tab 序号（2026-11-07 审计修复：旧实现钉在整条栏右上角，视觉上挂在最后一个 Tab 头顶）。 */
    badgeTabIndex: Int = -1,
    liquidGlassEnabled: Boolean = true
) {
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val dark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val liquidGlass = liquidGlassEnabled && com.ed.edqiu.ui.theme.ThemeEffects.LiquidGlassEnabled.current
    val appBackdrop = LocalAppBackdrop.current
    val tabContentBackdrop = rememberLayerBackdrop()
    val selectedTabBackdrop = appBackdrop?.let {
        rememberCombinedBackdrop(it, tabContentBackdrop)
    }
    val hasRealSelectedLens = liquidGlass &&
        selectedTabBackdrop != null &&
        Build.VERSION.SDK_INT >= 33
    val chromaticAberrationEnabled =
        com.ed.edqiu.ui.theme.ThemeEffects.GlassDispersion.current > 0f
    val reduceMotion = rememberReduceMotion()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .padding(horizontal = 16.dp)
    ) {
        val barWidth = maxWidth
        val itemWidth = barWidth / tabs.size

        var pressedIndex by remember { mutableStateOf(-1) }
        val capsuleIndex = if (pressedIndex >= 0) pressedIndex else selectedIndex
        val capsuleTargetX = itemWidth * capsuleIndex
        val capsuleX by animateFloatAsState(
            targetValue = capsuleTargetX.value,
            // 2026-09-16 手感对齐 liquid-glass-android demo：spring 更柔弹（0.8/260，原 0.6/480 偏硬快），
            // 按压仍 tween 50ms 立即跟手
            animationSpec = if (pressedIndex >= 0) tween(50) else spring(dampingRatio = 0.8f, stiffness = 260f),
            label = "capsuleX"
        )
        val capsulePressed = pressedIndex >= 0 && !reduceMotion
        val capsuleScaleX by animateFloatAsState(
            targetValue = if (capsulePressed) 1.04f else 1f,
            animationSpec = spring(dampingRatio = 0.56f, stiffness = 680f),
            label = "capsulePressX"
        )
        val capsuleScaleY by animateFloatAsState(
            targetValue = if (capsulePressed) 0.90f else 1f,
            animationSpec = spring(dampingRatio = 0.56f, stiffness = 680f),
            label = "capsulePressY"
        )

        // 胶囊圆角动态贴合（2026-09-14，Apple Liquid Glass 细节）：
        // 外壳是 stadium（高 50dp 圆角 25dp），内壁半径 = 25-3(内边距) = 22dp。
        // 选中胶囊滑向两端时圆角从 16dp 渐变到 22dp（stadium），弧线与外壳内壁同心对齐；
        // 居中时保持 16dp 的小圆角观感。随 capsuleX 同步动画，滑动全程圆角连续变化。
        val tabCount = tabs.size
        val barCenterX = itemWidth.value * tabCount / 2f
        val capsuleCenterX = capsuleX + itemWidth.value / 2f
        val halfSpan = (barCenterX - itemWidth.value / 2f).coerceAtLeast(1f)
        val edgeT = kotlin.math.abs(capsuleCenterX - barCenterX) / halfSpan
        val capsuleRadius by animateFloatAsState(
            targetValue = 16f + edgeT.coerceIn(0f, 1f) * 6f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = 600f),
            label = "capsuleRadius"
        )

        // 外壳（2026-09-14：不再是"完全透明"，整体液态玻璃胶囊底 —— 对齐 iOS 底栏预期）
        if (liquidGlass) {
            // 2026-09-16 液态玻璃升级：Backdrop 真折射（vibrancy+blur+lens，Android 13+），
            // 透出并折射正下方滚动内容；低版本/关闭时自动回退渐变模拟玻璃。
            // 参考组件使用约 40% 的半透表面；遵循全局透明度设置，不再额外拉到
            // 近乎全透明。8dp 轻磨砂保留底栏下方内容的可辨轮廓。
            GlassOverlaySurface(
                shape = RoundedCornerShape(25.dp),
                style = OverlayGlassStyle.Light,
                blurRadius = 8.dp,
                // Backdrop 示例的底栏镜头约为 24dp，当前 50dp 胶囊的半径为 25dp。
                lensHeight = 22.dp,
                lensAmount = 24.dp,
                // 2026-10-22 用户反馈：底栏外圈不要描边——干净玻璃壳
                showEdgeAccent = false,
                // 2026-10-24 用户反馈：tab 栏边缘取消白线描边——跳过顶光白洗整层
                showSheen = false,
                // 底栏关掉 Backdrop 默认轮廓高光与投影，避免双层白边；LiquidGlass 侧已
                // 改为透明非 null（copy(alpha=0f)）而非 null，规避 null+null 渲染空层
                showHighlight = false,
                showShadow = false,
                modifier = Modifier.fillMaxSize()
            ) { }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(25.dp))
                    .background(primaryContainer.copy(alpha = 0.55f))
            )
        }

        // Backdrop 不可用时保留轻量胶囊作为回退，正常 Android 13+ 路径会在
        // Tab 内容捕获完成后绘制真正的独立折射镜片。
        if (!hasRealSelectedLens) {
            Box(
                modifier = Modifier
                    .offset(x = capsuleX.dp)
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(horizontal = 3.dp, vertical = 3.dp)
                    .graphicsLayer {
                        scaleX = capsuleScaleX
                        scaleY = capsuleScaleY
                    }
                    .clip(RoundedCornerShape(capsuleRadius.dp))
                    .background(
                        if (liquidGlass) {
                            MaterialTheme.colorScheme.primary.copy(
                                alpha = if (dark) 0.38f else 0.28f
                            )
                        } else primaryContainer
                    )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .then(if (hasRealSelectedLens) Modifier.layerBackdrop(tabContentBackdrop) else Modifier),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                // ── 2026-10-25 Tab 项重设计 v2（用户要求重设计图标/文字/布局）──
                // 布局语言从「三列同构（图标+文字）」改为「动态胶囊导航」：
                // - 选中项：滑动胶囊内 **实底图标 + 文字横排**（iOS 动态岛式聚合，
                //   选中态的信息密度与视觉重量显著高于未选中态）；
                // - 未选项：纯 24dp 大图标居中（轮廓版图形，退为环境元素）；
                // - 图形全部换新：轮廓版（未选）/ 实底版（选中）成对切换，
                //   实底图形是「已进入」的强语义，替代旧版的颜色+缩放微调。
                // 尺寸不变：外壳胶囊 50dp、三等分、点击区全宽。
                val tabInteractions = remember { MutableInteractionSource() }
                val tabPressed by tabInteractions.collectIsPressedAsState()
                // 2026-11-07 审计修复：接通死代码——旧实现 pressedIndex 只读不写，
                // 「按压 tween(50ms) 跟手」分支永不命中，胶囊永远走 spring 路径
                LaunchedEffect(tabPressed) {
                    pressedIndex = if (tabPressed) index else -1
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .semantics { role = Role.Tab }
                        .clickable(
                            interactionSource = tabInteractions,
                            indication = null,
                            onClick = { onSelect(index) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.alpha(1f)
                        ) {
                            Icon(
                                imageVector = tab.selectedIcon,
                                contentDescription = null,
                                tint = if (liquidGlass) MaterialTheme.colorScheme.primary
                                else onPrimaryContainer,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = tab.label,
                                color = if (liquidGlass) MaterialTheme.colorScheme.primary
                                else onPrimaryContainer,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                                maxLines = 1
                            )
                        }
                    } else {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    // 红点归属到具体 Tab 的右上角（2026-11-07 审计修复）
                    if (index == badgeTabIndex && badgeCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 2.dp, end = 6.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Color(0xFFFF3B30))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                // 99+ 封顶：旧实现 18dp 定宽角标在三位数时溢出
                                text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        if (hasRealSelectedLens) {
            Box(
                modifier = Modifier
                    .offset(x = capsuleX.dp)
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(horizontal = 3.dp, vertical = 3.dp)
                    .drawBackdrop(
                        backdrop = selectedTabBackdrop,
                        shape = { RoundedCornerShape(capsuleRadius.dp) },
                        effects = {
                            lens(
                                refractionHeight = 12.dp.toPx(),
                                refractionAmount = 18.dp.toPx(),
                                chromaticAberration = chromaticAberrationEnabled
                            )
                        },
                        highlight = { Highlight.Default.copy(width = 0.8.dp, alpha = 0.14f) },
                        shadow = {
                            Shadow.Default.copy(
                                radius = 6.dp,
                                color = Color.Black.copy(alpha = 0.14f),
                                alpha = 0.16f
                            )
                        },
                        innerShadow = {
                            InnerShadow.Default.copy(
                                radius = 6.dp,
                                color = if (dark) Color.White else Color.Black,
                                alpha = 0.06f
                            )
                        },
                        onDrawSurface = {
                            drawRect(
                                if (dark) Color.White.copy(alpha = 0.09f)
                                else Color.Black.copy(alpha = 0.05f)
                            )
                        }
                    )
                    .graphicsLayer {
                        scaleX = capsuleScaleX
                        scaleY = capsuleScaleY
                    }
            )
        }
    }
}
