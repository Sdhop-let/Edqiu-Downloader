package com.ed.edqiu.domain

import com.ed.edqiu.data.database.DownloadHistoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 播放队列纯操作单测（波1 2026-11-28）：添加/去重/移除/移动/类型分流/入口前置。
 * 样本全部虚构（/tmp 路径，无真实文件访问——纯 List 操作）。
 */
class PlayerQueueOpsTest {

    private fun entity(id: String, filePath: String = "/tmp/$id.mp4"): DownloadHistoryEntity =
        DownloadHistoryEntity(
            id = id,
            url = "https://x.com/i/status/1",
            title = "sample-$id",
            thumbnail = "",
            uploader = "tester",
            quality = "720p",
            filePath = filePath,
            createdAt = 1_000L,
            completedAt = 1_000L
        )

    // ── add（按 id 去重）──

    @Test
    fun addAppendsWhenAbsent() {
        val queue = listOf(entity("a"), entity("b"))
        val updated = PlayerQueueOps.add(queue, entity("c"))
        assertEquals(listOf("a", "b", "c"), updated.map { it.id })
    }

    @Test
    fun addSkipsDuplicateId() {
        val queue = listOf(entity("a"), entity("b"))
        val updated = PlayerQueueOps.add(queue, entity("b"))
        assertSame(queue, updated)
        assertEquals(2, updated.size)
    }

    // ── remove（按 filePath）──

    @Test
    fun removeDeletesMatchingPath() {
        val queue = listOf(entity("a"), entity("b", filePath = "/tmp/other.mp4"))
        val updated = PlayerQueueOps.remove(queue, "/tmp/other.mp4")
        assertEquals(listOf("a"), updated.map { it.id })
    }

    @Test
    fun removeKeepsQueueWhenPathAbsent() {
        val queue = listOf(entity("a"))
        assertSame(queue, PlayerQueueOps.remove(queue, "/tmp/missing.mp4"))
    }

    // ── move（Media3 moveMediaItem 语义）──

    @Test
    fun moveReordersItem() {
        val queue = listOf(entity("a"), entity("b"), entity("c"))
        val updated = PlayerQueueOps.move(queue, fromIndex = 2, toIndex = 0)
        assertEquals(listOf("c", "a", "b"), updated.map { it.id })
    }

    @Test
    fun moveOutOfBoundsReturnsOriginal() {
        val queue = listOf(entity("a"), entity("b"))
        assertSame(queue, PlayerQueueOps.move(queue, fromIndex = 5, toIndex = 0))
        assertSame(queue, PlayerQueueOps.move(queue, fromIndex = 0, toIndex = -1))
    }

    @Test
    fun moveSameIndexReturnsOriginal() {
        val queue = listOf(entity("a"), entity("b"))
        assertSame(queue, PlayerQueueOps.move(queue, fromIndex = 1, toIndex = 1))
    }

    // ── filterSameType（会话内类型分流）──

    @Test
    fun filterSameTypeKeepsVideosOnlyForVideoSession() {
        val video = entity("v1")
        val image = entity("i1", filePath = "/tmp/pic.jpg")
        val updated = PlayerQueueOps.filterSameType(listOf(video, image), entryIsImage = false)
        assertEquals(listOf("v1"), updated.map { it.id })
    }

    @Test
    fun filterSameTypeKeepsImagesOnlyForImageSession() {
        val video = entity("v1")
        val image = entity("i1", filePath = "/tmp/pic.jpg")
        val updated = PlayerQueueOps.filterSameType(listOf(video, image), entryIsImage = true)
        assertEquals(listOf("i1"), updated.map { it.id })
    }

    // ── dedupe / ensureEntryPresent ──

    @Test
    fun dedupeKeepsFirstOccurrence() {
        val queue = listOf(entity("a"), entity("b"), entity("a", filePath = "/tmp/a2.mp4"))
        val updated = PlayerQueueOps.dedupe(queue)
        assertEquals(listOf("a", "b"), updated.map { it.id })
    }

    @Test
    fun ensureEntryPresentPrependsWhenMissing() {
        val queue = listOf(entity("b"))
        val entry = entity("entry", filePath = "/tmp/entry.mp4")
        val updated = PlayerQueueOps.ensureEntryPresent(queue, entry)
        assertEquals(listOf("entry", "b"), updated.map { it.id })
    }

    @Test
    fun ensureEntryPresentKeepsQueueWhenEntryExists() {
        val entry = entity("a")
        val queue = listOf(entry, entity("b"))
        val updated = PlayerQueueOps.ensureEntryPresent(queue, entity("a"))
        assertEquals(listOf("a", "b"), updated.map { it.id })
    }
}
