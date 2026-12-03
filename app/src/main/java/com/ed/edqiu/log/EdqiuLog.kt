package com.ed.edqiu.log

import android.util.Log

/**
 * Edqiu 统一日志门面（P2-2 修复）。
 *
 * 替换 android.util.Log 直调：消息先经 [LogRedactor] 脱敏再输出，
 * 保留 d/i/w/e 与 Throwable 透传的既有调试能力。release 未剥离日志的现状下，
 * 这是唯一一道统一脱敏防线。
 */
object EdqiuLog {

    /** Throwable.toString() is included in Logcat independently from the message, so redact it too.
     * Keep the original stack frames for diagnosis, but deliberately omit raw causes/suppressed
     * exceptions because their messages may contain credentials or signed URLs.
     */
    internal fun redactThrowableForLog(tr: Throwable?): Throwable? = tr?.let { original ->
        Throwable(LogRedactor.redact(original.toString())).apply {
            stackTrace = original.stackTrace
        }
    }

    fun d(tag: String, message: String, tr: Throwable? = null) {
        Log.d(tag, LogRedactor.redact(message), redactThrowableForLog(tr))
    }

    fun i(tag: String, message: String, tr: Throwable? = null) {
        Log.i(tag, LogRedactor.redact(message), redactThrowableForLog(tr))
    }

    fun w(tag: String, message: String, tr: Throwable? = null) {
        Log.w(tag, LogRedactor.redact(message), redactThrowableForLog(tr))
    }

    fun e(tag: String, message: String, tr: Throwable? = null) {
        Log.e(tag, LogRedactor.redact(message), redactThrowableForLog(tr))
    }
}
