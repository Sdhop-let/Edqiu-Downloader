package com.ed.edqiu.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ed.edqiu.ui.theme.ThemeEffects
import com.ed.edqiu.ui.util.jellyPressScale

/**
 * 动态开关（设计文档 §5）。
 *
 * 自实现轨道 + 滑块（不依赖 M3 Switch），兑现设计文档三点：
 * 1. 滑块内图标切换（☾ 关闭 / ✦ 开启）
 * 2. 轨道辉光：开启时外圈 primary 光晕，关闭时消散
 * 3. 弹性位移：滑块 spring(dampingRatio = 0.55, stiffness = 400)
 * 叠加液态玻璃轨道（关闭态半透明玻璃灰 + 细描边）+ 果冻按压（squash-stretch）。
 */
@Composable
fun DynamicSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val primary = MaterialTheme.colorScheme.primary
    val liquidGlass = ThemeEffects.LiquidGlassEnabled.current
    val switchEnabled = enabled && onCheckedChange != null
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val trackColor by animateColorAsState(
        targetValue = when {
            !switchEnabled -> MaterialTheme.colorScheme.surfaceVariant
            checked && liquidGlass -> primary.copy(alpha = 0.82f)
            checked -> primary
            liquidGlass -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing),
        label = "trackColor"
    )
    val glowColor by animateColorAsState(
        targetValue = if (checked && switchEnabled) primary.copy(alpha = 0.20f) else Color.Transparent,
        animationSpec = tween(durationMillis = 300, easing = LinearOutSlowInEasing),
        label = "glowColor"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) Color.Transparent
        else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
        animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing),
        label = "borderColor"
    )
    // 弹性位移：滑块 0→1 进度，兑现设计文档 Spring(0.55, 400)
    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 400f),
        label = "thumbProgress"
    )

    Box(
        modifier = modifier
            .size(width = 52.dp, height = 32.dp)
            .jellyPressScale(pressed && switchEnabled),
        contentAlignment = Alignment.Center
    ) {
        // 外圈辉光晕染（比轨道大 4dp，形成光晕）
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 36.dp)
                .background(glowColor, RoundedCornerShape(18.dp))
        )
        // 液态玻璃轨道（关闭态半透明玻璃灰 + 细描边）
        Box(
            modifier = Modifier
                .size(width = 52.dp, height = 32.dp)
                .background(trackColor, RoundedCornerShape(16.dp))
                .border(1.dp, borderColor, RoundedCornerShape(16.dp))
        )
        // 滑块：白点 + 图标，随进度弹性位移
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = (4f + 20f * thumbProgress).dp)
                .size(24.dp)
                .shadow(3.dp, CircleShape)
                .background(
                    Color.White.copy(alpha = if (switchEnabled) 1f else 0.7f),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (checked) "\u2726" else "\u263E",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (checked) primary else Color(0xFF9A9AA0)
            )
        }
        // toggleable 保留开关角色与 checked 状态语义，按压反馈由果冻动画承担。
        Box(
            modifier = Modifier
                .matchParentSize()
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = switchEnabled,
                    role = Role.Switch,
                    onValueChange = { onCheckedChange?.invoke(it) }
                )
        )
    }
}
