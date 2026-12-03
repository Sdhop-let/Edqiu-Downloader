package com.ed.edqiu.downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadConcurrencyPolicyTest {
    @Test fun keepsTheExistingHlsConcurrencyCeilingExplicit() {
        assertEquals(8, DownloadConcurrencyPolicy.YTDLP_HLS_FRAGMENTS)
    }

    @Test fun rangeConcurrencyChangesAtDocumentedSizeBoundaries() {
        val mib = 1024L * 1024L
        assertFalse(DownloadConcurrencyPolicy.shouldUseParallelRanges(8L * mib - 1L))
        assertTrue(DownloadConcurrencyPolicy.shouldUseParallelRanges(8L * mib))
        assertEquals(1, DownloadConcurrencyPolicy.rangeSegments(8L * mib - 1L))
        assertEquals(3, DownloadConcurrencyPolicy.rangeSegments(8L * mib))
        assertEquals(3, DownloadConcurrencyPolicy.rangeSegments(32L * mib - 1L))
        assertEquals(4, DownloadConcurrencyPolicy.rangeSegments(32L * mib))
        assertEquals(4, DownloadConcurrencyPolicy.rangeSegments(128L * mib - 1L))
        assertEquals(6, DownloadConcurrencyPolicy.rangeSegments(128L * mib))
        assertEquals(6, DownloadConcurrencyPolicy.rangeSegments(1024L * mib))
    }

    @Test fun rangePlanCoversEveryByteExactlyOnceAcrossSegmentCounts() {
        val mib = 1024L * 1024L
        val sizes = listOf(8L * mib, 32L * mib, 128L * mib, 128L * mib + 17L)
        sizes.forEach { totalBytes ->
            val plan = DownloadConcurrencyPolicy.planRanges(totalBytes)
            assertEquals(DownloadConcurrencyPolicy.rangeSegments(totalBytes), plan.size)
            assertEquals(0L, plan.first().start)
            assertEquals(totalBytes - 1L, plan.last().endInclusive)
            assertEquals(totalBytes, plan.sumOf { it.length })
            assertTrue(plan.all { it.length > 0L })
            plan.zipWithNext().forEach { (left, right) ->
                assertEquals(left.index + 1, right.index)
                assertEquals(left.endInclusive + 1L, right.start)
            }
            assertTrue(plan.size <= DownloadConcurrencyPolicy.MAX_RANGE_SEGMENTS)
        }
    }
}
