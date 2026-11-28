package com.ed.edqiu.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.core.util.Consumer
import com.ed.edqiu.domain.PlayerGesturePolicy
import com.ed.edqiu.log.EdqiuLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * PiP 支撑（波2 2026-11-29）。minSdk 33 ≥ S（autoEnterEnabled API 31+），
 * 全设备可用、无版本分支：
 *  - [rememberIsInPipMode]：经 ComponentActivity.addOnPictureInPictureModeChangedListener
 *    观察进入/退出（不覆写 MainActivity 回调，纯组合侧实现）；
 *  - [updatePipAutoEnter]：setPictureInPictureParams 携带 autoEnterEnabled
 *   （Home 手势/桌面键自动进 PiP）+ aspectRatio（按视频宽高，系统约束 0.418-2.39 钳制）。
 *    退出播放页时调用方以 autoEnter=false 清除，防止非播放页被自动带入 PiP。
 */
object PlayerPip {

    /** PiP 模式观察状态（组合侧订阅；跨实例共享一个静态流，Activity 单例场景安全）。 */
    private val pipModeFlow = MutableStateFlow(false)

    /** 进/出 PiP 的模式变化（供非组合层读取）。 */
    val pipMode: StateFlow<Boolean> = pipModeFlow.asStateFlow()

    /**
     * Activity.onPictureInPictureModeChanged 覆写点回调（MainActivity 调用）。
     * 不用 ComponentActivity.addOnPictureInPictureModeChangedListener——
     * activity 1.13.0 二进制无 PictureInPictureModeChangedInfo 类（本地 AAR 实证，
     * 文档描述与构件不符），覆写 Activity 回调为版本无关标准做法。
     */
    fun onPipModeChanged(isInPipMode: Boolean) {
        pipModeFlow.value = isInPipMode
    }

    /** 设备是否支持 PiP（hasSystemFeature 双保险；清单已声明 supportsPictureInPicture）。 */
    fun isSupported(activity: Activity?): Boolean =
        activity != null && activity.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE
        )

    /**
     * 更新 PiP 参数：aspectRatio 按视频显示宽高（钳制系统约束），autoEnterEnabled
     * 控制播放页按 Home 自动进入。参数无效/不支持时静默跳过。
     */
    fun updatePipAutoEnter(activity: Activity?, enabled: Boolean, width: Int, height: Int) {
        if (!isSupported(activity)) return
        runCatching {
            val ratio = PlayerGesturePolicy.pipAspectRatio(width, height)
            val rational = Rational(
                (ratio * 1000f).toInt().coerceAtLeast(418),
                1000
            )
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(rational)
                .setAutoEnterEnabled(enabled)
                .build()
            activity?.setPictureInPictureParams(params)
        }.onFailure {
            EdqiuLog.w("PlayerPip", "PiP 参数更新失败", it)
        }
    }
}

/** 组合侧：当前是否处于 PiP 模式（PlayerScreen 据此隐藏自定义控制层）。 */
@Composable
fun rememberIsInPipMode(): State<Boolean> {
    // 模式值由 MainActivity.onPictureInPictureModeChanged → PlayerPip.onPipModeChanged 写入
    val flow = remember { PlayerPip.pipMode }
    return flow.collectAsState()
}

private fun android.content.Context.findPipActivity(): ComponentActivity? {
    var ctx: android.content.Context = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is ComponentActivity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
