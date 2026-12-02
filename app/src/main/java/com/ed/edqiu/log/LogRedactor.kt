package com.ed.edqiu.log

/**
 * 统一日志脱敏组件（P2-2 修复）。
 *
 * 纯函数对象：输入原始日志消息，输出脱敏后的消息。设计目标：
 * - 脱敏而非禁用——保留日志的调试价值（保留非敏感参数、文件名、错误语义）；
 * - 无状态、可在 JVM 单测中直接验证（不依赖 android.util.Log）。
 *
 * 覆盖规则（按序应用）：
 * 1. URL 查询参数：sig/signature/token/auth/expire(s)/key/keyed/hash 等敏感参数值 → <redacted>；
 *    常规参数（id、dn、container 等）原样保留。
 * 2. 凭证头：Cookie / Set-Cookie / Authorization / Bearer / X-API-Key 的值 → <redacted>。
 * 3. URL userinfo（Basic Auth）整体脱敏，避免账号密码随 server URL 进入日志。
 * 4. 邮箱：本地名打码（保留前 2 字符 + ***@域名）。
 * 5. 绝对路径：/storage/emulated/N/... 与 /data/user|data/N/... 缩短为 …/<父目录>/<文件名>，
 *    保留文件名便于排查，隐藏目录结构与用户存储全貌。
 * 6. 超长截断：超过 [MAX_LENGTH] 的消息截断并追加标记（防 logcat 单条刷屏/卡顿）。
 */
object LogRedactor {

    /** 单条日志消息的最大长度（logcat 单条建议上限约 4KB，取 2000 留裕量）。 */
    const val MAX_LENGTH: Int = 2000

    /** 敏感 URL 查询参数名（不区分大小写，全词匹配，含下划线后缀变体如 expire_ns/session_id）。 */
    private val SENSITIVE_QUERY_KEYS = setOf(
        "sig", "signature", "token", "auth", "expire", "expires",
        "key", "keyed", "hash", "oauth", "oauth_token", "session",
        "access_token", "api_key", "apikey", "credential", "password", "secret",
    )

    private val SENSITIVE_QUERY_REGEX: Regex = Regex(
        """([?&])((?:${SENSITIVE_QUERY_KEYS.sortedByDescending { it.length }.joinToString("|")})(?:_[a-z0-9]+)*)(=)[^&\s"']*""",
        RegexOption.IGNORE_CASE,
    )

    /** 凭证头整体脱敏：Cookie: xxx / Authorization: Bearer xxx / X-API-Key: xxx 等。 */
    private val CREDENTIAL_HEADER_REGEX: Regex = Regex(
        """(?i)\b(set-cookie|proxy-authorization|authorization|x-api-key|cookie)\s*:\s*([^\r\n"']+)"""
    )

    private val BEARER_REGEX: Regex = Regex("""(?i)\b(bearer)\s+[A-Za-z0-9._~+/=%-]{8,}""")

    private val EMAIL_REGEX: Regex = Regex("""[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+""")

    /** URL Basic Auth 中的 userinfo（常见为 username:password@host）。 */
    private val URL_USERINFO_REGEX: Regex = Regex(
        """(?i)\b([a-z][a-z0-9+.-]*://)[^/@\s]+@"""
    )

    /** Android 常见绝对路径前缀：外置存储 /data/user(N)/data(N)。 */
    private val ABSOLUTE_PATH_REGEX: Regex = Regex(
        """/(?:storage/emulated/\d+|data/user/\d+|data/data)/[^\s"'<>|,;()\[\]]*"""
    )

    /** 脱敏占位符。 */
    const val PLACEHOLDER: String = "<redacted>"

    fun redact(message: String): String {
        if (message.isEmpty()) return message
        var out = message
        // 1. URL 敏感查询参数值
        out = SENSITIVE_QUERY_REGEX.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}${match.groupValues[3]}$PLACEHOLDER"
        }
        // 2. 凭证头 + Bearer token
        out = CREDENTIAL_HEADER_REGEX.replace(out) { match -> "${match.groupValues[1]}: $PLACEHOLDER" }
        out = BEARER_REGEX.replace(out) { match -> "${match.groupValues[1]} $PLACEHOLDER" }
        // 3. URL userinfo（Basic Auth）脱敏，避免 username:password@host 泄露
        out = URL_USERINFO_REGEX.replace(out) { "${it.groupValues[1]}$PLACEHOLDER@" }
        // 4. 邮箱本地名打码
        out = EMAIL_REGEX.replace(out) { match -> maskEmail(match.value) }
        // 5. 绝对路径缩短
        out = ABSOLUTE_PATH_REGEX.replace(out) { match -> shortenPath(match.value) }
        // 6. 超长截断
        return if (out.length > MAX_LENGTH) out.take(MAX_LENGTH) + "…[truncated]" else out
    }

    /** 邮箱脱敏：保留本地名前 2 字符 + 域名。local@example.com → lo***@example.com */
    private fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0) return PLACEHOLDER
        val local = email.take(at)
        val domain = email.substring(at + 1)
        val keep = minOf(local.length, 2)
        return "${local.take(keep)}***@$domain"
    }

    /** 路径缩短：保留最后两段（父目录/文件名），前缀折叠为 …/。 */
    internal fun shortenPath(path: String): String {
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.size <= 2) return "…/$path"
        val tail = segments.takeLast(2).joinToString("/")
        return "…/$tail"
    }
}
