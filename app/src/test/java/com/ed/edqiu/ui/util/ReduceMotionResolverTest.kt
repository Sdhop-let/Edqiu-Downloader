package com.ed.edqiu.ui.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ReduceMotion 合并逻辑矩阵测试（阶段 7 无障碍，纯 JVM）。
 *
 * 规则：系统任一动画缩放 = 0 = 系统偏好开启（强制生效）；
 * 最终生效 = 系统偏好 ∨ 应用内开关（应用内开关只做额外关闭）。
 */
class ReduceMotionResolverTest {

    // ===== isSystemReduced：三个缩放任一为 0 =====

    @Test
    fun systemAllDefault_isNotReduced() {
        assertFalse(
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = 1f,
                transitionAnimationScale = 1f,
                windowAnimationScale = 1f
            )
        )
    }

    @Test
    fun systemAnimatorZero_isReduced() {
        assertTrue(
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = 0f,
                transitionAnimationScale = 1f,
                windowAnimationScale = 1f
            )
        )
    }

    @Test
    fun systemTransitionZero_isReduced() {
        assertTrue(
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = 1f,
                transitionAnimationScale = 0f,
                windowAnimationScale = 1f
            )
        )
    }

    @Test
    fun systemWindowZero_isReduced() {
        // WINDOW_ANIMATION_SCALE = 0 为本阶段补齐项（此前只读 ANIMATOR/TRANSITION 两个）
        assertTrue(
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = 1f,
                transitionAnimationScale = 1f,
                windowAnimationScale = 0f
            )
        )
    }

    @Test
    fun systemNonZeroScales_areNotReduced() {
        assertFalse(
            ReduceMotionResolver.isSystemReduced(
                animatorDurationScale = 0.5f,
                transitionAnimationScale = 0.75f,
                windowAnimationScale = 1.5f
            )
        )
    }

    // ===== resolve：系统偏好 ∨ 应用内开关 的四象限矩阵 =====

    @Test
    fun resolve_systemOff_appOff_notReduced() {
        assertFalse(ReduceMotionResolver.resolve(systemReduced = false, appReduced = false))
    }

    @Test
    fun resolve_systemOn_appOff_reduced() {
        // 系统偏好开启 = 强制生效，应用内开关无法反向开启动画
        assertTrue(ReduceMotionResolver.resolve(systemReduced = true, appReduced = false))
    }

    @Test
    fun resolve_systemOff_appOn_reduced() {
        // 应用内开关只做额外关闭：系统未减时可单独在应用内减
        assertTrue(ReduceMotionResolver.resolve(systemReduced = false, appReduced = true))
    }

    @Test
    fun resolve_systemOn_appOn_reduced() {
        assertTrue(ReduceMotionResolver.resolve(systemReduced = true, appReduced = true))
    }
}
