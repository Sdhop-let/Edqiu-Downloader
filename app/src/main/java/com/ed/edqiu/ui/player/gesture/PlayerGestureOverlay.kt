package com.ed.edqiu.ui.player.gesture

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.ed.edqiu.domain.PlayerGesturePolicy
import com.ed.edqiu.ui.components.MediaGlassSurface
import com.ed.edqiu.ui.util.LocalHapticStrength
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 播放页手势反馈数据（波2 2026-11-29）：浮层统一渲染入口。
 * Seek/Speed/Brightness/Volume 为持续型（拖拽中显示），OneShot 为瞬显型（双击反馈）。
 */
sealed interface PlayerGestureFeedback {
    /** 水平拖拽 seek 预览：deltaMs 为偏移，targetMs 为预计落点。 */
    data class Seek(val deltaMs: Long, val targetMs: Long) : PlayerGestureFeedback

    /** 长按临时倍速。 */
    data class Speed(val speed: Float) : PlayerGestureFeedback

    /** 边缘竖滑亮度（0-1）。 */
    data class Brightness(val value: Float) : PlayerGestureFeedback

    /** 边缘竖滑音量（value/max，max 为设备音乐流最大音量级数）。 */
    data class Volume(val value: Int, val max: Int) : PlayerGestureFeedback

    /** 双击快进/快退瞬显。 */
    data class OneShot(val text: String) : PlayerGestureFeedback
}

/** 手势状态机模式（内部）。 */
private enum class GMode { Undecided, Pass, Seek, Speed, Brightness, Volume }

/**
 * 播放页手势矩阵（波2 2026-11-29，策略见 domain/PlayerGesturePolicy）：
 *  - 单击：切换控制层（始终可用——接管旧页面 Box clickable 的职责，避免单击/双击竞争）；
 *  - 双击：左半屏 -10s / 右半屏 +10s（始终可用，浮层 + 震动反馈）；
 *  - 长按：临时 2x，松手恢复（总开关开启 ∧ 非隐私模式）；
 *  - 水平拖拽：seek 预览浮层 + 松手生效（总开关；接管期间消费位移事件，
 *    外层横向退场拖拽让位——开启手势后播放页退场走 ← / 返回键）；
 *  - 边缘竖滑：画面顶部 20% = 亮度、底部 20% = 音量（总开关；画面中部 60% 竖滑
 *    放行 VerticalPager 翻页——误触保护：区域限制 + 总开关默认关）；
 *  - 隐私模式（privacyBlur）时长按让位「按住查看」，其余手势不受影响。
 *
 * 事件共存约束：多指 / 其他消费者（图片缩放、Pager、外层退场）未决阶段立即放行；
 * 接管后才消费位移事件。震动档位对齐 hapticStrength 设置（LocalHapticStrength）。
 */
fun Modifier.playerVideoGestures(
    gesturesEnabled: Boolean,
    privacyActive: Boolean,
    onSingleTap: () -> Unit,
    onDoubleTapSeek: (Long) -> Unit,
    onTempSpeedStart: () -> Unit,
    onTempSpeedEnd: () -> Unit,
    onSeekCommit: (Long) -> Unit,
    currentPositionMs: () -> Long,
    seekDurationMs: () -> Long,
    onFeedback: (PlayerGestureFeedback?) -> Unit
): Modifier = composed {
    val view = LocalView.current
    val hapticLevel = LocalHapticStrength.current
    val system = remember { PlayerGestureSystem(view.context) }
    // 上一次单击时间戳（双击窗口判定；remember 级别即可，无保存需求）
    val lastTapMs = remember { mutableStateOf<Long?>(null) }

    fun hapticTick() {
        if (hapticLevel <= 0) return
        val constant = if (hapticLevel == 1) {
            HapticFeedbackConstants.CLOCK_TICK
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant)
    }

    fun decideDragMode(
        totalDx: Float,
        totalDy: Float,
        posY: Float,
        height: Float
    ): GMode {
        if (!gesturesEnabled) return GMode.Pass
        return if (abs(totalDx) > abs(totalDy)) {
            GMode.Seek
        } else {
            when (PlayerGesturePolicy.edgeZoneOf(posY, height)) {
                PlayerGesturePolicy.EdgeZone.BRIGHTNESS -> GMode.Brightness
                PlayerGesturePolicy.EdgeZone.VOLUME -> GMode.Volume
                null -> GMode.Pass
            }
        }
    }

    pointerInput(gesturesEnabled, privacyActive) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val downPos = down.position
            android.util.Log.d("PlayerGesture", "down pos=$downPos")
            val downRealtime = SystemClock.elapsedRealtime()
            val slop = viewConfiguration.touchSlop
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            val longPressTimeout = viewConfiguration.longPressTimeoutMillis
            val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis

            var mode = GMode.Undecided
            var lastX = downPos.x
            var lastY = downPos.y
            var dragX = 0f
            var brightnessBase = 0.5f
            var volumeBase = 0
            var speedActive = false

            while (true) {
                val event = if (mode == GMode.Undecided && !speedActive) {
                    // 未决阶段：等事件或长按超时（按住不动无事件到达时由超时驱动长按判定）
                    val remaining = longPressTimeout - (SystemClock.elapsedRealtime() - downRealtime)
                    withTimeoutOrNull(remaining.coerceAtLeast(1L)) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    // 长按超时：指针仍按下且未明显移动 → 临时 2x（隐私模式让位「按住查看」）
                    if (gesturesEnabled && !privacyActive) {
                        speedActive = true
                        mode = GMode.Speed
                        onTempSpeedStart()
                        hapticTick()
                        onFeedback(PlayerGestureFeedback.Speed(PlayerGesturePolicy.TEMP_SPEED))
                        continue
                    }
                    mode = GMode.Pass
                    continue
                }
                // 2026-12-09 单击修复（终极根因）：change 提取必须先于 pressedCount 检查，
                // 且【绝不能】在 pressedCount==0 时提前 break——单指 tap 的 up 事件
                // pressedCount==0，原实现直接 break 跳过了下方整个 up 结算块（单击/
                // 双击/seek commit 永远执行不到 = 死代码），这就是「单击唤不出控制条」
                // 的真正根因。up 事件现在自然流到结算块（其末尾已有 break 收尾）。
                val change = event.changes.firstOrNull { it.id == down.id }
                    ?: event.changes.firstOrNull() ?: continue
                val pressedCount = event.changes.count { it.pressed }
                if (pressedCount > 1) {
                    // 多指 → 立即放行（图片缩放等场景）
                    if (speedActive) {
                        onTempSpeedEnd()
                        onFeedback(null)
                        speedActive = false
                    }
                    mode = GMode.Pass
                    continue
                }
                val totalDx = change.position.x - downPos.x
                val totalDy = change.position.y - downPos.y

                when (mode) {
                    GMode.Undecided -> {
                        // 其他消费者已接管（Pager/缩放/外层退场）→ 让位
                        if (event.changes.any { it.isConsumed && it.id == down.id }) {
                            mode = GMode.Pass
                            continue
                        }
                        if (abs(totalDx) > slop || abs(totalDy) > slop) {
                            mode = decideDragMode(totalDx, totalDy, change.position.y, height)
                            when (mode) {
                                GMode.Seek -> {
                                    dragX = 0f
                                    hapticTick()
                                    onFeedback(PlayerGestureFeedback.Seek(0L, currentPositionMs()))
                                }
                                GMode.Brightness -> {
                                    brightnessBase = system.currentBrightness()
                                    hapticTick()
                                    onFeedback(PlayerGestureFeedback.Brightness(brightnessBase))
                                }
                                GMode.Volume -> {
                                    volumeBase = system.currentVolume()
                                    hapticTick()
                                    onFeedback(
                                        PlayerGestureFeedback.Volume(volumeBase, system.volumeMax())
                                    )
                                }
                                else -> Unit
                            }
                        }
                    }
                    GMode.Speed -> {
                        // 长按中拖动 → 取消 2x 放行
                        if (abs(totalDx) > slop * 2 || abs(totalDy) > slop * 2) {
                            onTempSpeedEnd()
                            onFeedback(null)
                            speedActive = false
                            mode = GMode.Pass
                        }
                    }
                    GMode.Seek -> {
                        if (change.positionChanged()) {
                            dragX += change.position.x - lastX
                            change.consume()
                            val deltaMs = PlayerGesturePolicy.seekDeltaMs(dragX, width)
                            onFeedback(
                                PlayerGestureFeedback.Seek(
                                    deltaMs,
                                    (currentPositionMs() + deltaMs).coerceIn(0L, seekDurationMs())
                                )
                            )
                        }
                    }
                    GMode.Brightness -> {
                        if (change.positionChanged()) {
                            change.consume()
                            val next = (brightnessBase + totalDy / (height * 0.5f))
                                .coerceIn(0.01f, 1f)
                            system.applyBrightness(next)
                            onFeedback(PlayerGestureFeedback.Brightness(next))
                        }
                    }
                    GMode.Volume -> {
                        if (change.positionChanged()) {
                            change.consume()
                            val max = system.volumeMax()
                            if (max > 0) {
                                val delta = (-totalDy / (height * 0.5f) * max).toInt()
                                val next = (volumeBase + delta).coerceIn(0, max)
                                system.applyVolume(next)
                                onFeedback(PlayerGestureFeedback.Volume(next, max))
                            }
                        }
                    }
                    GMode.Pass -> Unit // 放行：不消费（翻页/退场继续）
                }
                lastX = change.position.x
                lastY = change.position.y

                if (!change.pressed) {
                    // up 结算
                    android.util.Log.d(
                        "PlayerGesture",
                        "up mode=$mode elapsed=${SystemClock.elapsedRealtime() - downRealtime} dx=$totalDx dy=$totalDy consumed=${change.isConsumed}"
                    )
                    when (mode) {
                        // 2026-12-09 单击唤条修复：Pass 一并结算单击——原实现 mode=Pass 后
                        // up 结算不再触发 onSingleTap，而 Pager 等容器在 up 时会 consume
                        // change（178 行让位逻辑转 Pass），导致视频页单击永远唤不出控制条
                        //（「点击后控制条不能及时出现」的根因）。单击判定由时长 + 位移双
                        // 阈值兜底：Pass 场景若为拖拽（位移超 slop）不会误触发。
                        GMode.Undecided, GMode.Pass -> {
                            val elapsed = SystemClock.elapsedRealtime() - downRealtime
                            if (elapsed < longPressTimeout &&
                                abs(totalDx) < slop && abs(totalDy) < slop
                            ) {
                                val now = SystemClock.elapsedRealtime()
                                val lastTap = lastTapMs.value
                                val isDoubleTap = lastTap != null &&
                                    now - lastTap <= doubleTapTimeout
                                if (isDoubleTap) {
                                    val deltaMs = PlayerGesturePolicy.doubleTapSeekDeltaMs(
                                        change.position.x, width
                                    )
                                    hapticTick()
                                    change.consume()
                                    onDoubleTapSeek(deltaMs)
                                    onFeedback(
                                        PlayerGestureFeedback.OneShot(
                                            if (deltaMs > 0) "快进 10s" else "快退 10s"
                                        )
                                    )
                                    lastTapMs.value = null
                                } else {
                                    lastTapMs.value = now
                                    hapticTick()
                                    // 2026-12-09：单击已结算即 consume up——页面手势层与背景
                                    // clickable（唤出/隐藏控制层）层叠，不 consume 会二次 toggle
                                    // 把刚弹出的控制条立刻收走（「点击后控制条不能及时出现」的
                                    // 第二根因：两次翻转净效果为零）
                                    change.consume()
                                    android.util.Log.d("PlayerGesture", "singleTap dispatched")
                                    onSingleTap()
                                }
                            } else {
                                lastTapMs.value = null
                            }
                        }
                        GMode.Seek -> {
                            onSeekCommit(PlayerGesturePolicy.seekDeltaMs(dragX, width))
                            onFeedback(null)
                        }
                        GMode.Speed -> {
                            onTempSpeedEnd()
                            onFeedback(null)
                            speedActive = false
                        }
                        GMode.Brightness, GMode.Volume -> onFeedback(null)
                        GMode.Pass -> Unit
                    }
                    break
                }
            }
            // 异常退出兜底：临时倍速状态复位
            if (speedActive) {
                onTempSpeedEnd()
                onFeedback(null)
            }
        }
    }
}

/**
 * 手势系统副作用封装（亮度 / 音量 / 亮度基准回退）：从 View context 递归找 Activity，
 * 亮度写在 activity.window（screenBrightness 覆盖值，会话内保留），
 * 音量走 AudioManager STREAM_MUSIC。
 */
private class PlayerGestureSystem(context: Context) {
    private val activity: Activity? = findActivity(context)

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun currentBrightness(): Float {
        val act = activity ?: return 0.5f
        val override = act.window.attributes.screenBrightness
        if (override in 0f..1f) return override
        // 覆盖值无效（跟随系统）时回退系统亮度基准
        return runCatching {
            Settings.System.getInt(
                act.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS
            ) / 255f
        }.getOrDefault(0.5f).coerceIn(0.05f, 1f)
    }

    fun applyBrightness(value: Float) {
        val act = activity ?: return
        act.window.attributes = act.window.attributes.apply {
            screenBrightness = value.coerceIn(0.01f, 1f)
        }
    }

    fun currentVolume(): Int =
        audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0

    fun volumeMax(): Int =
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0

    fun applyVolume(value: Int) {
        audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
    }
}

private fun findActivity(context: Context): Activity? {
    var ctx: Context = context
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * 手势反馈浮层（波2）：统一材质 = MediaGlassSurface 胶囊（对齐播放器控制层），
 * 居中显示；持续型反馈随拖拽实时更新，OneShot 由调用方 700ms 后清除。
 * PiP 模式下手势浮层由调用方整体不渲染（控制层同规则）。
 */
@Composable
fun PlayerGestureFeedbackLayer(
    feedback: PlayerGestureFeedback?,
    modifier: Modifier = Modifier
) {
    if (feedback == null) return
    val text: String = when (feedback) {
        is PlayerGestureFeedback.Seek -> {
            val sign = if (feedback.deltaMs >= 0) "+" else "-"
            val secs = abs(feedback.deltaMs) / 1000
            "$sign${secs}s → ${formatGestureTime(feedback.targetMs)}"
        }
        is PlayerGestureFeedback.Speed -> "${feedback.speed}x"
        is PlayerGestureFeedback.Brightness ->
            "亮度 ${"%d".format((feedback.value * 100).toInt())}%"
        is PlayerGestureFeedback.Volume ->
            "音量 ${feedback.value}/${feedback.max}"
        is PlayerGestureFeedback.OneShot -> feedback.text
    }
    androidx.compose.foundation.layout.Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        MediaGlassSurface(
            shape = RoundedCornerShape(50),
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = text,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
            )
        }
    }
}

private fun formatGestureTime(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}
