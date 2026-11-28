package com.ed.edqiu.ui.util

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.ed.edqiu.ui.theme.ThemeEffects

/**
 * 「减少动态效果」最终判定（阶段 7 无障碍：系统偏好 + 应用内开关合并）。
 *
 * 两个来源合并生效（见 [ReduceMotionResolver]）：
 * - **系统偏好**：无障碍「移除动画」/ 开发者选项动画时长缩放 = 0 ——
 *   任一（ANIMATOR_DURATION_SCALE / TRANSITION_ANIMATION_SCALE /
 *   WINDOW_ANIMATION_SCALE）为 0 即视为开启，强制生效；
 * - **应用内开关**：[ThemeEffects.ReduceMotion]（SettingsRepository.reduceMotionFlow
 *   经 AppNav 顶层注入）——只做额外关闭，系统未减时用户可单独在应用内减。
 *
 * 效果面：玻璃动画（按压缩放/CheckCircle 跳变）、导航转场、浮层开合等装饰性
 * 动画降级为纯淡入淡出或跳变；触感反馈、进度指示等非装饰性动画不受影响。
 *
 * 系统开关静态读取一次即可（该设置变更通常伴随配置变更/窗口重建）；
 * 应用内开关变化经 CompositionLocal 重组实时生效。
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    val appToggle = ThemeEffects.ReduceMotion.current
    return remember(appToggle) {
        val systemReduced = runCatching {
            val resolver = context.contentResolver
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = Settings.Global.getFloat(
                    resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                ),
                transitionAnimationScale = Settings.Global.getFloat(
                    resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f
                ),
                windowAnimationScale = Settings.Global.getFloat(
                    resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 1f
                )
            )
        }.getOrDefault(false)
        ReduceMotionResolver.resolve(systemReduced = systemReduced, appReduced = appToggle)
    }
}
