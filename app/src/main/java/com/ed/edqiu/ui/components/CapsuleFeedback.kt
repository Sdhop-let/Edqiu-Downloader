package com.ed.edqiu.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ed.edqiu.ui.theme.ThemeEffects
import com.ed.edqiu.ui.util.pressableNoRipple
import com.ed.edqiu.ui.util.rememberReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 底部胶囊提醒（2026-09-14）。
 *
 * 设计动机：下载/保存等操作结果原先用居中 AlertDialog（打断操作流）或 M3 Snackbar
 * （矩形块、观感重）。改为贴近手机底部的玻璃胶囊：图标 + 单行文本，弹性出入场，
 * 自动消失 —— 对齐 iOS 底部 capsule HUD 的轻量反馈语言。
 *
 * 视觉：
 * - 半透深色玻璃底，在浅/暗主题下保持文字对比并透出背景细节
 * - 顶部窄镜面高光 + 内描边（Liquid 玻璃语言，与 GlassSurface 同源但为深色变体）
 * - 图标圈：SUCCESS = iOS 绿 / ERROR = iOS 红 / NEUTRAL = 玻璃白
 *
 * 动画：
 * - 入场：底部滑入 + 缩放 0.82→1（spring 果冻回弹）+ 淡入
 * - 出场：下沉 + 缩放 1→0.9 + 淡出（tween，不弹，避免"弹出又弹回"的廉价感）
 */
enum class FeedbackKind { SUCCESS, ERROR, NEUTRAL }

data class CapsuleMessage(
    val id: Long,
    val kind: FeedbackKind,
    val text: String,
    /** true = 常驻胶囊（如「正在保存…」），不自动消失，直到新消息覆盖或 [CapsuleFeedbackController.clear]。 */
    val sticky: Boolean = false,
    /** 可选操作按钮文案（2026-10-24 设计：如「撤销」）——非 null 时胶囊尾部渲染操作入口，停留时长延长。 */
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

/**
 * 胶囊提醒控制器：任何层级通过 [show] 发送，顶层 [CapsuleFeedbackHost] 收集渲染。
 * 同一时间只显示一条；后一条覆盖前一条（操作反馈无需排队，最新状态最重要）。
 */
class CapsuleFeedbackController {
    private val current = MutableStateFlow<CapsuleMessage?>(null)
    val message: StateFlow<CapsuleMessage?> = current.asStateFlow()

    private var seq = 0L

    fun show(kind: FeedbackKind, text: String, sticky: Boolean = false, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        current.value = CapsuleMessage(id = ++seq, kind = kind, text = text, sticky = sticky, actionLabel = actionLabel, onAction = onAction)
    }

    fun clear() {
        current.value = null
    }
}

/** 胶囊自动消失时长：成功 2.4s，中性（订阅更新等轻提示）3.2s，失败 3.6s；带操作按钮 5.2s（留反应时间）。 */
private fun autoDismissMillis(kind: FeedbackKind, hasAction: Boolean): Long = when {
    hasAction -> 5200L
    kind == FeedbackKind.ERROR -> 3600L
    kind == FeedbackKind.NEUTRAL -> 3200L
    else -> 2400L
}

@Composable
fun CapsuleFeedbackHost(
    controller: CapsuleFeedbackController,
    modifier: Modifier = Modifier
) {
    val message by controller.message.collectAsState()
    var visible by remember { mutableStateOf(false) }
    var displayed by remember { mutableStateOf<CapsuleMessage?>(null) }
    val reduceMotion = rememberReduceMotion()

    // 新消息到达：立即换内容并入场；sticky 常驻不自动收起，其余停留 autoDismiss 后收起
    LaunchedEffect(message) {
        when {
            message != null -> {
                displayed = message
                visible = true
                if (!message!!.sticky) {
                    delay(autoDismissMillis(message!!.kind, message!!.actionLabel != null))
                    visible = false
                }
            }
            else -> visible = false
        }
    }

    // 出场动画播完再真正清内容（避免文字在退场中突然消失）
    LaunchedEffect(visible) {
        if (!visible) {
            delay(260)
            if (!visible) displayed = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            // 2026-10-21：抬到底部液态 Tab 栏之上——Tab 栏 = navigationBar + 24dp 起、
            // 高 50dp（占 24~74dp），胶囊底部再留 12dp 间距 → 24 + 50 + 12 = 86dp，
            // 不遮挡 Tab 栏（Tab 栏由 8dp 上移到 24dp 后同步 +16）
            .padding(bottom = 86.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = visible && displayed != null,
            enter = if (reduceMotion) {
                fadeIn(tween(100))
            } else {
                slideInVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
                    initialOffsetY = { it / 2 }
                ) + scaleIn(
                    animationSpec = spring(dampingRatio = 0.54f, stiffness = 560f),
                    initialScale = 0.82f
                ) + fadeIn(tween(120))
            },
            exit = if (reduceMotion) {
                fadeOut(tween(100))
            } else {
                slideOutVertically(
                    animationSpec = tween(200),
                    targetOffsetY = { it / 3 }
                ) + scaleOut(tween(200), targetScale = 0.9f) + fadeOut(tween(160))
            }
        ) {
            displayed?.let { msg ->
                CapsulePill(
                    kind = msg.kind,
                    text = msg.text,
                    actionLabel = msg.actionLabel,
                    // 点操作：执行回调并立即收起（不等 5.2s 计时）
                    onActionClick = {
                        msg.onAction?.invoke()
                        visible = false
                    }
                )
            }
        }
    }
}

@Composable
private fun CapsulePill(
    kind: FeedbackKind,
    text: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val accent = when (kind) {
        FeedbackKind.SUCCESS -> Color(0xFF34C759)
        FeedbackKind.ERROR -> Color(0xFFFF453A)
        FeedbackKind.NEUTRAL -> Color.White.copy(alpha = 0.55f)
    }
    // 2026-09-16 液态玻璃升级：Android 13+ 真折射深玻璃（透出并折射底层内容），
    // 回退路径使用半透深底与同款高光，保留跨主题可读性
    if (rememberRealGlassAvailable()) {
        // effects lambda 是绘制期（非 Composable 上下文），全局参数在组合期读取后捕获
        val dispersionOn = ThemeEffects.GlassDispersion.current > 0f
        Box(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(50),
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.22f)
                )
                .clip(RoundedCornerShape(50))
                .drawBackdrop(
                    backdrop = LocalAppBackdrop.current!!,
                    shape = { RoundedCornerShape(50) },
                    effects = {
                        vibrancy()
                        blur(10.dp.toPx())
                        // 2026-10-21 对齐液态玻璃教程：玻璃深度 10/12 → 14/16dp，
                        // 与 GlassOverlaySurface 深度增强同步（Depth=20 对应物）。
                        // 2026-10-24 液态试点：胶囊=小曲面水珠，开 depthEffect 径向深度扭曲 +
                        // 通道级色散（库 RefractionWithDispersion 七光谱采样，随色散滑块开关）
                        lens(
                            14.dp.toPx(),
                            16.dp.toPx(),
                            depthEffect = true,
                            chromaticAberration = dispersionOn
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = 0.38f) },
                    shadow = { Shadow.Default.copy(alpha = 0.28f) },
                    onDrawSurface = { drawRect(Color(0x9914181C)) }
                )
        ) {
            PillInner(kind = kind, accent = accent, text = text, actionLabel = actionLabel, onActionClick = onActionClick)
        }
    } else {
        Box(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(50),
                    ambientColor = Color.Black.copy(alpha = 0.14f),
                    spotColor = Color.Black.copy(alpha = 0.22f)
                )
                .clip(RoundedCornerShape(50))
                .background(Color(0xA61A1D21))
        ) {
            PillInner(kind = kind, accent = accent, text = text, actionLabel = actionLabel, onActionClick = onActionClick)
        }
    }
}

/** 胶囊内容：顶部镜面高光 + 内描边 + 图标圈与文本（真折射/回退两路共用）。 */
@Composable
private fun BoxScope.PillInner(
    kind: FeedbackKind,
    accent: Color,
    text: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    // 2026-10-21 对齐液态玻璃教程：顶部镜面高光亮度跟随全局光源强度（0-1）
    val lightIntensity = ThemeEffects.GlassLightIntensity.current.coerceIn(0f, 1f)
    Box(
        Modifier
            .matchParentSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.12f * lightIntensity).coerceIn(0f, 1f)),
                        Color.White.copy(alpha = (0.025f * lightIntensity).coerceIn(0f, 1f)),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = 46f
                )
            )
    )
    // 内描边（顶部亮、底部更弱的玻璃边缘光）
    Box(
        Modifier
            .matchParentSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.10f),
                        Color.White.copy(alpha = 0.03f)
                    ),
                    startY = 0f,
                    endY = 120f
                )
            )
    )
    Row(
        modifier = Modifier
            .padding(start = 10.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 图标圈
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (kind) {
                    FeedbackKind.SUCCESS -> Icons.Rounded.Check
                    FeedbackKind.ERROR -> Icons.Rounded.Close
                    FeedbackKind.NEUTRAL -> Icons.Rounded.Info
                },
                contentDescription = null,
                tint = when (kind) {
                    FeedbackKind.NEUTRAL -> Color.White.copy(alpha = 0.85f)
                    else -> accent
                },
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.size(9.dp))
        Text(
            text = text,
            color = Color(0xFFEDEEF1),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 300.dp)
        )
        // 操作入口（2026-10-24 设计：胶囊承载「撤销」类带按钮反馈，替代 M3 Snackbar）：
        // 分隔线 + 强调色粗体按钮，点按执行回调并由 Host 立即收起胶囊
        if (actionLabel != null && onActionClick != null) {
            Spacer(Modifier.size(10.dp))
            Box(
                Modifier
                    .size(width = 1.dp, height = 14.dp)
                    .background(Color.White.copy(alpha = 0.25f))
            )
            Spacer(Modifier.size(10.dp))
            Text(
                text = actionLabel,
                color = if (accent.alpha >= 0.5f) accent else Color.White.copy(alpha = 0.92f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .pressableNoRipple { onActionClick() }
                    .padding(vertical = 2.dp)
            )
        }
    }
}
