package com.ed.edqiu.data.xapi

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 云控门禁支撑（E-0.1.3，2026-11-29）：
 * - 云控清单（x_api_manifest.json，GitHub raw 公开托管）中的敏感值（bearer）
 *   改为 AES-256-GCM 加密下发：`enc1:<base64(nonce||ciphertext)>` 前缀标记，
 *   解密密钥内置本类常量；
 * - minVersionCode 强制更新判定。
 *
 * **安全边界（如实声明）**：密钥随 APK 分发，属**混淆级保护**——目标是公开仓库
 * 不再明文躺敏感值（防爬取/防伸手党），防不了逆向提取密钥；bearer 本身是 X
 * 前端公开常量（非账号机密），此加密为收敛公开面而非保护账号凭据。
 *
 * 兼容性：无 `enc1:` 前缀的旧明文值继续生效（向后兼容），解密失败回落默认值。
 * 纯 JVM 实现（java.util.Base64，API 33 全支持），单测无 Robolectric 依赖。
 */
object CloudGateSupport {

    /** 加密值前缀（v1 = AES-256-GCM，12B nonce 前缀）。 */
    const val ENC_PREFIX = "enc1:"

    /**
     * 云控值解密密钥（base64，32B = AES-256）。
     * 生成方式：`python -c "import base64,os;print(base64.b64encode(os.urandom(32)).decode())"`
     * 轮换：更换本常量 + 重新加密下发清单，旧值（旧密钥）解密失败自动回落默认值。
     */
    private const val KEY_B64 = "ddh67vxADUZzpsgw86JB9tA2lmIdjbK15Mxyb+oehNg="

    private val keyBytes: ByteArray by lazy {
        Base64.getDecoder().decode(KEY_B64)
    }

    /** 云控值是否为加密形态。 */
    fun isEncrypted(value: String): Boolean = value.startsWith(ENC_PREFIX)

    /**
     * 解密 `enc1:` 前缀的云控值。
     * @return 明文；非加密形态返回原值；解密失败返回 null（调用方回落默认值，不抛）。
     */
    fun decryptManifestValue(value: String): String? {
        if (!isEncrypted(value)) return value
        return runCatching {
            val blob = Base64.getDecoder().decode(value.removePrefix(ENC_PREFIX))
            aesGcmDecrypt(blob)
        }.getOrNull()
    }

    /**
     * 加密云控值（生成新 manifest 用；App 内对称实现便于往返单测）。
     * @return `enc1:<base64(nonce||ciphertext)>`
     */
    fun encryptManifestValue(plain: String): String =
        ENC_PREFIX + Base64.getEncoder().encodeToString(aesGcmEncrypt(plain.toByteArray(Charsets.UTF_8)))

    /**
     * bearer 解析：加密形态解密、旧明文兼容、失败/空白回落默认值。
     * 永不返回空白（bearer 为下载链路必需头）。
     */
    fun resolveBearer(raw: String, fallback: String): String {
        val decrypted = decryptManifestValue(raw)
        return decrypted?.takeIf { it.isNotBlank() } ?: fallback
    }

    /**
     * 强制更新判定（纯函数）：清单 minVersionCode > 当前 versionCode 时需要强制更新。
     * minVersionCode <= 0 视为未启用。
     */
    fun shouldForceUpdate(minVersionCode: Int, currentVersionCode: Int): Boolean =
        minVersionCode > 0 && currentVersionCode < minVersionCode

    /**
     * 强更门槛合并（纯函数，可单测；2026-11-29 cloud_config.json 引入）：
     * - cloud_config.json 已成功落盘 → 以其 forceUpdate 为权威（enabled=false → 0 = 关闭，
     *   作者云控关强更；enabled=true → 门槛值，0 同样 = 关闭）；
     * - 从未落盘 → 回退旧清单 minVersionCode（E-0.1.3 存量客户端行为不变）。
     */
    fun effectiveForceMinVersionCode(
        cloudFetched: Boolean,
        cloudEnabled: Boolean,
        cloudMinVersionCode: Int,
        legacyMinVersionCode: Int,
    ): Int = when {
        !cloudFetched -> legacyMinVersionCode
        !cloudEnabled -> 0
        else -> cloudMinVersionCode
    }

    // ---------------- AES-GCM 内核（与 BackupCrypto 同款参数风格） ----------------

    private fun aesGcmEncrypt(plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        val ct = cipher.doFinal(plain)
        return nonce + ct
    }

    private fun aesGcmDecrypt(blob: ByteArray): String {
        require(blob.size > 12) { "密文过短" }
        val nonce = blob.copyOfRange(0, 12)
        val ct = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }
}
