package com.ed.edqiu.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ed.edqiu.backup.recovery.RestorePlanner
import com.ed.edqiu.ui.components.EdqiuTextField
import kotlinx.coroutines.launch

/**
 * 阶段 6 加密备份 + 恢复向导（任务书 9.3/9.5；设计文档 PHASE6_BACKUP_DESIGN.md）。
 *
 * 挂接在设置页「备份与恢复」卡片尾部；分步状态机由 [EncryptedBackupViewModel] 持有，
 * 恢复口令仅在内存暂存，不落盘、不进日志。
 */
@Composable
fun EncryptedBackupSection(
    vm: EncryptedBackupViewModel?,
) {
    if (vm == null) return
    val step by vm.step.collectAsState()
    val creating by vm.creating.collectAsState()
    val createFeedback by vm.createFeedback.collectAsState()
    val mediaEncryptionEnabled by vm.mediaSyncEncryptionEnabled.collectAsState()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "加密备份（端到端）",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "使用恢复口令对备份数据加密后存到网盘（AES-256-GCM）。口令是唯一恢复凭据，" +
                    "丢失后备份无法解密；口令本机不保存。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ── 恢复口令设置（未设置时显示；已设置时只提示状态，不显示任何口令痕迹） ──
            if (!vm.hasRecoveryPassphrase()) {
                var pass1 by remember { mutableStateOf("") }
                var pass2 by remember { mutableStateOf("") }
                var setError by remember { mutableStateOf<String?>(null) }
                EdqiuTextField(
                    value = pass1,
                    onValueChange = { pass1 = it },
                    label = "设置恢复口令（至少 6 位）",
                    singleLine = true,
                )
                EdqiuTextField(
                    value = pass2,
                    onValueChange = { pass2 = it },
                    label = "确认恢复口令",
                    singleLine = true,
                )
                setError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(
                    onClick = { setError = vm.setRecoveryPassphrase(pass1, pass2) },
                    enabled = pass1.isNotBlank() && pass2.isNotBlank(),
                ) { Text("保存口令") }
            } else {
                Text(
                    "已设置恢复口令（本机只保存校验值，不保存口令）",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            HorizontalDivider()

            // ── WebDAV 媒体端到端加密（独立于 .eqb 配置与恢复口令校验值）──
            var mediaPass by remember { mutableStateOf("") }
            var mediaFeedback by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            Text("WebDAV 媒体同步加密", style = MaterialTheme.typography.titleSmall)
            Text(
                "加密媒体正文、文件路径与哈希索引；网盘仍可见对象数量、密文大小和访问时间。" +
                    "旧明文文件会保留，不会在启用时自动删除。请先在各设备设置相同的恢复口令。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            EdqiuTextField(
                value = mediaPass,
                onValueChange = { mediaPass = it },
                label = "输入恢复口令以初始化 / 解锁媒体同步",
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        scope.launch {
                            val result = vm.initializeMediaSyncEncryption(mediaPass)
                            mediaFeedback = result.fold(
                                onSuccess = { "媒体加密已初始化并启用。每台新设备都需用相同恢复口令解锁。" },
                                onFailure = { it.message ?: "媒体加密设置失败" },
                            )
                        }
                    },
                    enabled = mediaPass.isNotBlank(),
                ) { Text(if (mediaEncryptionEnabled) "设置当前网盘密钥" else "初始化本机密钥") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val result = vm.unlockMediaSyncEncryption(mediaPass)
                            mediaFeedback = result.fold(
                                onSuccess = { "已使用恢复口令解锁网盘密钥并启用加密同步。" },
                                onFailure = { it.message ?: "解锁媒体密钥失败" },
                            )
                        }
                    },
                    enabled = mediaPass.isNotBlank(),
                ) { Text("解锁已有网盘密钥") }
                if (mediaEncryptionEnabled) {
                    OutlinedButton(onClick = {
                        vm.disableMediaSyncEncryption()
                        mediaFeedback = "已暂停加密传输；远端密文和旧明文均保留。"
                    }) { Text("暂停加密") }
                }
            }
            mediaFeedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            HorizontalDivider()

            // ── 创建加密备份 ──
            var createPass by remember { mutableStateOf("") }
            EdqiuTextField(
                value = createPass,
                onValueChange = { createPass = it },
                label = "输入恢复口令以创建加密备份",
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (vm.submitPassphrase(createPass)) {
                            vm.createAndUpload()
                        }
                    },
                    enabled = !creating && createPass.isNotBlank(),
                ) { Text(if (creating) "创建中…" else "创建并上传") }
                createFeedback?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            }

            HorizontalDivider()

            // ── 恢复向导（分步状态机） ──
            Text("从加密备份恢复", style = MaterialTheme.typography.titleMedium)
            when (val s = step) {
                EncryptedBackupViewModel.Step.Select -> SelectStep(vm)
                is EncryptedBackupViewModel.Step.Verifying -> Text(
                    s.message + "（解密与哈希校验中）",
                    style = MaterialTheme.typography.bodySmall,
                )
                is EncryptedBackupViewModel.Step.Preview -> PreviewStep(vm, s)
                is EncryptedBackupViewModel.Step.Executing -> Text(
                    s.message + "（数据库恢复为事务原子操作）",
                    style = MaterialTheme.typography.bodySmall,
                )
                is EncryptedBackupViewModel.Step.Result -> {
                    Text("恢复完成", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "数据库恢复：${if (s.execution.dbRestored) "已完成（合并语义，恢复前已复制 .bak）" else "无数据库条目"}，" +
                            "偏好落位 ${s.execution.prefsApplied} 项（冲突副本 ${s.execution.prefsConflictCopied}，重启后生效），" +
                            "移入回收站 ${s.execution.trashed} 项（30 天内可恢复）。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = vm::reset) { Text("完成") }
                }
                is EncryptedBackupViewModel.Step.Failed -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = vm::reset) { Text("返回重试") }
                }
            }
        }
    }
}

/** 步骤 ①：选择备份来源（远端 .eqb 列表 / 本地文件）。 */
@Composable
private fun SelectStep(vm: EncryptedBackupViewModel) {
    var bundles by remember { mutableStateOf<List<String>?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        vm.listRemoteBundlesForUi().fold(
            onSuccess = { bundles = it },
            onFailure = { listError = it.message },
        )
    }
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.startLocalRestore(uri) }

    Text(
        text = "选择网盘上的加密备份，或从本机文件恢复。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    when {
        bundles == null -> Text(listError ?: "正在读取远端备份列表…", style = MaterialTheme.typography.bodySmall)
        bundles.orEmpty().isEmpty() -> Text("远端暂无加密备份（.eqb）", style = MaterialTheme.typography.bodySmall)
        else -> Column {
            bundles.orEmpty().take(5).forEach { name ->
                OutlinedButton(onClick = { vm.startRemoteRestore(name) }, modifier = Modifier.fillMaxWidth()) {
                    Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    OutlinedButton(onClick = { openDocument.launch(arrayOf("*/*")) }) { Text("从本机文件恢复") }
}

/** 步骤 ③④：内容预览 + 范围/冲突治理选项 + 确认执行。 */
@Composable
private fun PreviewStep(
    vm: EncryptedBackupViewModel,
    state: EncryptedBackupViewModel.Step.Preview,
) {
    val manifest = state.verified.manifest
    var conflictCopy by remember { mutableStateOf(true) }
    Text(
        text = "备份时间 ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(manifest.createdAt))}，" +
            "来源设备 ${manifest.deviceId.take(8)}…，共 ${manifest.entries.size} 个条目。",
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        text = RestorePlanner.summarize(state.plan),
        style = MaterialTheme.typography.bodySmall,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "本地较新时另存冲突副本",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = conflictCopy, onCheckedChange = { conflictCopy = it })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.executeRestore(state.verified, state.plan, conflictCopy) }) { Text("开始恢复") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = vm::reset) { Text("取消") }
    }
}
