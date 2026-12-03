package com.ed.edqiu.backup.crypto

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Authenticated encryption for the remote media-name/hash index; payload is opaque JSON bytes. */
object EncryptedMediaSyncIndexCodec {
    private const val MAGIC = 0x45445149 // EDQI
    private const val VERSION = 1
    private const val NONCE_BYTES = 12
    private const val KEY_BYTES = 32
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 4 + 1 + NONCE_BYTES

    fun encrypt(masterKey: ByteArray, plaintext: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(masterKey.size == KEY_BYTES) { "同步主密钥长度无效" }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = header(nonce)
        val cipher = cipher(Cipher.ENCRYPT_MODE, masterKey, nonce, header)
        return header + cipher.doFinal(plaintext)
    }

    fun decrypt(masterKey: ByteArray, payload: ByteArray): ByteArray {
        require(masterKey.size == KEY_BYTES) { "同步主密钥长度无效" }
        if (payload.size < HEADER_BYTES + TAG_BITS / 8) throw SecurityException("同步索引过短")
        val input = ByteBuffer.wrap(payload, 0, HEADER_BYTES)
        if (input.int != MAGIC) throw SecurityException("同步索引格式不识别")
        val version = input.get().toInt() and 0xff
        if (version != VERSION) throw SecurityException("不支持的同步索引版本：$version")
        val nonce = ByteArray(NONCE_BYTES).also(input::get)
        val header = header(nonce)
        return try {
            cipher(Cipher.DECRYPT_MODE, masterKey, nonce, header)
                .doFinal(payload.copyOfRange(HEADER_BYTES, payload.size))
        } catch (error: Exception) {
            throw SecurityException("同步索引认证失败（恢复口令错误或数据被篡改）", error)
        }
    }

    private fun header(nonce: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES).putInt(MAGIC).put(VERSION.toByte()).put(nonce).array()

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(aad)
        }
}
