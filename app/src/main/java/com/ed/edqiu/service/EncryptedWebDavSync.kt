package com.ed.edqiu.service

import android.content.Context
import android.os.Environment
import com.ed.edqiu.backup.crypto.EncryptedMediaFileCodec
import com.ed.edqiu.backup.crypto.EncryptedMediaObjectMetadata
import com.ed.edqiu.backup.provider.WebDavCredential
import com.ed.edqiu.backup.provider.WebDavEngine
import com.ed.edqiu.backup.provider.WebDavSyncAbortSignal
import com.ed.edqiu.backup.provider.WebDavSyncPausedSignal
import com.ed.edqiu.data.model.MediaFileTypes
import com.ed.edqiu.data.preferences.CloudSyncPreferences
import com.ed.edqiu.backup.http.runCatchingNotCancelled
import com.ed.edqiu.log.EdqiuLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

/** Encrypted immutable-object sync. Metadata sidecars are committed only after their blob succeeds. */
object EncryptedWebDavSync {
    private const val TAG = "EncryptedWebDavSync"
    private const val KEY_ENVELOPE_NAME = ".edqiu-media-key-v1"
    private const val BLOB_SUFFIX = ".edqm"
    private const val META_SUFFIX = ".edqi"

    /** Reads the portable key envelope from the selected WebDAV account for a new device. */
    suspend fun fetchKeyEnvelope(
        context: Context,
        prefs: CloudSyncPreferences,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatchingNotCancelled {
            val account = prefs.currentAccount()
            require(account.isComplete) { "请先配置 WebDAV 连接" }
            val credential = WebDavCredential(
                account.serverUrl, account.username, account.password,
                if (prefs.providerId == "ctfile") "" else account.remotePath,
            )
            val engine = WebDavEngine { prefs.allowInsecureTls }
            val root = WebDavSyncService.rootUrlOf(engine, credential)
            val keyEntry = engine.listDirectory(root, credential).getOrThrow()
                .firstOrNull { !it.isDir && it.name == KEY_ENVELOPE_NAME }
                ?: error("网盘没有媒体加密密钥包")
            val file = tempFile(context, "key-fetch-${UUID.randomUUID()}")
            try {
                engine.get(engine.buildRemoteUrl(credential, keyEntry.name), credential, file).getOrThrow()
                file.readBytes()
            } finally { file.delete() }
        }
    }

    /** Explicit first-device setup operation; normal sync never creates or rotates this key object. */
    suspend fun publishKeyEnvelope(
        context: Context,
        prefs: CloudSyncPreferences,
        engine: WebDavEngine,
        credential: WebDavCredential,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingNotCancelled {
            val envelope = prefs.mediaSyncKeyEnvelope() ?: error("尚未初始化加密同步密钥")
            requireNotNull(prefs.mediaSyncKeyStore().load()) { "本机媒体密钥未解锁" }.fill(0)
            engine.ensureRemoteDirectories(credential).getOrThrow()
            val root = WebDavSyncService.rootUrlOf(engine, credential)
            val existing = engine.listDirectory(root, credential).getOrThrow()
                .firstOrNull { !it.isDir && it.name == KEY_ENVELOPE_NAME }
            if (existing != null) {
                val downloaded = tempFile(context, "key-check-${UUID.randomUUID()}")
                try {
                    engine.get(engine.buildRemoteUrl(credential, KEY_ENVELOPE_NAME), credential, downloaded).getOrThrow()
                    check(MessageDigest.isEqual(downloaded.readBytes(), envelope)) {
                        "网盘已存在另一把同步密钥；拒绝覆盖以免丢失旧密文"
                    }
                } finally { downloaded.delete() }
                return@runCatchingNotCancelled
            }
            val temp = tempFile(context, "key-publish-${UUID.randomUUID()}")
            try {
                temp.writeBytes(envelope)
                engine.put(engine.buildRemoteUrl(credential, KEY_ENVELOPE_NAME), temp, credential).getOrThrow()
                val verify = tempFile(context, "key-verify-${UUID.randomUUID()}")
                try {
                    engine.get(engine.buildRemoteUrl(credential, KEY_ENVELOPE_NAME), credential, verify).getOrThrow()
                    check(MessageDigest.isEqual(verify.readBytes(), envelope)) { "网盘密钥包上传后复核失败" }
                } finally { verify.delete() }
            } finally { temp.delete() }
        }
    }

    suspend fun sync(
        context: Context,
        prefs: CloudSyncPreferences,
        engine: WebDavEngine,
        credential: WebDavCredential,
        onProgress: (WebDavSyncProgress) -> Unit,
    ): Result<WebDavSyncResult> = withContext(Dispatchers.IO) {
        runCatchingNotCancelled {
            require(prefs.mediaSyncEncryptionEnabled) { "媒体加密同步未启用" }
            val envelope = prefs.mediaSyncKeyEnvelope() ?: error("媒体加密尚未初始化，请在设置中输入恢复口令并初始化网盘密钥")
            val masterKey = prefs.mediaSyncKeyStore().load()
                ?: error("媒体加密密钥尚未解锁，请使用恢复口令解锁网盘密钥包")
            try {
                syncWithKey(context, prefs, engine, credential, envelope, masterKey, onProgress)
            } finally {
                masterKey.fill(0)
            }
        }
    }

    private suspend fun syncWithKey(
        context: Context,
        prefs: CloudSyncPreferences,
        engine: WebDavEngine,
        credential: WebDavCredential,
        keyEnvelope: ByteArray,
        masterKey: ByteArray,
        onProgress: (WebDavSyncProgress) -> Unit,
    ): WebDavSyncResult {
        engine.ensureRemoteDirectories(credential).getOrThrow()
        val rootUrl = WebDavSyncService.rootUrlOf(engine, credential)
        val remote = engine.listDirectory(rootUrl, credential).getOrThrow().filterNot { it.isDir }
        remote.firstOrNull { it.name == KEY_ENVELOPE_NAME }
            ?: error("网盘缺少加密密钥包；请在设置中显式初始化或解锁媒体加密后再同步")
        val downloadedEnvelope = tempFile(context, "key-remote-${UUID.randomUUID()}")
        try {
            engine.get(engine.buildRemoteUrl(credential, KEY_ENVELOPE_NAME), credential, downloadedEnvelope).getOrThrow()
            if (!MessageDigest.isEqual(downloadedEnvelope.readBytes(), keyEnvelope)) {
                error("网盘密钥包与本机不一致；为避免覆盖或丢失数据，请用该网盘的恢复口令解锁")
            }
        } finally { downloadedEnvelope.delete() }

        val remoteMetadata = mutableListOf<EncryptedMediaObjectMetadata>()
        val metadataFiles = remote.filter { it.name.endsWith(META_SUFFIX) }
        metadataFiles.forEachIndexed { index, file ->
            if (SyncTaskControl.abortRequested) throw WebDavSyncAbortSignal()
            val local = tempFile(context, "meta-${UUID.randomUUID()}")
            try {
                engine.get(engine.buildRemoteUrl(credential, file.name), credential, local).getOrThrow()
                val metadata = EncryptedMediaObjectMetadata.decode(masterKey, local.readBytes())
                if (file.name != metadata.objectId + META_SUFFIX) error("网盘索引对象 ID 不匹配")
                remoteMetadata += metadata
            } finally { local.delete() }
            onProgress(WebDavSyncProgress(WebDavSyncPhase.DOWNLOAD, metadataFiles.size, index + 1, "加密索引", 1f))
        }

        val remoteObjectNames = remote.mapTo(mutableSetOf()) { it.name }
        // Ignore dangling sidecars whose encrypted payload is missing; local copies will upload
        // a fresh immutable revision rather than being incorrectly considered already synced.
        val completeMetadata = remoteMetadata.filter { it.objectId + BLOB_SUFFIX in remoteObjectNames }
        // Keep every immutable revision; local path chooses the greatest source modifiedAt, then id.
        val latestByName = completeMetadata.groupBy { it.relativeName }.mapValues { (_, revisions) ->
            revisions.maxWith(compareBy<EncryptedMediaObjectMetadata> { it.modifiedAt }.thenBy { it.objectId })
        }
        val sourceRoot = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: return WebDavSyncResult()
        if (!sourceRoot.exists() || !sourceRoot.isDirectory) return WebDavSyncResult()
        val localFiles = sourceRoot.walkTopDown().filter { it.isFile && MediaFileTypes.isSupportedMediaFile(it) }.toList()
        val total = localFiles.size + latestByName.values.count { !File(sourceRoot, it.relativeName).exists() }
        var uploaded = 0
        var skipped = 0
        var downloaded = 0
        var failed = 0
        var transferred = 0L

        localFiles.forEachIndexed { index, file ->
            if (SyncTaskControl.abortRequested) throw WebDavSyncAbortSignal()
            val relativeName = file.relativeTo(sourceRoot).invariantSeparatorsPath
            val localHash = sha256(file)
            val existing = latestByName[relativeName]
            if (existing?.sha256 == localHash && existing.plaintextSize == file.length()) {
                skipped++
                return@forEachIndexed
            }
            // Old plaintext objects remain untouched. Upload an encrypted immutable revision too;
            // matching only by size would incorrectly skip same-size modified files.
            val legacyFlat = WebDavSyncService.remoteNameFor(sourceRoot, file)
            val journalKey = "pending_${sha256Text(relativeName)}"
            val journal = context.getSharedPreferences("encrypted_webdav_uploads", Context.MODE_PRIVATE)
            val previous = journal.getString(journalKey, null)?.let {
                runCatching { org.json.JSONObject(it) }.getOrNull()
            }
            var id = previous?.optString("id").orEmpty()
            val validPendingId = id.matches(Regex("^[a-f0-9-]{36}$"))
            val candidate = if (validPendingId) tempFile(context, "upload-$id$BLOB_SUFFIX") else null
            val samePending = previous != null && previous.optString("sha256") == localHash &&
                previous.optLong("size", -1L) == file.length() && candidate?.isFile == true
            if (!samePending) {
                candidate?.delete()
                id = UUID.randomUUID().toString()
                journal.edit().putString(
                    journalKey,
                    org.json.JSONObject().put("id", id).put("sha256", localHash).put("size", file.length()).toString(),
                ).apply()
            }
            val encrypted = if (samePending) candidate!! else tempFile(context, "upload-$id$BLOB_SUFFIX")
            val metaFile = tempFile(context, "upload-$id$META_SUFFIX")
            var committed = false
            try {
                if (!samePending) EncryptedMediaFileCodec.encryptFileWithMasterKey(masterKey, file, encrypted) { bytes ->
                    val fraction = if (file.length() == 0L) 1f else bytes.toFloat() / file.length()
                    onProgress(WebDavSyncProgress(WebDavSyncPhase.UPLOAD, localFiles.size, index + 1, file.name, fraction.coerceIn(0f, 1f)))
                    if (SyncTaskControl.abortRequested) throw WebDavSyncAbortSignal()
                    if (legacyFlat in SyncTaskControl.paused.value || relativeName in SyncTaskControl.paused.value) throw WebDavSyncPausedSignal()
                }
                check(sha256(file) == localHash) { "源媒体在加密过程中发生变化，请重试：${file.name}" }
                engine.putResumable(engine.buildRemoteUrl(credential, id + BLOB_SUFFIX), encrypted, credential).getOrThrow()
                val metadata = EncryptedMediaObjectMetadata(
                    objectId = id,
                    relativeName = relativeName,
                    plaintextSize = file.length(),
                    sha256 = localHash,
                    // Revision timestamp selects latest encrypted version across devices; source
                    // mtime is deliberately not exported as plaintext metadata.
                    modifiedAt = System.currentTimeMillis(),
                )
                metaFile.writeBytes(metadata.encode(masterKey))
                engine.putResumable(engine.buildRemoteUrl(credential, id + META_SUFFIX), metaFile, credential).getOrThrow()
                committed = true
                journal.edit().remove(journalKey).apply()
                uploaded++
                transferred += file.length()
                SyncTaskControl.markCompleted(legacyFlat)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (WebDavSyncAbortSignal.inChain(error)) throw error
                if (WebDavSyncPausedSignal.inChain(error)) return@forEachIndexed
                failed++
                EdqiuLog.w(TAG, "加密媒体上传失败：$relativeName", error)
            } finally {
                if (committed) encrypted.delete()
                metaFile.delete()
            }
        }

        val remoteByName = latestByName
        val downloads = remoteByName.values.filter { !File(sourceRoot, it.relativeName).exists() }
        downloads.forEachIndexed { index, metadata ->
            if (SyncTaskControl.abortRequested) throw WebDavSyncAbortSignal()
            val dest = File(sourceRoot, metadata.relativeName).canonicalFile
            if (!dest.toPath().startsWith(sourceRoot.canonicalFile.toPath())) error("加密索引路径超出媒体目录")
            dest.parentFile?.mkdirs()
            val encrypted = tempFile(context, "download-${metadata.objectId}$BLOB_SUFFIX")
            val plain = File(dest.parentFile, dest.name + WebDavEngine.PART_SUFFIX)
            var discardEncrypted = false
            try {
                engine.get(engine.buildRemoteUrl(credential, metadata.objectId + BLOB_SUFFIX), credential, encrypted) { bytes ->
                    val fraction = if (metadata.plaintextSize <= 0L) 1f else (bytes.toFloat() / metadata.plaintextSize).coerceIn(0f, 1f)
                    onProgress(WebDavSyncProgress(WebDavSyncPhase.DOWNLOAD, downloads.size, index + 1, dest.name, fraction))
                    if (SyncTaskControl.abortRequested) throw WebDavSyncAbortSignal()
                }.getOrThrow()
                EncryptedMediaFileCodec.decryptFileWithMasterKey(masterKey, encrypted, plain)
                if (plain.length() != metadata.plaintextSize || sha256(plain) != metadata.sha256) {
                    discardEncrypted = true
                    error("下载媒体完整性校验失败：${dest.name}")
                }
                if (dest.exists() || !plain.renameTo(dest)) {
                    // Never overwrite existing local media; preserve authenticated plaintext temp for retry.
                    failed++
                } else {
                    discardEncrypted = true
                    downloaded++
                    transferred += dest.length()
                    SyncTaskControl.markCompleted(metadata.objectId + BLOB_SUFFIX)
                }
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is SecurityException || error is IllegalArgumentException) discardEncrypted = true
                if (WebDavSyncAbortSignal.inChain(error)) throw error
                failed++
                EdqiuLog.w(TAG, "加密媒体下载失败：${metadata.relativeName}", error)
            } finally {
                if (discardEncrypted) encrypted.delete()
                plain.delete()
            }
        }
        // Deliberately do not transfer legacy plaintext objects in encrypted mode. Their existing
        // local copies remain usable; explicit migration is a separate user-confirmed operation.
        return WebDavSyncResult(
            uploaded = uploaded,
            skippedExisting = skipped,
            downloaded = downloaded,
            failedCount = failed,
            bytesTransferred = transferred,
        )
    }

    private fun tempFile(context: Context, name: String): File =
        File(context.cacheDir, "encrypted-webdav").apply { mkdirs() }.let { File(it, name) }

    private fun sha256Text(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
