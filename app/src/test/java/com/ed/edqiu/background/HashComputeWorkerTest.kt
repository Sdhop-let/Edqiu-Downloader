package com.ed.edqiu.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Random

/**
 * SHA-256 流式计算单测（阶段4 S6）：流式（HashComputeWorker.computeSha256，64KB 缓冲
 * 逐块 digest）必须与整读（MessageDigest.digest 全量字节）逐字节一致——大文件不整载的
 * 前提是两种算法等价。
 */
class HashComputeWorkerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 整读参考实现（测试内对照基准）。 */
    private fun wholeReadSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val all = file.readBytes()
        digest.update(all)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun streamingHashMatchesWholeReadForSmallFile() {
        val file = tmp.newFile("small.bin").apply { writeBytes("Edqiu downloader s6 sha256".toByteArray()) }
        assertEquals(wholeReadSha256(file), computeSha256(file))
    }

    @Test
    fun streamingHashMatchesWholeReadForMultiChunkFile() {
        // 700KB = 跨 11 个 64KB 块：覆盖缓冲边界（整块 + 尾部不满块）
        val bytes = ByteArray(700_000)
        Random(42).nextBytes(bytes)
        val file = tmp.newFile("multi.bin").apply { writeBytes(bytes) }
        assertEquals(wholeReadSha256(file), computeSha256(file))
    }

    @Test
    fun sameContentDifferentNamesProduceSameHash() {
        val bytes = ByteArray(4096)
        Random(7).nextBytes(bytes)
        val a = tmp.newFile("a.mp4").apply { writeBytes(bytes) }
        val b = tmp.newFile("完全不同名字.mp4").apply { writeBytes(bytes) }
        assertEquals(computeSha256(a), computeSha256(b))
    }

    @Test
    fun differentContentProducesDifferentHash() {
        val a = tmp.newFile("a.mp4").apply { writeBytes("content A".toByteArray()) }
        val b = tmp.newFile("b.mp4").apply { writeBytes("content B".toByteArray()) }
        assertNotEquals(computeSha256(a), computeSha256(b))
    }

    @Test
    fun hashIs64LowercaseHexChars() {
        val file = tmp.newFile("x.bin").apply { writeBytes(ByteArray(128) { it.toByte() }) }
        val hex = computeSha256(file)
        assertEquals(64, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
