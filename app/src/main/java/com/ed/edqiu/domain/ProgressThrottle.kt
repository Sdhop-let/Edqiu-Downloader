package com.ed.edqiu.domain

/**
 * 进度节流器（波1 2026-11-28，纯 JVM 可测）：把高频进度采样（播放中约 350ms 一次）
 * 合并为低频落库（默认 5s 一次），避免高频写库。
 * [shouldWrite] 命中时同步刷新窗口起点，调用方随后执行落库；[reset] 用于
 * 切换媒体 / 手动 flush 后立即允许下一次写。
 */
class ProgressThrottle(private val intervalMs: Long = DEFAULT_INTERVAL_MS) {

    // 可空哨兵而非 Long.MIN_VALUE：MIN_VALUE 参与 nowMs - lastWrite 会算术下溢
    //（首次调用永远判 false，ProgressThrottleTest 抓出）。
    private var lastWriteAtMs: Long? = null

    /** 距上次落库是否已到间隔；命中即刷新窗口（调用方随后执行落库）。 */
    fun shouldWrite(nowMs: Long): Boolean {
        val last = lastWriteAtMs
        if (last == null || nowMs - last >= intervalMs) {
            lastWriteAtMs = nowMs
            return true
        }
        return false
    }

    /** 重置窗口（切换媒体 / 手动 flush 后调用，下一次采样立即允许落库）。 */
    fun reset() {
        lastWriteAtMs = null
    }

    companion object {
        /** 默认落库间隔 5s：350ms 采样约 14 次合并为一次写。 */
        const val DEFAULT_INTERVAL_MS = 5_000L
    }
}
