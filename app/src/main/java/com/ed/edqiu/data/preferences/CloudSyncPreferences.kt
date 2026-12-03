package com.ed.edqiu.data.preferences

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 单条同步历史（备份中心「最近备份」卡，2026-10）。
 *
 * @property timestamp 完成时间（epoch ms）
 * @property mode "full" 全量 / "incremental" 增量
 * @property files 本轮实际变动文件数（上传 + 下载）
 * @property bytes 本轮传输字节数
 * @property status "success" 成功 / "failed" 失败 / "frozen_healed" 冻结自愈恢复
 *           （上一轮进程内未正常收尾——冻结被杀/异常终止，本轮续跑成功后留痕）
 */
data class SyncHistoryRecord(
    val timestamp: Long,
    val mode: String,
    val files: Int,
    val bytes: Long,
    val status: String,
    /** 失败原因（已脱敏，无 token/密码）；成功为空串。 */
    val error: String = "",
)

/** 单个网盘预设的独立账号配置（每网盘一份，互不覆盖）。 */
data class WebDavAccountConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = "",
    /** 该网盘配置是否已通过「测试连接」验证。 */
    val verified: Boolean = false,
    /** 上次验证通过的时间戳（epoch ms）；0 = 从未验证通过。 */
    val verifiedAt: Long = 0L,
) {
    /** 三元组齐全即可发起同步（verified 只影响入口展示）。 */
    val isComplete: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
}

/**
 * 云同步（WebDAV）配置存储。
 *
 * 2026-10 安全整改：password（网盘主密码级别凭证）由明文 SharedPreferences 改为
 * [SecretBox]（AndroidKeyStore + AES/GCM）加密落盘；旧版明文值在首次读取时自动迁移。
 *
 * 2026-10 每网盘独立配置重构：
 * - 每个网盘预设（123pan/ctfile/clouddrive2/cstcloud/infinicloud/jianguoyun/custom）独立一组
 *   `cfg_{pid}_*` 键（server_url / username / password / remote_path / verified / verified_at），
 *   切换预设互不覆盖、互不串号；
 * - **保存语义**：仅「测试连接」成功时由设置页显式调用 [saveAccount] 落盘；
 *   编辑失败不落盘（旧版 600ms 去抖自动落盘已随本重构移除）；
 * - 旧全局 key（webdav_server_url 等）首次读取时一次性迁移到当前选中预设命名空间；
 * - 全局键保留：sync_enabled / webdav_provider_id（当前选中预设）/ auto_backup_* /
 *   allow_insecure_tls / last_sync_time / sync_file_count。
 */
class CloudSyncPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)

    private val mediaSyncKeyStore = MediaSyncKeyStore(context)

    private val secrets = SecretBox(
        prefs = prefs,
        keyAlias = "edqiu_cloud_sync_key",
        logTag = "CloudSyncPreferences",
    )

    companion object {
        private const val KEY_ENABLED = "sync_enabled"
        private const val KEY_PROVIDER_ID = "webdav_provider_id"
        private const val KEY_AUTO_BACKUP = "auto_backup_enabled"
        private const val KEY_AUTO_BACKUP_DAYS = "auto_backup_days"
        private const val KEY_ALLOW_INSECURE_TLS = "allow_insecure_tls"
        private const val KEY_MEDIA_ENCRYPTION_ENABLED = "media_sync_encryption_enabled"
        private const val KEY_MEDIA_ENCRYPTION_ENVELOPE = "media_sync_key_envelope_v1"
        private const val KEY_SYNC_SMALL_FIRST = "sync_small_first"
        private const val KEY_LAST_SYNC = "last_sync_time"
        private const val KEY_SYNC_COUNT = "sync_file_count"

        /** 同步历史 JSON 数组（备份中心「最近备份」，保留最近 [MAX_SYNC_HISTORY] 条，新→旧）。 */
        private const val KEY_SYNC_HISTORY = "sync_history_json"

        /** 同步轮运行中标记：进程被杀/冻结时残留 true → 下一轮即「冻结自愈恢复」。 */
        private const val KEY_SYNC_IN_PROGRESS = "sync_in_progress"

        /** 同步历史上限（备份中心只展示最近几条，存 20 条足够回溯）。 */
        const val MAX_SYNC_HISTORY = 20

        // 旧全局配置键（2026-10 迁移源，只读不写）
        private const val LEGACY_SERVER_URL = "webdav_server_url"
        private const val LEGACY_USERNAME = "webdav_username"
        private const val LEGACY_PASSWORD = "webdav_password"
        private const val LEGACY_REMOTE_PATH = "webdav_remote_path"
        private const val LEGACY_VERIFIED = "connection_verified"
        private const val LEGACY_VERIFIED_AT = "last_verified_at"

        private const val CFG_PREFIX = "cfg_"
        private const val CFG_SERVER_URL = "_server_url"
        private const val CFG_USERNAME = "_username"
        private const val CFG_PASSWORD = "_password"
        private const val CFG_REMOTE_PATH = "_remote_path"
        private const val CFG_VERIFIED = "_verified"
        private const val CFG_VERIFIED_AT = "_verified_at"

        /** 迁移标记：旧全局配置只搬一次，避免用户改了新配置又被旧值覆盖。 */
        private const val KEY_MIGRATED = "per_provider_migrated"
    }

    // ================= 全局开关 =================

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** 当前选中的网盘预设 id（同步链路读取 [currentAccount] 的依据）。 */
    var providerId: String
        get() = prefs.getString(KEY_PROVIDER_ID, "custom") ?: "custom"
        set(value) = prefs.edit().putString(KEY_PROVIDER_ID, value).apply()

    var autoBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BACKUP, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_BACKUP, value).apply()

    var autoBackupDays: Int
        get() = prefs.getInt(KEY_AUTO_BACKUP_DAYS, 1)
        set(value) = prefs.edit().putInt(KEY_AUTO_BACKUP_DAYS, value.coerceIn(1, 30)).apply()

    /** 允许自签名/自建 CA 证书（HTTPS 自建 NAS 场景），默认关。 */
    var allowInsecureTls: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_INSECURE_TLS, false)
        set(value) = prefs.edit().putBoolean(KEY_ALLOW_INSECURE_TLS, value).apply()

    /** Encryption switch is opt-in until encrypted index and migration rollout are complete. */
    var mediaSyncEncryptionEnabled: Boolean
        get() = prefs.getBoolean(KEY_MEDIA_ENCRYPTION_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_MEDIA_ENCRYPTION_ENABLED, value).apply()

    /** Device-local master key wrapper; the recovery passphrase itself is never persisted. */
    fun mediaSyncKeyStore(): MediaSyncKeyStore = mediaSyncKeyStore

    /** Portable envelope is already passphrase-encrypted; contains no plaintext recovery secret. */
    fun mediaSyncKeyEnvelope(): ByteArray? = prefs.getString(KEY_MEDIA_ENCRYPTION_ENVELOPE, null)
        ?.let { runCatching { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }.getOrNull() }

    fun saveMediaSyncKeyEnvelope(envelope: ByteArray) {
        require(envelope.isNotEmpty())
        prefs.edit().putString(
            KEY_MEDIA_ENCRYPTION_ENVELOPE,
            android.util.Base64.encodeToString(envelope, android.util.Base64.NO_WRAP),
        ).apply()
    }

    /**
     * 上传队列「小文件优先」排序（2026-10）：true = 小文件先传（快速清队列、
     * 感知更快），false = 按修改时间新→旧。对本轮队列构建生效，下轮同步可改。
     */
    var syncSmallFirst: Boolean
        get() = prefs.getBoolean(KEY_SYNC_SMALL_FIRST, false)
        set(value) = prefs.edit().putBoolean(KEY_SYNC_SMALL_FIRST, value).apply()

    var lastSyncTime: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC, value).apply()

    var syncedFileCount: Int
        get() = prefs.getInt(KEY_SYNC_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_SYNC_COUNT, value).apply()

    // ================= 同步历史与运行标记（2026-10 备份中心） =================

    /**
     * 同步轮运行中标记（由 [WebDavSyncService] 统一维护）。
     * true 表示上一轮未正常收尾（进程被杀/冻结/异常终止）——下一轮同步成功后
     * 在备份中心记一条「冻结自愈恢复」。
     */
    var syncInProgress: Boolean
        get() = prefs.getBoolean(KEY_SYNC_IN_PROGRESS, false)
        set(value) = prefs.edit().putBoolean(KEY_SYNC_IN_PROGRESS, value).apply()

    /** 同步历史（新→旧；解析失败按空处理，不拖垮备份中心）。 */
    fun syncHistory(): List<SyncHistoryRecord> {
        val raw = prefs.getString(KEY_SYNC_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SyncHistoryRecord(
                    timestamp = o.optLong("ts"),
                    mode = o.optString("mode", "incremental"),
                    files = o.optInt("files"),
                    bytes = o.optLong("bytes"),
                    status = o.optString("status", "success"),
                    error = o.optString("error", ""),
                )
            }
        }.getOrDefault(emptyList())
    }

    /** 追加一条同步历史（置顶，保留最近 [MAX_SYNC_HISTORY] 条）。 */
    fun addSyncHistory(record: SyncHistoryRecord) {
        val list = syncHistory()
        val next = (listOf(record) + list).take(MAX_SYNC_HISTORY)
        val arr = JSONArray()
        next.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("ts", r.timestamp)
                    put("mode", r.mode)
                    put("files", r.files)
                    put("bytes", r.bytes)
                    put("status", r.status)
                    put("error", r.error)
                }
            )
        }
        prefs.edit().putString(KEY_SYNC_HISTORY, arr.toString()).apply()
    }

    // ================= 每网盘独立配置 =================

    /**
     * 读取指定网盘预设的独立配置。
     * 首次调用触发旧全局配置一次性迁移（迁入迁移发生时的 [providerId] 命名空间）。
     */
    fun accountFor(providerId: String): WebDavAccountConfig {
        migrateLegacyOnce()
        val pid = providerId.ifBlank { "custom" }
        return WebDavAccountConfig(
            serverUrl = prefs.getString(CFG_PREFIX + pid + CFG_SERVER_URL, "") ?: "",
            username = prefs.getString(CFG_PREFIX + pid + CFG_USERNAME, "") ?: "",
            password = secrets.readSecret(CFG_PREFIX + pid + CFG_PASSWORD),
            remotePath = prefs.getString(CFG_PREFIX + pid + CFG_REMOTE_PATH, "") ?: "",
            verified = prefs.getBoolean(CFG_PREFIX + pid + CFG_VERIFIED, false),
            verifiedAt = prefs.getLong(CFG_PREFIX + pid + CFG_VERIFIED_AT, 0L),
        )
    }

    /** 仅在「测试连接」成功后由设置页调用：显式落盘该网盘配置与验证结论。 */
    fun saveAccount(providerId: String, config: WebDavAccountConfig) {
        val pid = providerId.ifBlank { "custom" }
        prefs.edit()
            .putString(CFG_PREFIX + pid + CFG_SERVER_URL, config.serverUrl.trim())
            .putString(CFG_PREFIX + pid + CFG_USERNAME, config.username)
            .putString(CFG_PREFIX + pid + CFG_REMOTE_PATH, config.remotePath.trim('/'))
            .putBoolean(CFG_PREFIX + pid + CFG_VERIFIED, config.verified)
            .putLong(CFG_PREFIX + pid + CFG_VERIFIED_AT, config.verifiedAt)
            .apply()
        secrets.writeSecret(CFG_PREFIX + pid + CFG_PASSWORD, config.password)
    }

    /** 当前选中预设的配置（同步链路统一从这里取凭证）。 */
    fun currentAccount(): WebDavAccountConfig = accountFor(providerId)

    /**
     * 删除指定网盘预设的全部已保存配置（含加密密码），用于「单独删除配置」。
     * 只清 `cfg_{pid}_*` 六个键，不动全局开关（sync_enabled / auto_backup_* 等）。
     */
    fun clearAccount(providerId: String) {
        val pid = providerId.ifBlank { "custom" }
        prefs.edit()
            .remove(CFG_PREFIX + pid + CFG_SERVER_URL)
            .remove(CFG_PREFIX + pid + CFG_USERNAME)
            .remove(CFG_PREFIX + pid + CFG_REMOTE_PATH)
            .remove(CFG_PREFIX + pid + CFG_VERIFIED)
            .remove(CFG_PREFIX + pid + CFG_VERIFIED_AT)
            .apply()
        secrets.removeSecret(CFG_PREFIX + pid + CFG_PASSWORD)
    }


        /**
     * 旧全局配置一次性迁移（v1.9.1 及之前只有一套配置）：
     * 搬到迁移时的 [providerId] 命名空间；之后旧键只读不再使用。
     */
    private fun migrateLegacyOnce() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val pid = providerId.ifBlank { "custom" }
        val legacyUrl = prefs.getString(LEGACY_SERVER_URL, "").orEmpty()
        val legacyUser = prefs.getString(LEGACY_USERNAME, "").orEmpty()
        val legacyPass = runCatching { secrets.readSecret(LEGACY_PASSWORD) }.getOrDefault("")
        val legacyPath = prefs.getString(LEGACY_REMOTE_PATH, "").orEmpty()
        if (legacyUrl.isNotBlank() || legacyUser.isNotBlank() || legacyPass.isNotBlank()) {
            val already = prefs.getString(CFG_PREFIX + pid + CFG_SERVER_URL, "").orEmpty()
            if (already.isBlank()) {
                saveAccount(
                    pid,
                    WebDavAccountConfig(
                        serverUrl = legacyUrl,
                        username = legacyUser,
                        password = legacyPass,
                        remotePath = legacyPath.ifBlank { "Edqiu" },
                        verified = prefs.getBoolean(LEGACY_VERIFIED, false),
                        verifiedAt = prefs.getLong(LEGACY_VERIFIED_AT, 0L),
                    ),
                )
            }
        }
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    fun clear() = prefs.edit().clear().apply()
}
