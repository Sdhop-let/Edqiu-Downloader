package com.ed.edqiu.backup.recovery

import android.content.Context
import com.ed.edqiu.backup.crypto.BackupCrypto
import com.ed.edqiu.backup.crypto.BackupPassphraseException
import com.ed.edqiu.backup.manifest.BackupManifest
import com.ed.edqiu.backup.manifest.CryptoParams
import com.ed.edqiu.backup.manifest.sha256Of
import com.ed.edqiu.backup.provider.WebDavEngine
import com.ed.edqiu.backup.provider.WebDavRemoteFile
import com.ed.edqiu.data.preferences.CloudSyncPreferences
import com.ed.edqiu.data.database.media.DeletedMediaDao
import com.ed.edqiu.data.database.media.DeletedMediaEntity
import com.ed.edqiu.service.WebDavSyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/**
 * 阶段 6 加密备份编排（任务书 9.2–9.5；设计文档 PHASE6_BACKUP_DESIGN.md）。
 *
 * .eqb 文件布局：`[加密 envelope][Manifest 明文 JSON][4B LE: manifestLen]`（长度在尾部，
 * 因 envelope 密文长度可变、头部无固定偏移可定位）。
 * envelope = 现有 HistoryBackupRepository 的备份 JSON（**复用现有恢复管线**，不新写）
 * + 非敏感偏好 XML。媒体本体不进包（走既有媒体双向同步），Manifest 仅记录清单与
 * tombstone。敏感面排除见 [SENSITIVE_PREF_PREFIXES]（third_party_api 等，红线）。
 *
 * 恢复口令：唯一跨机信任根；本机只存 salt+verifier（口令不落盘）。Keystore 不参与。
 */
class EncryptedBackupManager(
    private val context: Context,
    private val historyBackupRepository: com.ed.edqiu.data.backup.HistoryBackupRepository,
    private val deletedMediaDao: DeletedMediaDao,
) {

    companion object {
        private const val TAG = "EncryptedBackup"
        const val BUNDLE_EXTENSION = ".eqb"
        private const val PREFS_FILE = "encrypted_backup"
        private const val KEY_STORE = "recovery_key_store"
        private const val KEY_DEVICE_ID = "device_id"
        private const val ENVELOPE_FORMAT_VERSION = 1

        /**
         * 偏好 XML 敏感面排除清单（宁缺勿漏）：
         * - third_party_api：第三方 API Key；
         * - cookies：会话 Cookie；
         * - cloud_sync / webdav：WebDAV 配置与 Keystore 密文（换机不可解，备份无用）；
         * - secret：通用凭证。
         */
        val SENSITIVE_PREF_PREFIXES = listOf(
            "third_party_api", "cookies", "cloud_sync", "webdav", "secret",
        )

        private const val TRASH_DIR_NAME = ".trash"
        private const val RESTORE_BAK_DIR = "restore_bak"
        private const val DB_NAME = "xinvox.db"
    }

    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    // ---------------- 恢复口令（salt + verifier，口令不落盘） ----------------

    /** 已设置恢复口令时返回存储串，否则 null。 */
    fun recoveryKeyStore(): String? =
        prefs.getString(KEY_STORE, null)?.takeIf { BackupCrypto.parseStore(it) != null }

    /** 设置/更换恢复口令（只存 salt+verifier）。 */
    fun setRecoveryPassphrase(passphrase: String) {
        require(passphrase.length >= 6) { "恢复口令至少 6 位" }
        prefs.edit().putString(KEY_STORE, BackupCrypto.newVerifierStore(passphrase)).apply()
    }

    /** 验证口令（常数时间比较）；未设置过口令返回 false。 */
    fun verifyRecoveryPassphrase(passphrase: String): Boolean {
        val store = recoveryKeyStore() ?: return false
        return BackupCrypto.verifyPassphrase(passphrase, store)
    }

    /** 设备标识：首次生成随机 UUID 持久化（不用硬件标识）。 */
    fun deviceId(): String =
        prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    // ---------------- 创建加密备份 ----------------

    /** .eqb 内加密 envelope（db JSON 复用现有 codec + 非敏感偏好 XML）。 */
    @Serializable
    data class EncryptedEnvelope(
        val formatVersion: Int = ENVELOPE_FORMAT_VERSION,
        /** HistoryBackupRepository.createBackupText() 产物（收件箱/回收站/订阅）。 */
        val dbJson: String,
        val prefs: List<PrefFile> = emptyList(),
    )

    @Serializable
    data class PrefFile(val relativePath: String, val content: String)

    /** 校验通过的备份包（解密 + Manifest + 哈希复核完成）。 */
    data class VerifiedBundle(
        val manifest: BackupManifest,
        val envelope: EncryptedEnvelope,
        val bundleFile: File,
    )

    /**
     * 创建加密备份包到临时目录并返回文件。媒体条目 sha256 优先复用
     * download_history.sha256（HashComputeWorker 产出），缺失时流式现算。
     */
    suspend fun createEncryptedBackup(passphrase: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(verifyRecoveryPassphrase(passphrase)) { "恢复口令未设置或不匹配" }
            val workDir = tempDir().apply { mkdirs() }
            val bundle = File(workDir, bundleFileName(System.currentTimeMillis()))

            // ① envelope：db JSON（现有管线）+ 非敏感偏好
            val dbJson = historyBackupRepository.createBackupText()
            val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            val prefFiles = prefsDir.listFiles().orEmpty()
                .filter { it.isFile && it.extension == "xml" && !isSensitivePrefFile(it.name) }
                .map { PrefFile(it.name, it.readText(Charsets.UTF_8)) }
            val envelope = EncryptedEnvelope(dbJson = dbJson, prefs = prefFiles)

            // ② Manifest（db/prefs 实体 + 媒体清单 + tombstone）
            val manifest = buildManifest(envelope)

            // ③ 写包：加密 envelope + manifest + 尾部 4B LE manifestLen（openBundle 同口径）
            val encryptedEnvelope = BackupCrypto.encrypt(passphrase, envelopeJson(envelope))
            val manifestJson = manifest.toJson().toByteArray(Charsets.UTF_8)
            bundle.outputStream().use { out ->
                out.write(encryptedEnvelope)
                out.write(manifestJson)
                out.write(manifestJson.size)
            }
            bundle
        }
    }

    /** 构建备份 Manifest（db/prefs 条目哈希 + 媒体清单 + 回收站 tombstone）。 */
    private suspend fun buildManifest(envelope: EncryptedEnvelope): BackupManifest {
        val entries = mutableListOf<BackupManifest.ManifestEntry>()

        // db 条目（envelope 内 JSON）
        val dbBytes = envelope.dbJson.toByteArray(Charsets.UTF_8)
        entries += BackupManifest.ManifestEntry(
            relativePath = "xinvox-backup.json",
            size = dbBytes.size.toLong(),
            sha256 = sha256Of(dbBytes),
            dataType = "db",
        )
        // prefs 条目
        envelope.prefs.forEach { pref ->
            val bytes = pref.content.toByteArray(Charsets.UTF_8)
            entries += BackupManifest.ManifestEntry(
                relativePath = pref.relativePath,
                size = bytes.size.toLong(),
                sha256 = sha256Of(bytes),
                dataType = "prefs",
            )
        }
        // 媒体清单（本体走现有媒体双向同步；sha256 复用 download_history）
        val historyByPath = runCatching {
            historyDaoSnapshot().associateBy { it.filePath }
        }.getOrDefault(emptyMap())
        WebDavSyncService.scanLocalMediaFiles(context).forEach { (file, flatName) ->
            val history = historyByPath[file.absolutePath]
            val digest = history?.sha256 ?: runCatching { sha256Of(file) }.getOrDefault("")
            if (digest.isEmpty()) return@forEach // 哈希不可得则不列入（宁缺勿漏）
            entries += BackupManifest.ManifestEntry(
                relativePath = flatName,
                size = file.length(),
                sha256 = digest,
                mediaId = history?.id,
                dataType = "media",
                updatedAt = file.lastModified(),
            )
        }

        // tombstone：deleted_media（文件名用平坦化名口径，与媒体条目一致）
        val trashRecords = runCatching { deletedMediaDao.observeAll().first() }.getOrDefault(emptyList())
        val downloadRoot = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
        val tombstones = trashRecords.map { record ->
            val flat = trashFlatName(record, downloadRoot)
            BackupManifest.Tombstone(
                id = record.id,
                fileName = flat,
                deletedAt = record.deletedAt,
                sha256 = record.sha256,
            )
        }

        return BackupManifest(
            backupId = UUID.randomUUID().toString(),
            deviceId = deviceId(),
            createdAt = System.currentTimeMillis(),
            appVersion = com.ed.edqiu.BuildConfig.VERSION_NAME,
            dbSchemaVersion = 8,
            crypto = CryptoParams(),
            entries = entries,
            tombstones = tombstones,
        )
    }

    /** tombstone 文件名平坦化：优先按原路径相对下载根派生，退化用原文件名。 */
    private fun trashFlatName(record: DeletedMediaEntity, downloadRoot: File?): String {
        val original = File(record.filePath)
        val root = downloadRoot ?: return record.fileName
        return if (original.absolutePath.startsWith(root.absolutePath)) {
            WebDavSyncService.remoteNameFor(root, original)
        } else {
            record.fileName
        }
    }

    /** 由任一下载目录内文件回推下载根（scanLocalMediaFiles 的根 = getExternalFilesDir(DOWNLOADS)）。 */
    private fun remoteRootOf(fileInside: File): File {
        val base = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
        return base ?: fileInside.parentFile ?: fileInside
    }

    // ---------------- 上传 / 列举 / 下载（复用现有 WebDavEngine） ----------------

    /** 上传 .eqb 到 WebDAV 远端目录（断点续传）。 */
    suspend fun uploadBundle(
        prefs: CloudSyncPreferences,
        bundle: File,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val account = prefs.currentAccount()
            require(account.isComplete) { "请先配置 WebDAV 连接" }
            val engine = WebDavEngine(allowInsecureTls = { prefs.allowInsecureTls })
            val credential = com.ed.edqiu.backup.provider.WebDavCredential(
                serverUrl = account.serverUrl,
                username = account.username,
                password = account.password,
                remotePath = if (prefs.providerId == "ctfile") "" else account.remotePath,
            )
            engine.ensureRemoteDirectories(credential).getOrThrow()
            engine.putResumable(engine.buildRemoteUrl(credential, bundle.name), bundle, credential)
                .getOrThrow()
        }
    }

    /** 列举远端 .eqb（新→旧）。 */
    suspend fun listRemoteBundles(prefs: CloudSyncPreferences): Result<List<WebDavRemoteFile>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val account = prefs.currentAccount()
                require(account.isComplete) { "请先配置 WebDAV 连接" }
                val engine = WebDavEngine(allowInsecureTls = { prefs.allowInsecureTls })
                val credential = com.ed.edqiu.backup.provider.WebDavCredential(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = account.password,
                    remotePath = if (prefs.providerId == "ctfile") "" else account.remotePath,
                )
                val rootUrl = engine.buildRemoteUrl(credential, "")
                    .let { if (it.endsWith("/")) it else "$it/" }
                engine.listDirectory(rootUrl, credential).getOrThrow()
                    .filter { !it.isDir && it.name.endsWith(BUNDLE_EXTENSION) }
                    .sortedByDescending { it.lastModified }
            }
        }

    /** 下载远端 .eqb 到临时目录。 */
    suspend fun downloadBundle(
        prefs: CloudSyncPreferences,
        remoteName: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val account = prefs.currentAccount()
            require(account.isComplete) { "请先配置 WebDAV 连接" }
            val engine = WebDavEngine(allowInsecureTls = { prefs.allowInsecureTls })
            val credential = com.ed.edqiu.backup.provider.WebDavCredential(
                serverUrl = account.serverUrl,
                username = account.username,
                password = account.password,
                remotePath = if (prefs.providerId == "ctfile") "" else account.remotePath,
            )
            val target = File(tempDir().apply { mkdirs() }, remoteName)
            engine.get(engine.buildRemoteUrl(credential, remoteName), credential, target).getOrThrow()
            target
        }
    }

    // ---------------- 打开与校验（解密 → Manifest → 哈希复核） ----------------

    /**
     * 打开本地 .eqb：解密 envelope → 解析 Manifest → 逐条目复核 db/prefs 哈希。
     * 口令错误抛 [BackupPassphraseException]；哈希不符抛 [BackupException]。
     */
    fun openBundle(bundle: File, passphrase: String): VerifiedBundle {
        val raw = bundle.inputStream().use { it.readBytes() }
        if (raw.size < 4 + 4) throw BackupPassphraseException("备份文件不完整")
        // 尾部 4B 是 manifestLen（小端 java write(int)）
        val manifestLen = ((raw[raw.size - 4].toInt() and 0xFF)) or
            ((raw[raw.size - 3].toInt() and 0xFF) shl 8) or
            ((raw[raw.size - 2].toInt() and 0xFF) shl 16) or
            ((raw[raw.size - 1].toInt() and 0xFF) shl 24)
        val envelopeLen = raw.size - 4 - manifestLen
        if (manifestLen <= 0 || envelopeLen <= 0) throw BackupPassphraseException("备份文件结构损坏")
        val encryptedEnvelope = raw.copyOfRange(0, envelopeLen)
        val manifestJson = String(
            raw.copyOfRange(envelopeLen, raw.size - 4),
            Charsets.UTF_8,
        )
        val manifest = runCatching { BackupManifest.fromJson(manifestJson) }
            .getOrElse { throw BackupPassphraseException("备份 Manifest 解析失败（文件损坏或版本不符）", it) }
        val envelopeBytes = BackupCrypto.decrypt(passphrase, encryptedEnvelope)
        val envelope = runCatching {
            BackupManifest.json.decodeFromString<EncryptedEnvelope>(
                String(envelopeBytes, Charsets.UTF_8),
            )
        }.getOrElse { throw BackupPassphraseException("备份内容解析失败", it) }

        // Reject paths before either conflict planning or file IO; a self-consistent hash does not
        // make a path from an imported backup safe to use as a destination.
        require(manifest.entriesOf("prefs").all { RestorePlanner.isSafePrefsFileName(it.relativePath) }) {
            "备份包含非法偏好文件路径"
        }
        require(envelope.prefs.all { RestorePlanner.isSafePrefsFileName(it.relativePath) }) {
            "备份包含非法偏好文件路径"
        }
        val manifestPrefNames = manifest.entriesOf("prefs").map { it.relativePath }
        val envelopePrefNames = envelope.prefs.map { it.relativePath }
        require(manifestPrefNames.size == manifestPrefNames.toSet().size &&
            envelopePrefNames.size == envelopePrefNames.toSet().size &&
            manifestPrefNames.toSet() == envelopePrefNames.toSet()
        ) { "备份 Manifest 与偏好文件清单不一致或存在重复路径" }
        // 哈希复核（db/prefs 实体条目）
        verifyEntry(manifest, "xinvox-backup.json", "db", envelope.dbJson.toByteArray(Charsets.UTF_8))
        envelope.prefs.forEach { pref ->
            verifyEntry(manifest, pref.relativePath, "prefs", pref.content.toByteArray(Charsets.UTF_8))
        }
        return VerifiedBundle(manifest, envelope, bundle)
    }

    private fun verifyEntry(
        manifest: BackupManifest,
        relativePath: String,
        dataType: String,
        bytes: ByteArray,
    ) {
        val entry = manifest.entries.firstOrNull {
            it.relativePath == relativePath && it.dataType == dataType
        } ?: throw com.ed.edqiu.backup.model.BackupException("备份 Manifest 缺少条目：$relativePath")
        if (entry.sha256 != sha256Of(bytes)) {
            throw com.ed.edqiu.backup.model.BackupException("备份条目校验失败（哈希不符）：$relativePath")
        }
    }

    // ---------------- 执行恢复（临时区 → 校验 → 原子提交；失败回滚） ----------------

    /** 收集本地现状并生成恢复计划（变更摘要 + 逐文件动作，向导预览用）。 */
    suspend fun buildPlan(
        verified: VerifiedBundle,
        scope: RestorePlanner.Scope,
    ): RestorePlanner.RestorePlan = withContext(Dispatchers.IO) {
        val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        val localPrefs = verified.manifest.entriesOf("prefs").associate { entry ->
            requireSafePrefsPath(sharedPrefsDir, entry.relativePath)
            val local = File(sharedPrefsDir, entry.relativePath)
            entry.relativePath to RestorePlanner.LocalFileState(
                exists = local.exists(),
                lastModified = if (local.exists()) local.lastModified() else 0L,
                sha256 = if (local.exists()) runCatching { sha256Of(local) }.getOrDefault("") else "",
            )
        }
        val localMedia = WebDavSyncService.scanLocalMediaFiles(context)
            .associate { (file, remoteName) -> remoteName to file }
        val trashTimes = runCatching { deletedMediaDao.observeAll().first() }
            .getOrDefault(emptyList())
            .groupBy { it.fileName }
            .mapValues { (_, records) -> records.maxOf { it.deletedAt } }
        RestorePlanner.plan(verified.manifest, localPrefs, localMedia, trashTimes, scope)
    }

    /** 恢复执行结果账面。 */
    data class RestoreExecution(
        val dbRestored: Boolean,
        val dbMode: String,
        val prefsApplied: Int,
        val prefsConflictCopied: Int,
        val trashed: Int,
        val backupFile: File?,
    )

    /**
     * 按计划执行恢复。
     *
     * 顺序：① 现库复制为 .bak（回滚锚点）→ ② db 走 HistoryBackupRepository.restore
     * （事务原子；REPLACE 时其内部先写安全快照）→ ③ prefs 逐条 tmp+rename 原子落位
     * （冲突可选另存副本）→ ④ tombstone 移入 .trash/ + 写 deleted_media。
     * 任一步失败：已落位 prefs 保留（原子单文件无半态），抛错由向导提示重试。
     */
    suspend fun executeRestore(
        verified: VerifiedBundle,
        plan: RestorePlanner.RestorePlan,
        dbMode: com.ed.edqiu.data.backup.RestoreMode,
        conflictCopyEnabled: Boolean,
    ): Result<RestoreExecution> = withContext(Dispatchers.IO) {
        runCatching {
            var prefsApplied = 0
            var conflictCopied = 0
            var trashed = 0

            // ① 现库 .bak（回滚锚点；Room 连接打开中为尽力而为的安全网）
            val bakFile = copyDatabaseToBak()

            // ② db 恢复（事务原子）
            var dbRestored = false
            if (plan.dbEntryCount > 0 && verified.envelope.dbJson.isNotBlank()) {
                val dbTemp = File(tempDir().apply { mkdirs() }, "restore-db-${System.currentTimeMillis()}.json")
                dbTemp.writeText(verified.envelope.dbJson, Charsets.UTF_8)
                val validated = historyBackupRepository.readAndValidate(android.net.Uri.fromFile(dbTemp))
                historyBackupRepository.restore(validated, dbMode)
                dbTemp.delete()
                dbRestored = true
            }

            // ③ prefs 逐条原子落位（tmp+rename；重启后生效）
            val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            sharedPrefsDir.mkdirs()
            for (action in plan.actions) {
                when (action) {
                    is RestorePlanner.RestorePlan.Action.Add,
                    is RestorePlanner.RestorePlan.Action.Update -> {
                        val entry = when (action) {
                            is RestorePlanner.RestorePlan.Action.Add -> action.entry
                            else -> (action as RestorePlanner.RestorePlan.Action.Update).entry
                        }
                        requireSafePrefsPath(sharedPrefsDir, entry.relativePath)
                        val pref = verified.envelope.prefs.firstOrNull { it.relativePath == entry.relativePath }
                            ?: continue
                        applyPrefsFile(sharedPrefsDir, entry.relativePath, pref.content)
                        prefsApplied++
                    }
                    is RestorePlanner.RestorePlan.Action.ReplaceWithConflictCopy -> {
                        val entry = action.entry
                        requireSafePrefsPath(sharedPrefsDir, entry.relativePath)
                        val pref = verified.envelope.prefs.firstOrNull { it.relativePath == entry.relativePath }
                            ?: continue
                        if (conflictCopyEnabled) {
                            val localFile = File(sharedPrefsDir, entry.relativePath)
                            if (localFile.exists()) {
                                localFile.renameTo(
                                    File(
                                        sharedPrefsDir,
                                        RestorePlanner.conflictCopyName(entry.relativePath, System.currentTimeMillis()),
                                    ),
                                )
                                conflictCopied++
                            }
                        }
                        applyPrefsFile(sharedPrefsDir, entry.relativePath, pref.content)
                        prefsApplied++
                    }
                    is RestorePlanner.RestorePlan.Action.Trash -> if (trashMedia(action)) trashed++
                }
            }

            RestoreExecution(
                dbRestored = dbRestored,
                dbMode = dbMode.name,
                prefsApplied = prefsApplied,
                prefsConflictCopied = conflictCopied,
                trashed = trashed,
                backupFile = bakFile,
            )
        }
    }

    /** prefs XML 原子落位：tmp 写 → rename（目标存在则先移除 rename 语义兼容）。 */
    private fun requireSafePrefsPath(sharedPrefsDir: File, name: String, allowPart: Boolean = false): File {
        val prefsName = if (allowPart) name.removeSuffix(".part") else name
        require(RestorePlanner.isSafePrefsFileName(prefsName)) { "备份偏好文件路径非法" }
        val root = sharedPrefsDir.canonicalFile
        val candidate = File(root, name)
        val canonical = candidate.canonicalFile
        require(canonical.parentFile == root && canonical.absolutePath == candidate.absolutePath) {
            "备份偏好文件路径超出允许目录或指向符号链接"
        }
        return canonical
    }

    private fun applyPrefsFile(sharedPrefsDir: File, name: String, content: String) {
        val target = requireSafePrefsPath(sharedPrefsDir, name)
        val tmp = requireSafePrefsPath(sharedPrefsDir, "$name.part", allowPart = true)
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            tmp.delete()
            throw com.ed.edqiu.backup.model.BackupException("偏好文件替换失败：$name")
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw com.ed.edqiu.backup.model.BackupException("偏好文件落位失败：$name")
        }
    }

    /** tombstone 执行：本地文件移入 .trash/（rename 原子）+ 写 deleted_media（30 天可恢复）。 */
    private suspend fun trashMedia(action: RestorePlanner.RestorePlan.Action.Trash): Boolean {
        val tombstone = action.tombstone
        val file = action.localFile
        val downloadRoot = remoteRootOf(file)
        val trashDir = File(downloadRoot, TRASH_DIR_NAME).apply { mkdirs() }
        val target = File(trashDir, file.name.let {
            if (File(trashDir, it).exists()) RestorePlanner.conflictCopyName(it, System.currentTimeMillis()) else it
        })
        if (!file.renameTo(target)) return false // rename 失败不硬删（回收站语义：绝不真删）
        return try {
            deletedMediaDao.insert(
                DeletedMediaEntity(
                    id = tombstone.id,
                    filePath = target.absolutePath,
                    fileName = file.name,
                    fileSize = target.length(),
                    deletedAt = System.currentTimeMillis(),
                    sha256 = tombstone.sha256,
                ),
            )
            true
        } catch (error: Throwable) {
            // Compensate the filesystem half of the operation if the Room insert fails.
            if (!target.renameTo(file)) {
                runCatching { target.copyTo(file, overwrite = false); target.delete() }
            }
            throw error
        }
    }

    /** 恢复前现库复制为 .bak（xinvox.db + -wal/-shm），返回主备份文件（失败返回 null 不阻断）。 */
    private fun copyDatabaseToBak(): File? = runCatching {
        val dbDir = File(context.applicationInfo.dataDir, "databases")
        val bakDir = File(context.filesDir, RESTORE_BAK_DIR).apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val primary = File(dbDir, DB_NAME)
        if (!primary.exists()) return null
        val bak = File(bakDir, "$DB_NAME.bak-$stamp")
        primary.copyTo(bak, overwrite = true)
        listOf("$DB_NAME-wal", "$DB_NAME-shm").forEach { suffix ->
            val src = File(dbDir, suffix)
            if (src.exists()) src.copyTo(File(bakDir, "$suffix.bak-$stamp"), overwrite = true)
        }
        // 保留最近 9 份 .bak（主库 + wal/shm 各 3 份为一组）
        bakDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.contains(".bak-") }
            .sortedByDescending(File::lastModified)
            .drop(9)
            .forEach(File::delete)
        bak
    }.getOrNull()

    // ---------------- 杂项 ----------------

    /** 敏感面偏好文件判定（前缀匹配；third_party_api 等永不进备份）。 */
    private fun isSensitivePrefFile(name: String): Boolean {
        val base = name.removeSuffix(".xml")
        return SENSITIVE_PREF_PREFIXES.any { base.startsWith(it) }
    }

    private fun envelopeJson(envelope: EncryptedEnvelope): ByteArray =
        BackupManifest.json.encodeToString(envelope).toByteArray(Charsets.UTF_8)

    private suspend fun historyDaoSnapshot(): List<com.ed.edqiu.data.database.DownloadHistoryEntity> =
        // downloadHistoryDao 挂在 media 域库（AppDatabase）；经 historyBackupRepository 的
        // 上下文取单例实例，避免在容器外重复建库
        com.ed.edqiu.data.database.AppDatabase.getInstance(context).downloadHistoryDao().getAllOnce()

    private fun tempDir(): File = File(context.cacheDir, "encrypted_backup_wizard")

    /** 清理向导临时区（向导结束/失败时调用）。 */
    fun cleanupTemp() {
        tempDir().listFiles().orEmpty().forEach { it.delete() }
    }

    fun bundleFileName(now: Long): String =
        "Edqiu-encrypted-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date(now)) + BUNDLE_EXTENSION
}
