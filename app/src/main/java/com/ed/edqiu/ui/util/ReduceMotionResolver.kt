package com.ed.edqiu.ui.util

/**
 * ReduceMotion 合并判定（纯函数，无 Android 依赖，纯 JVM 可测）。
 *
 * 生效规则（阶段 7 任务书 10.3「遵循系统减少动态效果偏好」）：
 * - **系统偏好开启 = 强制生效**：用户已在系统层（无障碍「移除动画」或开发者选项
 *   动画缩放 = 0）向全部应用声明减少动画，应用必须遵守；
 * - 应用内开关只做「额外关闭」：系统未减时，用户可只在应用内单独减少动效。
 * 即最终生效 = 系统偏好 ∨ 应用内开关。
 */
object ReduceMotionResolver {

    /**
     * 系统级减少动画判定：三个动画缩放任一为 0 即视为开启。
     *
     * @param animatorDurationScale Settings.Global.ANIMATOR_DURATION_SCALE（未设置时调用方传默认 1f）
     * @param transitionAnimationScale Settings.Global.TRANSITION_ANIMATION_SCALE（同上）
     * @param windowAnimationScale Settings.Global.WINDOW_ANIMATION_SCALE（同上）
     */
    fun isSystemReduced(
        animatorDurationScale: Float,
        transitionAnimationScale: Float,
        windowAnimationScale: Float
    ): Boolean =
        animatorDurationScale == 0f ||
            transitionAnimationScale == 0f ||
            windowAnimationScale == 0f

    /** 最终生效 = 系统偏好 ∨ 应用内开关。 */
    fun resolve(systemReduced: Boolean, appReduced: Boolean): Boolean =
        systemReduced || appReduced
}
