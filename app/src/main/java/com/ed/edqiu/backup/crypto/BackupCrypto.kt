package com.ed.edqiu.backup.crypto

import com.ed.edqiu.backup.manifest.BackupCryptoConstants
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 阶段 6 客户端加密（任务书 9.3；设计文档 PHASE6_BACKUP_DESIGN.md §2）。
 *
 * - 算法：AES-256-GCM（javax.crypto 内置，零新依赖）；nonce 12B SecureRandom，
 *   tag 128bit；**不自造加密协议**。
 * - KDF：PBKDF2-HMAC-SHA256，210_000 迭代 + 16B 随机盐，输出 48B =
 *   前 32B AES key + 后 16B verifier（Argon2 需第三方依赖违反零依赖原则；迭代次数
 *   随头版本化，未来可无损升级）。
 * - 恢复口令是唯一跨机信任根：口令本身不落盘，本机只存 salt + verifier
 *   （[storeFormat]/[parseStore]），验证走常数时间 [MessageDigest.isEqual]。
 *   Keystore 单机不可导出，对换机恢复无意义，不参与加密备份。
 * - 文件头版本化（decrypt 自描述）：
 *   `magic "EDQB"(4B) | formatVer(1B) | kdfIters(4B BE) | salt(16B) | nonce(12B) | GCM 密文`
 *   AAD = 头部全部字节（参数与密文绑定，防篡改/参数置换）。
 * - 错误口令 → GCM tag 校验失败 → 抛 [BackupPassphraseException]，绝不静默。
 */
object BackupCrypto {

    private const val MAGIC = "EDQB"
    private const val HEADER_FIXED_LENGTH = 4 + 1 + 4 // magic + version + iters
    private const val GCM_TAG_BITS = 128
    private const val KDF_OUTPUT_BYTES = 48 // 32B key + 16B verifier

    /** 头长度 = 固定段 + salt + nonce。 */
    private fun headerLength(): Int = HEADER_FIXED_LENGTH + BackupCryptoConstants.SALT_LENGTH + BackupCryptoConstants.NONCE_LENGTH

    // ---------------- 口令派生（KDF） ----------------

    /** PBKDF2 派生 48B：前 32B AES key，后 16B verifier。 */
    private fun derive(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KDF_OUTPUT_BYTES * 8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** 由口令 + 头参数构造 GCM Cipher（AAD 绑定头部字节）。 */
    private fun gcmCipher(mode: Int, keyBytes: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher
    }

    // ---------------- 加密 / 解密（字节与文件流） ----------------

    /**
     * 加密字节数组 → 带 .eqb 头的完整密文。
     * 头内随机生成 salt/nonce，迭代次数取 [BackupCryptoConstants.PBKDF2_ITERATIONS]。
     */
    fun encrypt(passphrase: String, plaintext: ByteArray): ByteArray {
        require(passphrase.isNotEmpty()) { "恢复口令不能为空" }
        val random = SecureRandom()
        val salt = ByteArray(BackupCryptoConstants.SALT_LENGTH).also(random::nextBytes)
        val nonce = ByteArray(BackupCryptoConstants.NONCE_LENGTH).also(random::nextBytes)
        val iterations = BackupCryptoConstants.PBKDF2_ITERATIONS
        val header = buildHeader(iterations, salt, nonce)
        val derived = derive(passphrase.toCharArray(), salt, iterations)
        val key = derived.copyOfRange(0, BackupCryptoConstants.KEY_LENGTH_BITS / 8)
        val cipher = gcmCipher(Cipher.ENCRYPT_MODE, key, nonce, header)
        return header + cipher.doFinal(plaintext)
    }

    /**
     * 解密带头的密文 → 明文。头部参数自描述（版本化封装）。
     *
     * @throws BackupPassphraseException 口令错误（GCM tag 校验失败）或密文损坏
     */
    fun decrypt(passphrase: String, payload: ByteArray): ByteArray {
        val header = parseHeader(payload)
        val iterations = header.iterations
        val derived = derive(passphrase.toCharArray(), header.salt, iterations)
        val key = derived.copyOfRange(0, BackupCryptoConstants.KEY_LENGTH_BITS / 8)
        val cipher = runCatching {
            gcmCipher(Cipher.DECRYPT_MODE, key, header.nonce, payload.copyOfRange(0, headerLength()))
        }.getOrElse { throw BackupPassphraseException("备份密文头损坏", it) }
        val ciphertext = payload.copyOfRange(headerLength(), payload.size)
        return runCatching { cipher.doFinal(ciphertext) }.getOrElse {
            throw BackupPassphraseException("恢复口令错误或备份文件已损坏", it)
        }
    }

    /** 文件流式加密（明文文件 → .eqb 密文文件），大文件不整载。 */
    fun encryptFile(passphrase: String, plainFile: File, targetFile: File) {
        require(passphrase.isNotEmpty()) { "恢复口令不能为空" }
        val random = SecureRandom()
        val salt = ByteArray(BackupCryptoConstants.SALT_LENGTH).also(random::nextBytes)
        val nonce = ByteArray(BackupCryptoConstants.NONCE_LENGTH).also(random::nextBytes)
        val iterations = BackupCryptoConstants.PBKDF2_ITERATIONS
        val header = buildHeader(iterations, salt, nonce)
        val derived = derive(passphrase.toCharArray(), salt, iterations)
        val key = derived.copyOfRange(0, BackupCryptoConstants.KEY_LENGTH_BITS / 8)
        val cipher = gcmCipher(Cipher.ENCRYPT_MODE, key, nonce, header)
        targetFile.outputStream().use { out ->
            out.write(header)
            CipherOutputStream2(out, cipher).use { output ->
                copyStream(plainFile.inputStream(), output)
            }
        }
    }

    /** 文件流式解密（.eqb 密文文件 → 明文文件）。 */
    fun decryptFile(passphrase: String, encryptedFile: File, targetFile: File) {
        val payloadHeader = ByteArray(headerLength())
        encryptedFile.inputStream().use { input ->
            var read = 0
            while (read < payloadHeader.size) {
                val n = input.read(payloadHeader, read, payloadHeader.size - read)
                if (n < 0) throw BackupPassphraseException("备份文件不完整（头部截断）")
                read += n
            }
            val parsed = parseHeader(payloadHeader)
            val derived = derive(passphrase.toCharArray(), parsed.salt, parsed.iterations)
            val key = derived.copyOfRange(0, BackupCryptoConstants.KEY_LENGTH_BITS / 8)
            val cipher = gcmCipher(Cipher.DECRYPT_MODE, key, parsed.nonce, payloadHeader)
            targetFile.outputStream().use { out ->
                CipherInputStream2(input, cipher).use { src -> copyStream(src, out) }
            }
        }
    }

    // ---------------- 口令 verifier（口令不落盘：只存 salt + verifier） ----------------

    /**
     * 生成口令存储串 `eqk:v1:<saltHex>:<verifierHex>`（口令本身不落盘）。
     * verifier = PBKDF2 输出的后 16B（与 AES key 同源不同段）。
     */
    fun newVerifierStore(passphrase: String, random: SecureRandom = SecureRandom()): String {
        val salt = ByteArray(BackupCryptoConstants.SALT_LENGTH).also(random::nextBytes)
        val derived = derive(passphrase.toCharArray(), salt, BackupCryptoConstants.PBKDF2_ITERATIONS)
        val verifier = derived.copyOfRange(
            BackupCryptoConstants.KEY_LENGTH_BITS / 8,
            BackupCryptoConstants.KEY_LENGTH_BITS / 8 + BackupCryptoConstants.VERIFIER_LENGTH,
        )
        return storeFormat(salt, verifier)
    }

    /** 验证口令是否与已存 verifier 匹配（常数时间比较）。 */
    fun verifyPassphrase(passphrase: String, store: String): Boolean {
        val parsed = parseStore(store) ?: return false
        val derived = derive(passphrase.toCharArray(), parsed.salt, BackupCryptoConstants.PBKDF2_ITERATIONS)
        val verifier = derived.copyOfRange(
            BackupCryptoConstants.KEY_LENGTH_BITS / 8,
            BackupCryptoConstants.KEY_LENGTH_BITS / 8 + BackupCryptoConstants.VERIFIER_LENGTH,
        )
        return MessageDigest.isEqual(parsed.verifier, verifier)
    }

    /** 存储串格式：`eqk:v1:<saltHex>:<verifierHex>`。 */
    fun storeFormat(salt: ByteArray, verifier: ByteArray): String =
        "eqk:v1:" + salt.joinToString("") { "%02x".format(it) } +
            ":" + verifier.joinToString("") { "%02x".format(it) }

    /** 解析存储串；格式不符返回 null。 */
    fun parseStore(store: String): StoreEntry? {
        val parts = store.split(':')
        if (parts.size != 4 || parts[0] != "eqk" || parts[1] != "v1") return null
        val salt = parts[2].chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        val verifier = parts[3].chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        if (salt.size != BackupCryptoConstants.SALT_LENGTH ||
            verifier.size != BackupCryptoConstants.VERIFIER_LENGTH
        ) return null
        return StoreEntry(salt, verifier)
    }

    data class StoreEntry(val salt: ByteArray, val verifier: ByteArray)

    // ---------------- 头部编解码 ----------------

    private fun buildHeader(iterations: Int, salt: ByteArray, nonce: ByteArray): ByteArray =
        MAGIC.toByteArray(Charsets.US_ASCII) +
            byteArrayOf(BackupCryptoConstants.FORMAT_VERSION.toByte()) +
            byteArrayOf(
                (iterations ushr 24).toByte(),
                (iterations ushr 16).toByte(),
                (iterations ushr 8).toByte(),
                iterations.toByte(),
            ) +
            salt + nonce

    private fun parseHeader(payload: ByteArray): ParsedHeader {
        // decryptFile 传入的是恰好 headerLength() 的头部缓冲（流式：先读头再解密体），
        // 整包调用时 payload 更大——两种调用形态都合法，判定为「不足一个头」即过小。
        if (payload.size < headerLength()) throw BackupPassphraseException("备份文件过小，不是有效的加密备份")
        val magic = String(payload.copyOfRange(0, 4), Charsets.US_ASCII)
        if (magic != MAGIC) throw BackupPassphraseException("备份文件头不识别（magic 不符）")
        val version = payload[4].toInt() and 0xFF
        if (version != BackupCryptoConstants.FORMAT_VERSION) {
            throw BackupPassphraseException("备份格式版本不支持（v$version）")
        }
        val iterations = ((payload[5].toInt() and 0xFF) shl 24) or
            ((payload[6].toInt() and 0xFF) shl 16) or
            ((payload[7].toInt() and 0xFF) shl 8) or
            (payload[8].toInt() and 0xFF)
        if (iterations < 1) throw BackupPassphraseException("备份头 KDF 参数非法")
        val salt = payload.copyOfRange(9, 9 + BackupCryptoConstants.SALT_LENGTH)
        val nonce = payload.copyOfRange(
            9 + BackupCryptoConstants.SALT_LENGTH,
            9 + BackupCryptoConstants.SALT_LENGTH + BackupCryptoConstants.NONCE_LENGTH,
        )
        return ParsedHeader(iterations, salt, nonce)
    }

    private data class ParsedHeader(val iterations: Int, val salt: ByteArray, val nonce: ByteArray)

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }

    /** CipherOutputStream 的最小可用封装（javax.crypto 的同名类在部分 OEM 上行为不一，自带一份）。 */
    private class CipherOutputStream2(
        private val out: OutputStream,
        private val cipher: Cipher,
    ) : OutputStream() {
        override fun write(b: Int) {
            out.write(cipher.update(byteArrayOf(b.toByte())))
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(cipher.update(b, off, len))
        }

        override fun close() {
            try {
                out.write(cipher.doFinal())
            } finally {
                out.close()
            }
        }
    }

    /** CipherInputStream 的最小可用封装。 */
    private class CipherInputStream2(
        private val input: InputStream,
        private val cipher: Cipher,
    ) : InputStream() {
        private var eof = false
        private var buffer: ByteArray = ByteArray(0)
        private var position = 0

        private fun fill(): Boolean {
            if (position < buffer.size) return true
            if (eof) return false
            val chunk = ByteArray(64 * 1024)
            val read = input.read(chunk)
            if (read < 0) {
                buffer = try {
                    cipher.doFinal()
                } catch (error: Exception) {
                    throw BackupPassphraseException("恢复口令错误或备份文件已损坏", error)
                }
                eof = true
                position = 0
                return buffer.isNotEmpty()
            }
            buffer = cipher.update(chunk, 0, read) ?: ByteArray(0)
            position = 0
            return buffer.isNotEmpty() || fill()
        }

        override fun read(): Int {
            if (!fill()) return -1
            return buffer[position++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!fill()) return -1
            val n = minOf(len, buffer.size - position)
            System.arraycopy(buffer, position, b, off, n)
            position += n
            return n
        }
    }
}

/** 口令错误 / 密文损坏（面向用户的中文消息，不含任何敏感中间值）。 */
class BackupPassphraseException(message: String, cause: Throwable? = null) : Exception(message, cause)
