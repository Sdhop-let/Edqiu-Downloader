package com.ed.edqiu.backup.crypto

import org.json.JSONObject

/** One encrypted, immutable index record per media object; uploaded only after its blob succeeds. */
data class EncryptedMediaObjectMetadata(
    val objectId: String,
    val relativeName: String,
    val plaintextSize: Long,
    val sha256: String,
    val modifiedAt: Long,
) {
    fun encode(masterKey: ByteArray): ByteArray {
        require(objectId.matches(Regex("^[a-f0-9-]{36}$"))) { "同步对象 ID 非法" }
        require(isSafeRelativeName(relativeName)) { "同步文件名非法" }
        require(plaintextSize >= 0L && modifiedAt >= 0L) { "同步元数据数值非法" }
        require(sha256.matches(Regex("^[a-f0-9]{64}$"))) { "同步文件哈希非法" }
        val json = JSONObject()
            .put("v", 1)
            .put("id", objectId)
            .put("name", relativeName)
            .put("size", plaintextSize)
            .put("sha256", sha256)
            .put("modifiedAt", modifiedAt)
            .toString()
        return EncryptedMediaSyncIndexCodec.encrypt(masterKey, json.toByteArray(Charsets.UTF_8))
    }

    companion object {
        fun decode(masterKey: ByteArray, encrypted: ByteArray): EncryptedMediaObjectMetadata {
            val json = JSONObject(String(EncryptedMediaSyncIndexCodec.decrypt(masterKey, encrypted), Charsets.UTF_8))
            if (json.optInt("v", -1) != 1) throw SecurityException("不支持的媒体索引版本")
            val result = EncryptedMediaObjectMetadata(
                objectId = json.optString("id"),
                relativeName = json.optString("name"),
                plaintextSize = json.optLong("size", -1L),
                sha256 = json.optString("sha256"),
                modifiedAt = json.optLong("modifiedAt", -1L),
            )
            require(result.objectId.matches(Regex("^[a-f0-9-]{36}$")))
            require(isSafeRelativeName(result.relativeName))
            require(result.plaintextSize >= 0L && result.modifiedAt >= 0L)
            require(result.sha256.matches(Regex("^[a-f0-9]{64}$")))
            return result
        }

        private fun isSafeRelativeName(name: String): Boolean =
            name.isNotBlank() && name.length <= 512 && !name.startsWith('/') &&
                name.split('/').none { it.isBlank() || it == "." || it == ".." } &&
                !name.contains('\\') && name.none { it.code < 0x20 }
    }
}
