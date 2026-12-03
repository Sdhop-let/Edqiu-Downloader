package com.ed.edqiu.backup.crypto

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Versioned, independently authenticated chunk format for WebDAV media objects.
 * Each ciphertext file is fully finalized before upload; transport-level resume therefore resumes
 * the exact same ciphertext bytes instead of appending newly randomized encryption output.
 *
 * Layout: magic/version/iterations/salt/nonce-prefix/plain-size/chunk-size/header-HMAC, then for
 * each chunk: 4-byte plaintext length + AES-GCM(ciphertext, 128-bit tag). The HMAC authenticates
 * even the empty-file header; chunk AAD binds header, index and chunk length. A truncated file,
 * reordered chunk or modified header fails closed before caller should publish the plaintext.
 */
object EncryptedMediaFileCodec {
    private const val MAGIC = 0x4544514D // EDQM
    private const val VERSION = 1
    private const val ITERATIONS = 210_000
    private const val CHUNK_SIZE = 1024 * 1024
    private const val SALT_SIZE = 16
    private const val NONCE_PREFIX_SIZE = 8
    private const val TAG_BYTES = 16
    private const val KEY_BYTES = 64 // AES-256 key + HMAC-SHA256 header key
    private const val GCM_TAG_BITS = TAG_BYTES * 8

    fun encryptFile(
        passphrase: String,
        source: File,
        target: File,
        onProgress: (Long) -> Unit = {},
    ) {
        require(passphrase.isNotEmpty()) { "恢复口令不能为空" }
        encryptFileInternal(source, target, ITERATIONS, onProgress) { salt -> derive(passphrase, salt, ITERATIONS) }
    }

    /** Encrypt using an already-unwrapped random master key (no per-file PBKDF2 cost). */
    fun encryptFileWithMasterKey(
        masterKey: ByteArray,
        source: File,
        target: File,
        onProgress: (Long) -> Unit = {},
    ) {
        require(masterKey.size == 32) { "同步主密钥长度无效" }
        encryptFileInternal(source, target, 0, onProgress) { salt -> deriveSubkeys(masterKey, salt) }
    }

    private fun encryptFileInternal(
        source: File,
        target: File,
        iterations: Int,
        onProgress: (Long) -> Unit,
        keyForSalt: (ByteArray) -> ByteArray,
    ) {
        require(source.isFile) { "待加密文件不存在" }
        target.parentFile?.mkdirs()
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val noncePrefix = ByteArray(NONCE_PREFIX_SIZE).also(SecureRandom()::nextBytes)
        val key = keyForSalt(salt)
        val header = header(iterations, salt, noncePrefix, source.length())
        val headerMac = hmac(key.copyOfRange(32, 64), header)
        try {
            DataOutputStream(FileOutputStream(target)).use { output ->
                output.write(header)
                output.write(headerMac)
                FileInputStream(source).use { input ->
                    val buffer = ByteArray(CHUNK_SIZE)
                    var index = 0
                    var total = 0L
                    while (true) {
                        val count = readChunk(input, buffer)
                        if (count == 0) break
                        require(index >= 0) { "文件分块数量超出格式限制" }
                        output.writeInt(count)
                        output.write(encryptChunk(key, noncePrefix, header, index, count, buffer, count))
                        total += count
                        index++
                        onProgress(total)
                    }
                    check(total == source.length()) { "源文件在加密过程中发生变化" }
                }
            }
        } catch (error: Throwable) {
            target.delete()
            throw error
        } finally {
            key.fill(0)
        }
    }

    /** Decrypts a passphrase-derived file to a caller-owned temp file. */
    fun decryptFile(passphrase: String, source: File, target: File, onProgress: (Long) -> Unit = {}) {
        require(passphrase.isNotEmpty()) { "恢复口令不能为空" }
        decryptFileInternal(source, target, onProgress) { iterations, salt ->
            if (iterations !in 100_000..2_000_000) throw IllegalArgumentException("媒体加密 KDF 参数非法")
            derive(passphrase, salt, iterations)
        }
    }

    /** Decrypts a master-key mode file to temp; callers must verify hash before publishing it. */
    fun decryptFileWithMasterKey(masterKey: ByteArray, source: File, target: File, onProgress: (Long) -> Unit = {}) {
        require(masterKey.size == 32) { "同步主密钥长度无效" }
        decryptFileInternal(source, target, onProgress) { iterations, salt ->
            if (iterations != 0) throw IllegalArgumentException("媒体文件不是主密钥模式")
            deriveSubkeys(masterKey, salt)
        }
    }

    private fun decryptFileInternal(
        source: File,
        target: File,
        onProgress: (Long) -> Unit,
        keyForHeader: (Int, ByteArray) -> ByteArray,
    ) {
        target.parentFile?.mkdirs()
        try {
            DataInputStream(FileInputStream(source)).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) throw IllegalArgumentException("不是加密媒体文件")
                val version = input.readUnsignedByte()
                if (version != VERSION) throw IllegalArgumentException("不支持的媒体加密格式版本：$version")
                val iterations = input.readInt()
                val salt = ByteArray(SALT_SIZE).also(input::readFully)
                val noncePrefix = ByteArray(NONCE_PREFIX_SIZE).also(input::readFully)
                val plainSize = input.readLong()
                val chunkSize = input.readInt()
                if (plainSize < 0 || chunkSize != CHUNK_SIZE) throw IllegalArgumentException("媒体加密头非法")
                val header = header(iterations, salt, noncePrefix, plainSize)
                val key = keyForHeader(iterations, salt)
                try {
                    val storedMac = ByteArray(32).also(input::readFully)
                    if (!MessageDigest.isEqual(storedMac, hmac(key.copyOfRange(32, 64), header))) {
                        throw SecurityException("恢复口令错误或加密媒体头损坏")
                    }
                    FileOutputStream(target).use { output ->
                        var remaining = plainSize
                        var index = 0
                        var total = 0L
                        while (remaining > 0L) {
                            val length = try { input.readInt() } catch (e: EOFException) {
                                throw SecurityException("加密媒体文件被截断", e)
                            }
                            val expected = minOf(CHUNK_SIZE.toLong(), remaining).toInt()
                            if (length != expected) throw SecurityException("加密媒体分块长度无效")
                            val ciphertext = ByteArray(length + TAG_BYTES).also(input::readFully)
                            val plain = decryptChunk(key, noncePrefix, header, index, length, ciphertext)
                            output.write(plain)
                            remaining -= length
                            total += length
                            index++
                            onProgress(total)
                        }
                        if (input.read() != -1) throw SecurityException("加密媒体文件含有多余数据")
                        output.fd.sync()
                    }
                } finally {
                    key.fill(0)
                }
            }
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
    }

    private fun readChunk(input: FileInputStream, buffer: ByteArray): Int {
        var count = 0
        while (count < buffer.size) {
            val read = input.read(buffer, count, buffer.size - count)
            if (read < 0) break
            count += read
        }
        return count
    }

    private fun derive(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /** HKDF-like domain-separated per-object keys from an already random master key and object salt. */
    private fun deriveSubkeys(masterKey: ByteArray, salt: ByteArray): ByteArray {
        val encryption = hmac(masterKey, "EDQM-v1-encryption".toByteArray(Charsets.US_ASCII) + salt)
        val authentication = hmac(masterKey, "EDQM-v1-header-authentication".toByteArray(Charsets.US_ASCII) + salt)
        return try { encryption + authentication } finally {
            encryption.fill(0)
            authentication.fill(0)
        }
    }

    private fun header(iterations: Int, salt: ByteArray, noncePrefix: ByteArray, plainSize: Long): ByteArray =
        java.nio.ByteBuffer.allocate(4 + 1 + 4 + SALT_SIZE + NONCE_PREFIX_SIZE + 8 + 4)
            .putInt(MAGIC).put(VERSION.toByte()).putInt(iterations)
            .put(salt).put(noncePrefix).putLong(plainSize).putInt(CHUNK_SIZE).array()

    private fun hmac(key: ByteArray, input: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(input)
        }

    private fun nonce(prefix: ByteArray, index: Int): ByteArray =
        prefix + java.nio.ByteBuffer.allocate(4).putInt(index).array()

    private fun aad(header: ByteArray, index: Int, length: Int): ByteArray =
        header + java.nio.ByteBuffer.allocate(8).putInt(index).putInt(length).array()

    private fun encryptChunk(key: ByteArray, prefix: ByteArray, header: ByteArray, index: Int, length: Int, bytes: ByteArray, count: Int): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, prefix, header, index, length).doFinal(bytes, 0, count)

    private fun decryptChunk(key: ByteArray, prefix: ByteArray, header: ByteArray, index: Int, length: Int, bytes: ByteArray): ByteArray =
        try {
            cipher(Cipher.DECRYPT_MODE, key, prefix, header, index, length).doFinal(bytes)
        } catch (error: Exception) {
            throw SecurityException("加密媒体校验失败（口令错误或文件损坏）", error)
        }

    private fun cipher(mode: Int, key: ByteArray, prefix: ByteArray, header: ByteArray, index: Int, length: Int): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key.copyOfRange(0, 32), "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce(prefix, index)))
            updateAAD(aad(header, index, length))
        }
}
