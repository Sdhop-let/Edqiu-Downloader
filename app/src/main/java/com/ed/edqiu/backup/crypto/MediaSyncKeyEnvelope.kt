package com.ed.edqiu.backup.crypto

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable key envelope for encrypted media sync; passphrase is never serialized. */
object MediaSyncKeyEnvelope {
    private const val MAGIC = 0x4544514B // EDQK
    private const val VERSION = 1
    private const val ITERATIONS = 310_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val MASTER_KEY_BYTES = 32
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + NONCE_BYTES

    data class Created(val envelope: ByteArray, val masterKey: ByteArray)

    fun create(passphrase: String, random: SecureRandom = SecureRandom()): Created {
        require(passphrase.length >= 6) { "恢复口令至少 6 位" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = header(salt, nonce)
        val wrappingKey = derive(passphrase, salt)
        val masterKey = ByteArray(MASTER_KEY_BYTES).also(random::nextBytes)
        val encryptedMaster = cipher(Cipher.ENCRYPT_MODE, wrappingKey, nonce, header).doFinal(masterKey)
        wrappingKey.fill(0)
        return Created(header + encryptedMaster, masterKey)
    }

    fun unlock(passphrase: String, envelope: ByteArray): ByteArray {
        if (envelope.size != HEADER_BYTES + MASTER_KEY_BYTES + TAG_BITS / 8) {
            throw SecurityException("同步密钥包长度无效")
        }
        val input = ByteBuffer.wrap(envelope)
        if (input.int != MAGIC) throw SecurityException("同步密钥包格式不识别")
        val version = input.get().toInt() and 0xff
        if (version != VERSION) throw SecurityException("不支持的同步密钥包版本：$version")
        val iterations = input.int
        if (iterations !in 100_000..2_000_000) throw SecurityException("同步密钥 KDF 参数非法")
        val salt = ByteArray(SALT_BYTES).also(input::get)
        val nonce = ByteArray(NONCE_BYTES).also(input::get)
        val header = header(iterations, salt, nonce)
        val wrappingKey = derive(passphrase, salt, iterations)
        return try {
            cipher(Cipher.DECRYPT_MODE, wrappingKey, nonce, header)
                .doFinal(envelope.copyOfRange(HEADER_BYTES, envelope.size))
                .also { if (it.size != MASTER_KEY_BYTES) throw SecurityException("同步密钥损坏") }
        } catch (error: Exception) {
            throw SecurityException("恢复口令错误或同步密钥包已损坏", error)
        } finally {
            wrappingKey.fill(0)
        }
    }

    private fun derive(passphrase: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun header(salt: ByteArray, nonce: ByteArray): ByteArray = header(ITERATIONS, salt, nonce)

    private fun header(iterations: Int, salt: ByteArray, nonce: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES).putInt(MAGIC).put(VERSION.toByte()).putInt(iterations)
            .put(salt).put(nonce).array()

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(aad)
        }
}
