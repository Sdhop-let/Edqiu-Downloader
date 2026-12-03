package com.ed.edqiu.downloader

/** Parsed byte Content-Range: bytes start-end/total. Unsatisfied */
internal data class HttpContentRange(val start: Long, val endInclusive: Long, val total: Long) {
    val length: Long get() = endInclusive - start + 1L
}

/** Strict parser: unknown total (`*`), malformed, overflowed or reversed ranges are rejected. */
internal fun parseHttpContentRange(value: String?): HttpContentRange? {
    val match = value?.trim()?.let { Regex("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+)$").matchEntire(it) }
        ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].toLongOrNull() ?: return null
    if (start < 0L || end < start || total <= end) return null
    return HttpContentRange(start, end, total)
}

internal fun isExpectedContentRange(
    header: String?,
    expectedStart: Long,
    expectedEndInclusive: Long,
    expectedTotal: Long,
    contentLength: Long? = null,
): Boolean {
    val range = parseHttpContentRange(header) ?: return false
    return range.start == expectedStart && range.endInclusive == expectedEndInclusive &&
        range.total == expectedTotal && (contentLength == null || contentLength < 0L || contentLength == range.length)
}
