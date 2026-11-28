package com.ed.edqiu.data.repository

import com.ed.edqiu.data.database.DownloadHistoryEntity
import com.ed.edqiu.service.PhashService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分层查重聚合单测（阶段4 S6）：完全相同（SHA-256 相等）/ 视觉相似（pHash 汉明距离
 * ≤ 阈值 4）两层分开标注；完全相同层条目不重复参与相似层聚组。样本全部虚构。
 */
class DuplicateAggregatorTest {

    /** 虚构样本工厂：仅 id/sha256/phash/fileSize 参与聚合语义。 */
    private fun entity(
        id: String,
        sha256: String? = null,
        phash: Long? = null,
        fileSize: Long = 100L,
        completedAt: Long = 1_000L
    ): DownloadHistoryEntity = DownloadHistoryEntity(
        id = id,
        url = "https://x.com/i/status/1",
        title = "sample-$id",
        thumbnail = "",
        uploader = "tester",
        quality = "720p",
        filePath = "/tmp/$id.mp4",
        fileSize = fileSize,
        createdAt = completedAt,
        completedAt = completedAt,
        sha256 = sha256,
        phash = phash
    )

    // ── 完全相同层 ──

    @Test
    fun identicalSha256FormsExactGroup() {
        val items = listOf(
            entity("a", sha256 = "abc"),
            entity("b", sha256 = "abc"),
            entity("c", sha256 = "def")
        )
        val groups = layeredDuplicateGroups(items)
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.EXACT, groups[0].kind)
        assertEquals(setOf("a", "b"), groups[0].items.map { it.id }.toSet())
    }

    @Test
    fun nullOrBlankSha256NeverGroups() {
        val items = listOf(
            entity("a", sha256 = null),
            entity("b", sha256 = ""),
            entity("c", sha256 = "  ")
        )
        assertTrue(layeredDuplicateGroups(items).isEmpty())
    }

    @Test
    fun exactGroupMembersExcludedFromSimilarClustering() {
        // a/b SHA-256 相同 + phash 距离 1：只应产出一条 EXACT 组（双重归属会造成解释歧义）
        val items = listOf(
            entity("a", sha256 = "same", phash = 0b1111),
            entity("b", sha256 = "same", phash = 0b1110),
            entity("c", phash = 0b1110)
        )
        val groups = layeredDuplicateGroups(items)
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.EXACT, groups[0].kind)
    }

    // ── 视觉相似层 ──

    @Test
    fun hammingDistanceAtThresholdFormsSimilarGroup() {
        // 汉明距离 = 4（阈值边界内）→ 视觉相似。
        // 注意：0L 在聚合层按未计算哨兵处理（见 zeroAndNullPhashIgnored），
        // 故本用例用非零对构造距离 4（低 4 位翻转）。
        val base = 0b11110000L
        val drifted = 0b11111111L
        assertEquals(4, PhashService.hamming(base, drifted))
        val items = listOf(entity("a", phash = base), entity("b", phash = drifted))
        val groups = layeredDuplicateGroups(items)
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.SIMILAR, groups[0].kind)
    }

    @Test
    fun hammingDistanceAboveThresholdStaysSeparate() {
        // 汉明距离 = 5（阈值外）→ 不成组
        val base = 0L
        val drifted = 0b11111L
        assertEquals(5, PhashService.hamming(base, drifted))
        val items = listOf(entity("a", phash = base), entity("b", phash = drifted))
        assertTrue(layeredDuplicateGroups(items).isEmpty())
    }

    @Test
    fun zeroPhashAndNullPhashIgnored() {
        // phash=0（计算失败哨兵值）与 null（未计算）都不得参与聚组
        val items = listOf(
            entity("a", phash = 0L),
            entity("b", phash = null),
            entity("c", phash = 0L)
        )
        assertTrue(layeredDuplicateGroups(items).isEmpty())
    }

    @Test
    fun identicalPhashChainGreedyClusters() {
        // 三条 phash 相同 → 一组 3 条（贪心聚组与旧 duplicateGroups 行为一致）
        val same = 0x0F0F0F0FL
        val items = listOf(
            entity("a", phash = same),
            entity("b", phash = same),
            entity("c", phash = same)
        )
        val groups = layeredDuplicateGroups(items)
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].items.size)
    }

    // ── 排序与分层次序 ──

    @Test
    fun exactGroupsComeBeforeSimilarGroups() {
        val items = listOf(
            // SIMILAR 对（距离 2）
            entity("s1", phash = 0b1010),
            entity("s2", phash = 0b1000),
            // EXACT 对
            entity("e1", sha256 = "h1"),
            entity("e2", sha256 = "h1")
        )
        val groups = layeredDuplicateGroups(items)
        assertEquals(2, groups.size)
        assertEquals(DuplicateKind.EXACT, groups[0].kind)
        assertEquals(DuplicateKind.SIMILAR, groups[1].kind)
    }

    @Test
    fun groupItemsSortedByCompletedAtDescending() {
        val items = listOf(
            entity("old", sha256 = "h", completedAt = 100L),
            entity("new", sha256 = "h", completedAt = 200L)
        )
        val groups = layeredDuplicateGroups(items)
        assertEquals(1, groups.size)
        assertEquals("new", groups[0].items.first().id)
    }

    @Test
    fun singleItemsAndEmptyInputProduceNoGroups() {
        assertTrue(layeredDuplicateGroups(emptyList()).isEmpty())
        assertTrue(layeredDuplicateGroups(listOf(entity("only", sha256 = "h", phash = 1L))).isEmpty())
    }
}
