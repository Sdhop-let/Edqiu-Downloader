# 阶段 6：WebDAV/远程备份升级设计（Manifest 版本化 + 客户端加密 + 恢复向导 + 冲突治理）

> 任务书 §9。产品原则：保留现有 WebDAV 实现（WebDavEngine 双向同步 + HistoryBackupRepository
> JSON 备份），只补恢复、冲突治理与安全性，**不重写第二套互不兼容的同步系统**。

## 0. 现状锚点（审计核实）

- `backup/provider/WebDavEngine.kt`：媒体文件双向同步（PROPFIND 对账 + 断点续传 + 冲突改名
  `*.conflict-<ts>.ext`），**不含数据库/偏好备份**。
- `data/backup/HistoryBackupRepository.kt`：收件箱/回收站/订阅 JSON 备份 → 本地或 SAF 目录，
  明文；恢复走 `restore(mode)` 事务 + REPLACE 前置安全快照。
- 凭据走 `SecretBox`（AndroidKeyStore AES/GCM）；备份 payload 不含凭证。
- 阶段 4：`deleted_media` 回收站表 + `<下载目录>/.trash/`（30 天保留期，语义=可恢复）。

## 1. 加密备份包（.eqb）

新增单文件加密备份包 `Edqiu-encrypted-<yyyyMMdd-HHmmss>.eqb`，与现有两条链路并存、互不替换：

```
.eqb 文件布局：
[EncryptedEnvelope Blob]           ← BackupCrypto 加密的 envelope JSON（见 §2 头格式）
[4B BE: manifestLen][manifest JSON]← BackupManifest 明文 JSON（见 §3；不含任何敏感数据）
```

- envelope = `HistoryBackupRepository.createBackupText()` 的 JSON（收件箱/回收站/订阅，复用
  现有 codec，恢复走现有 `readAndValidate`/`restore`，**不新写恢复管线**）+ 非敏感偏好 XML。
- 偏好 XML **排除清单**（敏感面红线，正则匹配文件名前缀）：`third_party_api`（第三方 API Key）、
  `cookies`（会话 Cookie）、`cloud_sync`（WebDAV 配置与 Keystore 密文——换机后密文不可解，
  备了也无用）、`secret`。命中即不纳入，宁缺勿漏。
- 媒体文件**不进 .eqb**（大文件重复传输违反不重写原则）：Manifest 记录媒体清单
  （sha256 复用 download_history.sha256 / HashComputeWorker 产出，缺失时备份时流式现算），
  媒体本体继续走现有 WebDavEngine 双向同步。

## 2. 加密方案（BackupCrypto，javax.crypto 内置，零新依赖）

- 算法：AES-256-GCM（`AES/GCM/NoPadding`），nonce 12B `SecureRandom`，tag 128bit，**不自造协议**。
- KDF：PBKDF2-HMAC-SHA256，**210_000 迭代** + 16B 随机盐（OWASP 2023 推荐值），
  输出 48B = 前 32B AES key + 后 16B verifier。Argon2 需第三方依赖，违反零依赖原则——
  参数迭代次数作为头字段版本化，未来可无损升级。
- **恢复口令是唯一跨机信任根**：口令本身不落盘；本机只存 `salt(16B) + verifier(16B)`（hex，
  前缀 `eqk:v1:`），验证走常数时间 `MessageDigest.isEqual`。Keystore 不参与加密备份
  （单机不可导出密钥对换机恢复无意义，只做 WebDAV 密码本机缓存——现状保持）。
- 文件头版本化封装（decrypt 自描述）：

```
magic "EDQB"(4B) | formatVer(1B=1) | kdfIters(4B BE) | salt(16B) | nonce(12B) | GCM 密文+tag
AAD = 头部全部字节（参数与密文绑定，防篡改/参数置换）
```

- 错误口令 → GCM tag 校验失败（AEADBadTagException）→ 明确报「恢复口令错误」，不静默。

## 3. BackupManifest（kotlinx.serialization JSON）

```kotlin
@Serializable data class BackupManifest(
  val schemaVersion: Int = 1,
  val backupId: String,          // UUID，每份备份独立
  val deviceId: String,          // 首次生成随机 UUID 持久化（不用硬件标识）
  val createdAt: Long,
  val appVersion: String,
  val dbSchemaVersion: Int,      // 收件箱库版本（仅元数据，恢复时提示不阻断）
  val crypto: CryptoParams,      // algorithm / kdf / iterations（与头冗余，便于人工审计）
  val entries: List<ManifestEntry>,   // db/prefs 实体条目（.eqb 内）+ media 清单（引用）
  val tombstones: List<Tombstone>,    // 删除传播记录
)
@Serializable data class ManifestEntry(
  val relativePath: String, val size: Long, val sha256: String,
  val mediaId: String? = null,        // 仅 media 条目 = download_history.id
  val dataType: String,               // "db" | "prefs" | "media"
  val updatedAt: Long = 0,
)
@Serializable data class Tombstone(
  val id: String, val fileName: String, val deletedAt: Long, val sha256: String? = null,
)
```

- **红线**：不含 Cookie/Token/密码/签名 URL/私钥——manifest 只有哈希与路径。

## 4. 冲突与删除治理（RestorePlanner，纯 JVM 可测）

- **元数据冲突**（db JSON 恢复）：复用现有 `RestoreMode.MERGE`（INSERT OR IGNORE，新记录
  不覆盖本地已有）与 `REPLACE`（前置快照）语义；「新者胜」以 `manifest.createdAt` 与本地
  最近备份时间比较，向导明示采用哪种模式。
- **媒体冲突**：manifest.createdAt > 本地文件 lastModified → 远端版落位；否则本地版保留，
  远端版另存 `name.conflict-<ts>.ext` 副本（与 WebDavSyncService.preserveRemoteCopy 同名约定）。
- **删除传播（tombstone）**：恢复应用 manifest.tombstones——匹配本地文件且 `deletedAt` 晚于
  本地回收站同名记录时，**移入 `.trash/` + 写 `deleted_media`**（复用阶段 4 回收站语义，
  30 天内可恢复；绝不直接真删）。
- **变更摘要**：执行前输出 `RestorePlan(addedCount, updatedCount, conflictCount, tombstoneCount)`
  供向导预览确认。

## 5. 恢复向导（分步状态机，备份设置页扩展）

```
SELECT → VERIFY → PREVIEW → SCOPE → EXECUTE → RESULT（任一步失败可重试，不留半更新）
```

1. SELECT：列出当前 WebDAV 远端目录内 `.eqb`（复用 WebDavEngine.listDirectory）或本地文件；
2. VERIFY：下载到临时区 → 解密（口令验证）→ 解析 manifest → 逐条目 sha256 复核（流式）；
3. PREVIEW：条目计数 + createdAt + 来源设备摘要；
4. SCOPE：全部 / 仅数据库 / 仅媒体清单参考；冲突治理选项（新者胜默认 / 冲突另存副本）；
5. EXECUTE：临时区展开 → **恢复数据库前先把现库复制为 `xinvox.db.bak-<ts>`** → db 走
   `HistoryBackupRepository.restore`（事务原子）→ prefs XML tmp+rename 原子落位（重启生效）
   → tombstone 进 .trash；
6. RESULT：计数账面；失败时清理临时区、保留 .bak 提示回滚路径，绝不半更新。

## 6. 文件清单

| 文件 | 职责 |
|---|---|
| `backup/manifest/BackupManifest.kt` | 数据类 + JSON codec + 流式 sha256 |
| `backup/crypto/BackupCrypto.kt` | AES-GCM + PBKDF2 + verifier + 头版本化 |
| `backup/recovery/RestorePlanner.kt` | 变更摘要/新者胜/冲突副本/tombstone 计划（纯 JVM） |
| `backup/recovery/EncryptedBackupManager.kt` | 打包/上传/下载/执行恢复（Android 侧编排） |
| `ui/settings/EncryptedBackupViewModel.kt` | 向导分步状态机（口令仅内存暂存） |
| `ui/settings/EncryptedBackupSection.kt` | 向导 UI（分步状态机 Composable） |
| `di/AppContainer.kt` | 装配 EncryptedBackupManager |
| `ui/settings/SettingsScreen.kt` | 备份区挂接新 Section |

## 7. 测试（纯 JVM，app/src/test）

Manifest 序列化往返、加密往返（错误口令失败 / AAD 篡改失败）、KDF 参数固定性（常量断言）、
verifier 验证与常数时间比较、RestorePlanner 新者胜/冲突副本/tombstone 语义/变更摘要计数。

## 8. 兼容性声明与遗留项

- 现有 WebDAV 媒体双向同步、明文 JSON 备份、自动备份 Worker **全部保持原行为**；
  .eqb 为增量能力（用户主动开启）。
- 遗留（后续阶段）：tombstone 的定时自动同步传播（当前仅在恢复向导应用）；WebDAV 明文传输
  （P1-2 全局 cleartext 开关不动，建议用户使用 https，文档已述）；Argon2 升级路径；
  prefs 恢复需重启生效的提示优化。
