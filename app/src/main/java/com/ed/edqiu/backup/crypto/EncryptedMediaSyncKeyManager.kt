package com.ed.edqiu.backup.crypto

import com.ed.edqiu.data.preferences.MediaSyncKeyStore

/**
 * Links the portable recovery-passphrase envelope to the device-local Keystore wrapper.
 * The caller is responsible for obtaining/persisting the envelope remotely before enabling sync.
 */
class EncryptedMediaSyncKeyManager(private val localStore: MediaSyncKeyStore) {
    /** First-device setup. Call only after confirming there is no existing remote key envelope. */
    fun initialize(passphrase: String): ByteArray {
        check(!localStore.hasKey()) { "本机已初始化媒体加密密钥；为防密钥轮换导致数据不可读，拒绝重建" }
        val created = MediaSyncKeyEnvelope.create(passphrase)
        return try {
            localStore.store(created.masterKey)
            created.envelope
        } finally {
            created.masterKey.fill(0)
        }
    }

    /** New-device setup after fetching the remote envelope; wrong passphrase never mutates storage. */
    fun unlock(passphrase: String, envelope: ByteArray) {
        val masterKey = MediaSyncKeyEnvelope.unlock(passphrase, envelope)
        try {
            localStore.store(masterKey)
        } finally {
            masterKey.fill(0)
        }
    }

    /** Returns caller-owned key bytes. Caller must clear them in a finally block. */
    fun loadForOperation(): ByteArray =
        localStore.load() ?: throw IllegalStateException("媒体同步密钥未解锁，请输入恢复口令解锁网盘密钥包")
}
