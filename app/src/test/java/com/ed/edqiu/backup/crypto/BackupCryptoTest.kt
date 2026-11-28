package com.ed.edqiu.backup.crypto

import com.ed.edqiu.backup.manifest.BackupCryptoConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 阶段 6 客户端加密往返测试（纯 JVM，javax.crypto 内置）。
 */
class BackupCryptoTest {

    private val passphrase = "correct-horse-battery"

    @Test
    fun `KDF 参数固定（任务书 9-3 锚点）`() {
        assertEquals(210_000, BackupCryptoConstants.PBKDF2_ITERATIONS)
        assertEquals(16, BackupCryptoConstants.SALT_LENGTH)
        assertEquals(256, BackupCryptoConstants.KEY_LENGTH_BITS)
        assertEquals(12, BackupCryptoConstants.NONCE_LENGTH)
        assertEquals(1, BackupCryptoConstants.FORMAT_VERSION)
        // 头部结构：magic 4B + version 1B + iters 4B + salt 16B + nonce 12B = 37B
        val payload = BackupCrypto.encrypt(passphrase, "x".toByteArray())
        assertEquals(37, 9 + BackupCryptoConstants.SALT_LENGTH + BackupCryptoConstants.NONCE_LENGTH)
        assertTrue(payload.size > 37)
    }

    @Test
    fun `字节加密解密往返`() {
        val plaintext = "收件箱数据 {\"activeLinks\": []}".toByteArray(Charsets.UTF_8)
        val decrypted = BackupCrypto.decrypt(passphrase, BackupCrypto.encrypt(passphrase, plaintext))
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun `文件流式加密解密往返`() {
        val dir = Files.createTempDirectory("eqb-test").toFile()
        val plain = File(dir, "plain.json")
        val encrypted = File(dir, "bundle.eqb")
        val decrypted = File(dir, "restored.json")
        val content = "x".repeat(200_000) + "中文内容"
        plain.writeText(content, Charsets.UTF_8)
        BackupCrypto.encryptFile(passphrase, plain, encrypted)
        BackupCrypto.decryptFile(passphrase, encrypted, decrypted)
        assertEquals(content, decrypted.readText(Charsets.UTF_8))
        assertNotEquals(content, encrypted.readText(Charsets.US_ASCII))
    }

    @Test
    fun `错误口令解密失败（AEAD tag 校验，不静默）`() {
        val payload = BackupCrypto.encrypt(passphrase, "secret".toByteArray())
        assertThrows(BackupPassphraseException::class.java) {
            BackupCrypto.decrypt("wrong-passphrase", payload)
        }
    }

    @Test
    fun `密文篡改检测失败（AAD 绑定头部）`() {
        val payload = BackupCrypto.encrypt(passphrase, "secret".toByteArray())
        val tampered = payload.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        assertThrows(BackupPassphraseException::class.java) {
            BackupCrypto.decrypt(passphrase, tampered)
        }
        // 参数置换（迭代次数位翻转）也应失败
        val tamperedHeader = payload.copyOf().also { it[5] = (it[5].toInt() xor 0x01).toByte() }
        assertThrows(BackupPassphraseException::class.java) {
            BackupCrypto.decrypt(passphrase, tamperedHeader)
        }
    }

    @Test
    fun `magic 与格式版本校验`() {
        val payload = BackupCrypto.encrypt(passphrase, "x".toByteArray())
        assertEquals("EDQB", String(payload.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals(1, payload[4].toInt() and 0xFF)
        val wrongMagic = payload.copyOf().also { it[0] = 'X'.code.toByte() }
        assertThrows(BackupPassphraseException::class.java) {
            BackupCrypto.decrypt(passphrase, wrongMagic)
        }
    }

    @Test
    fun `nonce 随机不重复（同明文两次加密密文不同）`() {
        val plaintext = "same".toByteArray()
        val a = BackupCrypto.encrypt(passphrase, plaintext)
        val b = BackupCrypto.encrypt(passphrase, plaintext)
        assertFalse(a.contentEquals(b))
        // 但两者都能正确解密
        assertArrayEquals(plaintext, BackupCrypto.decrypt(passphrase, a))
        assertArrayEquals(plaintext, BackupCrypto.decrypt(passphrase, b))
    }

    @Test
    fun `verifier 存储往返 - 口令验证通过`() {
        val store = BackupCrypto.newVerifierStore(passphrase)
        assertTrue(store.startsWith("eqk:v1:"))
        assertTrue(BackupCrypto.verifyPassphrase(passphrase, store))
        assertFalse(BackupCrypto.verifyPassphrase("not-the-passphrase", store))
        assertFalse(BackupCrypto.verifyPassphrase("", store))
    }

    @Test
    fun `verifier 存储不含口令明文`() {
        val store = BackupCrypto.newVerifierStore(passphrase)
        assertFalse(store.contains(passphrase))
        // 存储串只含 hex 字符
        val hex = store.removePrefix("eqk:v1:").replace(":", "")
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(64, hex.length) // salt 16B=32hex + verifier 16B=32hex（hex 编码 2 字符/字节）
    }

    @Test
    fun `存储串格式不符返回 null`() {
        assertTrue(BackupCrypto.parseStore("garbage") == null)
        assertTrue(BackupCrypto.parseStore("eqk:v2:00:00") == null)
        assertTrue(BackupCrypto.parseStore("eqk:v1:zz:00") == null)
    }
}
