package com.ed.edqiu.backup.manifest

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * 阶段 6 加密备份包 Manifest（任务书 9.2；设计文档 PHASE6_BACKUP_DESIGN.md §3）。
 *
 * Manifest 描述一份备份的全部内容：schemaVersion、备份身份（backupId/deviceId）、
 * 文件清单（相对路径 + size + sha256 + mediaId + 数据类型）、数据库 schema 版本、
 * 加密算法与 KDF 参数标识，以及删除传播 tombstone 记录。
 *
 * 红线：不含 Cookie/Token/密码/签名 URL/私钥——只有哈希、路径与计数类元数据。
 * 纯 JVM 无 Android 依赖，可单测。
 */
@Serializable
data class BackupManifest(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** 每份备份独立 UUID。 */
    val backupId: String,
    /** 设备标识：首次生成随机 UUID 持久化，不用硬件标识（隐私红线）。 */
    val deviceId: String,
    val createdAt: Long,
    val appVersion: String,
    /** 收件箱库（xinvox.db）schema 版本；仅元数据，恢复时提示不阻断。 */
    val dbSchemaVersion: Int,
    /** 加密算法与 KDF 参数标识（与 .eqb 二进制头冗余，便于人工审计）。 */
    val crypto: CryptoParams,
    val entries: List<ManifestEntry>,
    /** 删除传播记录（阶段 4 deleted_media 同语义：移入 .trash/ 可恢复，不真删）。 */
    val tombstones: List<Tombstone> = emptyList(),
) {

    /** 数据类型：db/prefs 实体在 .eqb 内；media 仅清单引用（本体走既有媒体双向同步）。 */
    @Serializable
    data class ManifestEntry(
        val relativePath: String,
        val size: Long,
        val sha256: String,
        /** 仅 media 条目携带 = download_history.id。 */
        val mediaId: String? = null,
        /** "db" | "prefs" | "media"。 */
        val dataType: String,
        val updatedAt: Long = 0,
    )

    /**
     * 删除传播 tombstone（与 deleted_media 表同语义）：
     * 恢复时匹配本地文件移入 .trash/（30 天保留期），绝不直接真删。
     */
    @Serializable
    data class Tombstone(
        /** = 原 download_history.id。 */
        val id: String,
        val fileName: String,
        val deletedAt: Long,
        val sha256: String? = null,
    )

    /** 按 dataType 过滤条目。 */
    fun entriesOf(dataType: String): List<ManifestEntry> = entries.filter { it.dataType == dataType }

    fun toJson(): String = json.encodeToString(this)

    companion object {
        const val SCHEMA_VERSION = 1

        val json: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** JSON → Manifest（未知字段宽容，向前兼容）。 */
        fun fromJson(text: String): BackupManifest = json.decodeFromString(text)
    }
}

/** 加密算法与 KDF 参数标识（Manifest 冗余记录，与 BackupCrypto 头一致）。 */
@Serializable
data class CryptoParams(
    val algorithm: String = "AES-256-GCM",
    val kdf: String = "PBKDF2-HMAC-SHA256",
    val iterations: Int = BackupCryptoConstants.PBKDF2_ITERATIONS,
    val saltBytes: Int = BackupCryptoConstants.SALT_LENGTH,
)

/** 备份加密常量集中点（BackupCrypto 与 Manifest 共用；KDF 参数固定性单测锚点）。 */
object BackupCryptoConstants {
    const val PBKDF2_ITERATIONS = 210_000
    const val SALT_LENGTH = 16
    const val KEY_LENGTH_BITS = 256
    const val NONCE_LENGTH = 12
    const val VERIFIER_LENGTH = 16
    const val FORMAT_VERSION = 1
}

/**
 * 流式 SHA-256 计算（大文件不整载内存）。
 *
 * @return 64 字符小写 hex。
 */
fun sha256Of(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** 文件流式 sha256。 */
fun sha256Of(file: File): String = file.inputStream().use(::sha256Of)

/** 字节数组 sha256。 */
fun sha256Of(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
