package com.ed.edqiu.downloader

/**
 * Per-file concurrency policy shared by the direct and yt-dlp transfer paths.
 * Queue-wide concurrency is a separate limit; these values bound one transfer's request burst.
 */
internal data class DownloadRangeSegment(val index: Int, val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1L
}

internal object DownloadConcurrencyPolicy {
    /** HLS fragments fetched concurrently by one yt-dlp process. */
    const val YTDLP_HLS_FRAGMENTS = 8

    /** Direct Range downloads are only worthwhile above this size. */
    const val MIN_PARALLEL_RANGE_BYTES = 8L * 1024L * 1024L

    /** Existing direct-download ceiling for files at least 128 MiB. */
    const val MAX_RANGE_SEGMENTS = 6

    private const val MEDIUM_FILE_THRESHOLD_BYTES = 32L * 1024L * 1024L
    private const val LARGE_FILE_THRESHOLD_BYTES = 128L * 1024L * 1024L
    private const val SMALL_RANGE_SEGMENTS = 3
    private const val MEDIUM_RANGE_SEGMENTS = 4

    fun shouldUseParallelRanges(totalBytes: Long): Boolean = totalBytes >= MIN_PARALLEL_RANGE_BYTES

    fun rangeSegments(totalBytes: Long): Int = when {
        !shouldUseParallelRanges(totalBytes) -> 1
        totalBytes >= LARGE_FILE_THRESHOLD_BYTES -> MAX_RANGE_SEGMENTS
        totalBytes >= MEDIUM_FILE_THRESHOLD_BYTES -> MEDIUM_RANGE_SEGMENTS
        else -> SMALL_RANGE_SEGMENTS
    }

    /** Partition every byte exactly once; the final range absorbs any division remainder. */
    fun planRanges(totalBytes: Long): List<DownloadRangeSegment> {
        require(totalBytes > 0L) { "totalBytes must be positive" }
        val count = rangeSegments(totalBytes)
        val segmentSize = totalBytes / count
        return (0 until count).map { index ->
            val start = index.toLong() * segmentSize
            val endInclusive = if (index == count - 1) totalBytes - 1L else (index + 1L) * segmentSize - 1L
            DownloadRangeSegment(index, start, endInclusive)
        }
    }
}
