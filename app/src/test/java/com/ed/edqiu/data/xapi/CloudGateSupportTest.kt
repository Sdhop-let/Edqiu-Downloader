package com.ed.edqiu.data.xapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * 云控门禁支撑单测（E-0.1.3）：加密往返/篡改失败/旧明文兼容/强制更新判定矩阵。
 * 纯 JVM（java.util.Base64）。端到端用例读取仓库真实清单验证「GenEncManifest
 * 产出的密文可被 App 内置密钥解密」——明文永不打印、不落断言消息。
 */
class CloudGateSupportTest {

    private val fallback = "AAAAA-fallback-bearer-CCCCC"

    // ── 加密往返 ──

    @Test
    fun `encrypt-decrypt 往返一致`() {
        val plain = "AAABBBCCC11122233344455566677788899900"
        val enc = CloudGateSupport.encryptManifestValue(plain)
        assertTrue(enc.startsWith("enc1:"))
        assertNotEquals(plain, enc)
        assertEquals(plain, CloudGateSupport.decryptManifestValue(enc))
    }

    @Test
    fun `两次加密密文不同（nonce 唯一）`() {
        val plain = "nonce-uniqueness-sample-value-0123456789"
        val e1 = CloudGateSupport.encryptManifestValue(plain)
        val e2 = CloudGateSupport.encryptManifestValue(plain)
        assertNotEquals(e1, e2)
        assertEquals(plain, CloudGateSupport.decryptManifestValue(e1))
        assertEquals(plain, CloudGateSupport.decryptManifestValue(e2))
    }

    @Test
    fun `篡改密文解密失败返回 null（AEAD tag 校验）`() {
        val enc = CloudGateSupport.encryptManifestValue("tamper-detection-sample-0123456789")
        val blob = java.util.Base64.getDecoder().decode(enc.removePrefix("enc1:"))
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 0x01).toByte()
        val tampered = "enc1:" + java.util.Base64.getEncoder().encodeToString(blob)
        assertNull(CloudGateSupport.decryptManifestValue(tampered))
    }

    // ── 旧明文兼容 ──

    @Test
    fun `无 enc1 前缀的旧明文原样返回`() {
        val plain = "AAABBBCCC11122233344455566677788899900"
        assertEquals(plain, CloudGateSupport.decryptManifestValue(plain))
        assertFalse(CloudGateSupport.isEncrypted(plain))
    }

    // ── resolveBearer ──

    @Test
    fun `resolveBearer 加密值解密成功`() {
        val plain = "AAABBBCCC11122233344455566677788899900"
        assertEquals(plain, CloudGateSupport.resolveBearer(CloudGateSupport.encryptManifestValue(plain), fallback))
    }

    @Test
    fun `resolveBearer 旧明文兼容`() {
        val plain = "AAABBBCCC11122233344455566677788899900"
        assertEquals(plain, CloudGateSupport.resolveBearer(plain, fallback))
    }

    @Test
    fun `resolveBearer 篡改失败回落默认值`() {
        val enc = CloudGateSupport.encryptManifestValue("bearer-fallback-path-sample-0123456789")
        val blob = java.util.Base64.getDecoder().decode(enc.removePrefix("enc1:"))
        val corrupted = "enc1:" + java.util.Base64.getEncoder().encodeToString(
            blob.copyOfRange(0, blob.size - 4) // 截断破坏
        )
        assertEquals(fallback, CloudGateSupport.resolveBearer(corrupted, fallback))
        assertEquals(fallback, CloudGateSupport.resolveBearer("", fallback))
    }

    // ── 强制更新判定矩阵 ──

    @Test
    fun `shouldForceUpdate 判定矩阵`() {
        assertFalse(CloudGateSupport.shouldForceUpdate(0, 102)) // 0=未启用
        assertFalse(CloudGateSupport.shouldForceUpdate(-5, 102)) // 负数防御
        assertFalse(CloudGateSupport.shouldForceUpdate(103, 103)) // 相等=已是新版
        assertFalse(CloudGateSupport.shouldForceUpdate(102, 103)) // 门槛低于当前
        assertTrue(CloudGateSupport.shouldForceUpdate(103, 102)) // 门槛高于当前→强制
        assertTrue(CloudGateSupport.shouldForceUpdate(104, 103))
    }

    // ── 端到端：真实清单密文可解 ──

    @Test
    fun `真实清单密文端到端可解且形状合规`() {
        val manifestPath = Path.of("../x_api_manifest.json")
        if (!Files.exists(manifestPath)) return // 构建环境无仓库文件时跳过
        val manifest = Files.readString(manifestPath)
        val regex = Regex("\"bearer\": \"(enc1:[^\"]+)\"")
        val match = regex.find(manifest) ?: throw AssertionError("清单 bearer 非 enc1 形态")
        val plain = CloudGateSupport.decryptManifestValue(match.groupValues[1])
        assertNotNull("真实清单 bearer 解密失败（密钥或密文不一致）", plain)
        // 形状断言：符合 bearer 形状（不打印明文本身）
        assertTrue("解密明文不符合 bearer 形状", Regex("^[A-Za-z0-9%_-]{30,}$").matches(plain!!))
    }
}
