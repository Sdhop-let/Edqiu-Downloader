package com.ed.edqiu.data.preferences

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local wrapping for the random media master key. The recovery passphrase is never stored. */
class MediaSyncKeyStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)

    fun hasKey(): Boolean = prefs.contains(KEY_WRAPPED)

    /** Wrap master key with a non-exportable AndroidKeyStore AES-GCM key; fails closed. */
    fun store(masterKey: ByteArray) {
        require(masterKey.size == MASTER_KEY_BYTES) { "同步主密钥长度无效" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(masterKey)
        check(iv.size == IV_BYTES) { "AndroidKeyStore 返回了非法 IV" }
        check(prefs.edit().putString(KEY_WRAPPED, Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)).commit()) {
            "无法保存本机加密同步密钥"
        }
    }

    /** Returns a fresh key byte array; caller must zero it after use. */
    fun load(): ByteArray? {
        val encoded = prefs.getString(KEY_WRAPPED, null) ?: return null
        val bytes = try { Base64.decode(encoded, Base64.NO_WRAP) } catch (error: Exception) {
            throw IllegalStateException("本机加密同步密钥数据损坏", error)
        }
        if (bytes.size <= IV_BYTES) throw IllegalStateException("本机加密同步密钥数据不完整")
        val key = getExistingKey() ?: throw IllegalStateException("本机密钥库不可用，需使用恢复口令重新解锁")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes.copyOfRange(0, IV_BYTES)))
        return cipher.doFinal(bytes.copyOfRange(IV_BYTES, bytes.size)).also {
            if (it.size != MASTER_KEY_BYTES) throw IllegalStateException("本机主密钥长度无效")
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_WRAPPED).commit()
        KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
    }

    private fun getExistingKey(): SecretKey? {
        val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun getOrCreateKey(): SecretKey = getExistingKey() ?: run {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "edqiu_media_sync_master"
        private const val KEY_WRAPPED = "media_sync_wrapped_master_v1"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MASTER_KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
