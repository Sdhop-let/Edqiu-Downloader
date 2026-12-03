package com.ed.edqiu.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ed.edqiu.backup.crypto.BackupPassphraseException
import com.ed.edqiu.backup.recovery.EncryptedBackupManager
import com.ed.edqiu.backup.crypto.EncryptedMediaSyncKeyManager
import com.ed.edqiu.service.EncryptedWebDavSync
import com.ed.edqiu.backup.provider.WebDavCredential
import com.ed.edqiu.backup.provider.WebDavEngine
import com.ed.edqiu.backup.recovery.RestorePlanner
import com.ed.edqiu.data.backup.RestoreMode
import com.ed.edqiu.data.preferences.CloudSyncPreferences
import com.ed.edqiu.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 阶段 6 恢复向导状态机（任务书 9.5；设计文档 PHASE6_BACKUP_DESIGN.md §5）。
 *
 * 步骤流：SELECT → VERIFY → PREVIEW → SCOPE → EXECUTE → RESULT；
 * 任一步失败停留在可重试状态（临时区可清理、数据库恢复走事务原子 + .bak 锚点），
 * **绝不留半更新**。恢复口令仅在内存暂存（[passphrase]，reset 时清空），不落盘不进日志。
 */
class EncryptedBackupViewModel(
    application: Application,
    private val manager: EncryptedBackupManager,
    private val cloudSyncPreferences: CloudSyncPreferences,
) : AndroidViewModel(application) {

    /** 向导分步状态。 */
    sealed interface Step {
        /** 步骤 ①：选择备份（远端 .eqb 列表 / 本地文件）。 */
        data object Select : Step

        /** 步骤 ②：下载 + 解密 + Manifest 校验 + 哈希复核（进行中）。 */
        data class Verifying(val message: String) : Step

        /** 步骤 ③④：内容预览 + 范围选择（plan 已就绪）。 */
        data class Preview(
            val verified: EncryptedBackupManager.VerifiedBundle,
            val plan: RestorePlanner.RestorePlan,
        ) : Step

        /** 步骤 ⑤：执行中。 */
        data class Executing(val message: String) : Step

        /** 步骤 ⑥：结果（成功/部分成功账面）。 */
        data class Result(val execution: EncryptedBackupManager.RestoreExecution) : Step

        /** 失败（可重试；可 reset 回 SELECT）。 */
        data class Failed(val message: String) : Step
    }

    private val _step = MutableStateFlow<Step>(Step.Select)
    val step: StateFlow<Step> = _step.asStateFlow()

    /** 创建备份的进行中标记（创建+上传共用）。 */
    private val _creating = MutableStateFlow(false)
    val creating: StateFlow<Boolean> = _creating.asStateFlow()

    private val _createFeedback = MutableStateFlow<String?>(null)
    val createFeedback: StateFlow<String?> = _createFeedback.asStateFlow()

    private val _mediaSyncEncryptionEnabled = MutableStateFlow(cloudSyncPreferences.mediaSyncEncryptionEnabled)
    val mediaSyncEncryptionEnabled: StateFlow<Boolean> = _mediaSyncEncryptionEnabled.asStateFlow()

    /** 口令仅内存暂存；向导结束/重置时清空。 */
    private var passphrase: String = ""

    // ---------------- 恢复口令管理 ----------------

    fun hasRecoveryPassphrase(): Boolean = manager.recoveryKeyStore() != null

    fun setRecoveryPassphrase(newPassphrase: String, confirm: String): String? {
        if (newPassphrase.length < 6) return "恢复口令至少 6 位"
        if (newPassphrase != confirm) return "两次输入不一致"
        manager.setRecoveryPassphrase(newPassphrase)
        return null
    }

    fun submitPassphrase(input: String): Boolean {
        if (!manager.verifyRecoveryPassphrase(input)) return false
        passphrase = input
        return true
    }

    /** First-device initialization or retry after a failed key-envelope upload. */
    suspend fun initializeMediaSyncEncryption(input: String): Result<Unit> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                require(manager.verifyRecoveryPassphrase(input)) { "恢复口令不匹配" }
                val localStore = cloudSyncPreferences.mediaSyncKeyStore()
                val keyManager = EncryptedMediaSyncKeyManager(localStore)
                var envelope = cloudSyncPreferences.mediaSyncKeyEnvelope()
                if (envelope == null) {
                    envelope = keyManager.initialize(input)
                    cloudSyncPreferences.saveMediaSyncKeyEnvelope(envelope)
                } else {
                    keyManager.unlock(input, envelope)
                }
                val account = cloudSyncPreferences.currentAccount()
                require(account.isComplete) { "请先配置并测试 WebDAV 连接" }
                val credential = WebDavCredential(
                    serverUrl = account.serverUrl,
                    username = account.username,
                    password = account.password,
                    remotePath = if (cloudSyncPreferences.providerId == "ctfile") "" else account.remotePath,
                )
                val engine = WebDavEngine { cloudSyncPreferences.allowInsecureTls }
                EncryptedWebDavSync.publishKeyEnvelope(
                    getApplication<Application>(), cloudSyncPreferences, engine, credential,
                ).getOrThrow()
                cloudSyncPreferences.mediaSyncEncryptionEnabled = true
                _mediaSyncEncryptionEnabled.value = true
                passphrase = input
            }
        }

    /** New-device path: fetch remote key envelope, verify recovery phrase, then wrap master locally. */
    suspend fun unlockMediaSyncEncryption(input: String): Result<Unit> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                require(manager.verifyRecoveryPassphrase(input)) { "请先在本机设置与网盘相同的恢复口令" }
                val envelope = EncryptedWebDavSync.fetchKeyEnvelope(
                    getApplication<Application>(), cloudSyncPreferences,
                ).getOrThrow()
                EncryptedMediaSyncKeyManager(cloudSyncPreferences.mediaSyncKeyStore()).unlock(input, envelope)
                cloudSyncPreferences.saveMediaSyncKeyEnvelope(envelope)
                cloudSyncPreferences.mediaSyncEncryptionEnabled = true
                _mediaSyncEncryptionEnabled.value = true
                passphrase = input
            }
        }

    fun disableMediaSyncEncryption() {
        cloudSyncPreferences.mediaSyncEncryptionEnabled = false
        _mediaSyncEncryptionEnabled.value = false
    }

    // ---------------- 向导：创建加密备份 ----------------

    /** 创建加密备份并上传 WebDAV（未配置 WebDAV 时仅生成到临时区，路径在反馈中提示）。 */
    fun createAndUpload() {
        if (_creating.value) return
        if (passphrase.isEmpty()) {
            _createFeedback.value = "请先输入恢复口令验证后再创建"
            return
        }
        _creating.value = true
        _createFeedback.value = null
        viewModelScope.launch(Dispatchers.IO) {
            manager.createEncryptedBackup(readPassphrase()).fold(
                onSuccess = { bundle ->
                    val prefs = cloudSyncPreferences
                    val account = prefs.currentAccount()
                    if (prefs.enabled && account.verified && account.isComplete) {
                        manager.uploadBundle(prefs, bundle).fold(
                            onSuccess = {
                                _createFeedback.value = "加密备份已上传：${bundle.name}"
                            },
                            onFailure = { error ->
                                _createFeedback.value = "已生成但上传失败：${error.message ?: "未知错误"}"
                            },
                        )
                    } else {
                        _createFeedback.value = "已生成（WebDAV 未启用，未上传）：${bundle.name}"
                    }
                    _creating.value = false
                },
                onFailure = { error ->
                    _createFeedback.value = "创建失败：${error.message ?: "未知错误"}"
                    _creating.value = false
                },
            )
        }
    }

    /** UI 侧拉取远端 .eqb 名单（新→旧，取前若干条展示）。 */
    suspend fun listRemoteBundlesForUi(): Result<List<String>> =
        manager.listRemoteBundles(cloudSyncPreferences).map { list -> list.map { it.name } }

    private fun readPassphrase(): String {
        // 创建走 verifier 校验；此处需要真口令派生密钥——向导内输入后暂存内存。
        // 口令未在内存时由 UI 先走 submitPassphrase。
        return passphrase
    }

    // ---------------- 向导：恢复流程 ----------------

    /** 选择远端 .eqb（下载 → 校验）。 */
    fun startRemoteRestore(remoteName: String) {
        _step.value = Step.Verifying("正在下载备份…")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val downloaded = manager.downloadBundle(cloudSyncPreferences, remoteName).getOrThrow()
                openAndPlan(downloaded)
            }.onFailure { error -> fail(error) }
        }
    }

    /** 选择本地 .eqb（content:// Uri 拷贝到临时区 → 校验）。 */
    fun startLocalRestore(uri: Uri) {
        _step.value = Step.Verifying("正在读取备份…")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val context = getApplication<Application>()
                val local = java.io.File(managerTempDir(), "local-${System.currentTimeMillis()}.eqb")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    local.outputStream().use { input.copyTo(it) }
                } ?: error("无法读取所选文件")
                openAndPlan(local)
            }.onFailure { error -> fail(error) }
        }
    }

    private suspend fun openAndPlan(bundle: java.io.File) {
        val verified = manager.openBundle(bundle, passphrase)
        val plan = manager.buildPlan(verified, RestorePlanner.Scope.ALL)
        _step.value = Step.Preview(verified, plan)
    }

    /** 变更范围后重算计划（PREVIEW 内调整）。 */
    fun replan(verified: EncryptedBackupManager.VerifiedBundle, scope: RestorePlanner.Scope) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { manager.buildPlan(verified, scope) }
                .onSuccess { _step.value = Step.Preview(verified, it) }
                .onFailure { fail(it) }
        }
    }

    /** 确认执行恢复（SCOPE 确认后）。 */
    fun executeRestore(
        verified: EncryptedBackupManager.VerifiedBundle,
        plan: RestorePlanner.RestorePlan,
        conflictCopyEnabled: Boolean,
    ) {
        _step.value = Step.Executing("正在恢复…")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                // 元数据恢复走合并语义（INSERT OR IGNORE，不静默覆盖本地已有记录）；
                // 整体替换语义保留在既有「手动导入」链路（REPLACE + 安全快照）。
                manager.executeRestore(verified, plan, RestoreMode.MERGE, conflictCopyEnabled)
                    .getOrThrow()
            }.fold(
                onSuccess = { execution ->
                    runCatching { manager.cleanupTemp() }
                    _step.value = Step.Result(execution)
                },
                onFailure = { error -> fail(error) },
            )
        }
    }

    /** 回到选择步骤（重试/取消；清理临时区与内存口令）。 */
    fun reset() {
        runCatching { manager.cleanupTemp() }
        passphrase = ""
        _step.value = Step.Select
    }

    fun clearCreateFeedback() {
        _createFeedback.value = null
    }

    private fun managerTempDir(): java.io.File =
        java.io.File(getApplication<Application>().cacheDir, "encrypted_backup_wizard")

    private fun fail(error: Throwable) {
        val message = when (error) {
            is BackupPassphraseException -> error.message ?: "恢复口令错误"
            else -> error.message ?: "未知错误"
        }
        _step.value = Step.Failed(message)
    }
}

/** 容器装配入口（工厂共用）。 */
