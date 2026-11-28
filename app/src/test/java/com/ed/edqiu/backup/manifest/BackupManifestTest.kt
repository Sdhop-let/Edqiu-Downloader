package com.ed.edqiu.backup.manifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * 阶段 6 Manifest 序列化往返与红线审计（纯 JVM）。
 */
class BackupManifestTest {

    private fun sample(): BackupManifest = BackupManifest(
        backupId = "11111111-2222-3333-4444-555555555555",
        deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        createdAt = 1_700_000_000_000L,
        appVersion = "1.6.9",
        dbSchemaVersion = 8,
        crypto = CryptoParams(),
        entries = listOf(
            BackupManifest.ManifestEntry(
                relativePath = "xinvox-backup.json",
                size = 1234L,
                sha256 = "aa".repeat(32),
                dataType = "db",
            ),
            BackupManifest.ManifestEntry(
                relativePath = "settings.xml",
                size = 100L,
                sha256 = "bb".repeat(32),
                dataType = "prefs",
            ),
            BackupManifest.ManifestEntry(
                relativePath = "a_b_c.mp4",
                size = 987_654_321L,
                sha256 = "cc".repeat(32),
                mediaId = "media-1",
                dataType = "media",
                updatedAt = 1_699_999_999_000L,
            ),
        ),
        tombstones = listOf(
            BackupManifest.Tombstone(
                id = "media-2",
                fileName = "d_e.mp4",
                deletedAt = 1_700_000_001_000L,
                sha256 = "dd".repeat(32),
            ),
        ),
    )

    @Test
    fun `json 往返保留全部字段`() {
        val original = sample()
        val decoded = BackupManifest.fromJson(original.toJson())
        assertEquals(original, decoded)
    }

    @Test
    fun `未知字段宽容解析（向前兼容）`() {
        val withExtra = sample().toJson()
            .replaceFirst("{", "{\"futureField\": 1,")
        val decoded = BackupManifest.fromJson(withExtra)
        assertEquals(sample().backupId, decoded.backupId)
    }

    @Test
    fun `schemaVersion 默认值固定`() {
        assertEquals(1, BackupManifest.SCHEMA_VERSION)
        assertEquals(1, sample().schemaVersion)
    }

    @Test
    fun `红线 - 序列化产物不含凭据类字段`() {
        val json = sample().toJson()
        listOf("password", "token", "cookie", "secret", "apiKey", "credential").forEach { word ->
            assertFalse("Manifest 不应包含 $word", json.lowercase().contains(word))
        }
    }

    @Test
    fun `entriesOf 按 dataType 过滤`() {
        val manifest = sample()
        assertEquals(1, manifest.entriesOf("db").size)
        assertEquals(1, manifest.entriesOf("prefs").size)
        assertEquals(1, manifest.entriesOf("media").size)
        assertEquals("media-1", manifest.entriesOf("media").single().mediaId)
    }

    @Test
    fun `sha256 流式与字节数组口径一致`() {
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        val viaStream = ByteArrayInputStream(bytes).use { sha256Of(it) }
        val viaArray = sha256Of(bytes)
        assertEquals(viaArray, viaStream)
        assertEquals(64, viaStream.length)
        assertTrue(viaStream.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
