package com.ed.edqiu.backup.recovery

import com.ed.edqiu.backup.manifest.BackupManifest
import com.ed.edqiu.backup.manifest.BackupManifest.ManifestEntry
import java.io.File

/**
 * 阶段 6 冲突最小治理（任务书 9.4；设计文档 PHASE6_BACKUP_DESIGN.md §4）——纯 JVM 可测。
 *
 * 治理语义（媒体本体由现有 WebDAV 双向同步治理——同名 conflict 改名约定，不重复建第二套）：
 * - **元数据冲突（db/prefs）**：按时间新者胜——manifest.createdAt > 本地文件 lastModified →
 *   备份版落位；本地较新 → 默认保留本地，可选「远端版另存 `name.conflict-<ts>.ext` 副本
 *   后仍以备份版落位」（与 WebDavSyncService.preserveRemoteCopy 同名约定）；
 * - **删除传播（tombstone）**：与阶段 4 回收站同语义——匹配本地文件移入 `.trash/` +
 *   记 deleted_media，30 天内可恢复，**绝不直接真删**；本地回收站已有不早于 tombstone
 *   的记录时不动作；
 * - **变更摘要**：执行前产出 [RestorePlan]（新增/更新/冲突/tombstone 计数）供向导预览。
 *
 * 本规划器只产出计划不做 IO 动作；执行由 EncryptedBackupManager 按计划原子进行。
 */
object RestorePlanner {

    /** Only simple Android SharedPreferences XML basenames may be restored. */
    fun isSafePrefsFileName(name: String): Boolean =
        name.length in 5..255 && name.endsWith(".xml", ignoreCase = true) &&
            name == File(name).name && !name.contains('/') && !name.contains('\\') &&
            name != ".xml" && name.none { it.code < 0x20 || it == ':' }

    /** 本地文件现状快照（exists + lastModified + 内容 sha256）。 */
    data class LocalFileState(
        val exists: Boolean,
        val lastModified: Long = 0L,
        val sha256: String = "",
    )

    /** 恢复范围（任务书 9.5）。 */
    enum class Scope { ALL, DATABASE_ONLY, MEDIA_ONLY }

    /** 媒体覆盖面报告（媒体本体不在 .eqb 内，实际补齐走现有媒体双向同步）。 */
    data class MediaCoverage(
        val inBackupCount: Int,
        /** 本地缺失、将由媒体同步补齐的条数。 */
        val missingLocally: Int,
        val tombstoneCount: Int,
    )

    /** 恢复执行计划：变更摘要 + 逐文件动作。 */
    data class RestorePlan(
        /** 新增（本地缺失的 prefs 文件）。 */
        val addedCount: Int,
        /** 更新（备份版较新且内容有差异，覆盖本地）。 */
        val updatedCount: Int,
        /** 冲突（本地较新；按策略保留本地或另存副本后落位）。 */
        val conflictCount: Int,
        /** tombstone 将移入 .trash/ 的文件数（可执行）。 */
        val tombstoneCount: Int,
        /** db 备份条目数（走 HistoryBackupRepository 事务恢复，不按文件计数）。 */
        val dbEntryCount: Int,
        /** 媒体覆盖面（仅报告，媒体本体走现有同步）。 */
        val mediaCoverage: MediaCoverage,
        val actions: List<Action>,
    ) {
        sealed interface Action {
            /** 本地缺失，从备份落位。 */
            data class Add(val entry: ManifestEntry) : Action

            /** 备份版较新且内容有差异，覆盖本地。 */
            data class Update(val entry: ManifestEntry, val localFile: File) : Action

            /** 本地较新：另存本地版副本后以备份版落位（冲突治理选项开启时）。 */
            data class ReplaceWithConflictCopy(val entry: ManifestEntry, val localFile: File) : Action

            /** tombstone：本地文件移入 .trash/（写 deleted_media，可恢复）。 */
            data class Trash(val tombstone: BackupManifest.Tombstone, val localFile: File) : Action
        }

        /** 是否有任何实际变更（向导「无变更可直接完成」分支）。 */
        val hasChanges: Boolean
            get() = addedCount > 0 || updatedCount > 0 || conflictCount > 0 ||
                tombstoneCount > 0 || dbEntryCount > 0
    }

    /**
     * 生成恢复计划。
     *
     * @param manifest 备份 Manifest（已解密 + 校验通过）
     * @param localPrefs 各 prefs 条目本地现状（relativePath → 状态；缺失 = 不存在）
     * @param localMedia 本地媒体文件名 → 文件（tombstone 执行面）；回收站已删时间按名索引
     * @param trashTimes 本地 deleted_media 回收站记录（文件名 → 最近 deletedAt）
     * @param scope 恢复范围
     */
    fun plan(
        manifest: BackupManifest,
        localPrefs: Map<String, LocalFileState>,
        localMedia: Map<String, File>,
        trashTimes: Map<String, Long>,
        scope: Scope,
    ): RestorePlan {
        val actions = mutableListOf<RestorePlan.Action>()
        var added = 0
        var updated = 0
        var conflict = 0
        var trashed = 0

        // ① prefs 元数据条目：新者胜 + 冲突副本（仅 ALL / 非 MEDIA_ONLY 时处理）
        if (scope != Scope.MEDIA_ONLY) {
            for (entry in manifest.entriesOf("prefs")) {
                val local = localPrefs[entry.relativePath]
                when {
                    local == null || !local.exists -> {
                        actions += RestorePlan.Action.Add(entry)
                        added++
                    }
                    local.sha256 == entry.sha256 -> Unit // 内容一致，跳过
                    manifest.createdAt > local.lastModified -> {
                        actions += RestorePlan.Action.Update(entry, File(entry.relativePath))
                        updated++
                    }
                    else -> {
                        // 本地较新：默认保留本地；冲突治理选项开启时走 ReplaceWithConflictCopy
                        actions += RestorePlan.Action.ReplaceWithConflictCopy(
                            entry,
                            File(entry.relativePath),
                        )
                        conflict++
                    }
                }
            }
        }

        // ② tombstone：删除传播按回收站语义（仅 ALL）
        if (scope == Scope.ALL) {
            for (tombstone in manifest.tombstones) {
                val file = localMedia[tombstone.fileName] ?: continue
                if (!file.exists()) continue
                if ((trashTimes[tombstone.fileName] ?: 0L) >= tombstone.deletedAt) continue
                actions += RestorePlan.Action.Trash(tombstone, file)
                trashed++
            }
        }

        // ③ 媒体覆盖面（仅报告；本体由现有 WebDAV 双向同步对账补齐）
        val mediaEntries = manifest.entriesOf("media")
        val mediaCoverage = MediaCoverage(
            inBackupCount = mediaEntries.size,
            missingLocally = if (scope == Scope.DATABASE_ONLY) 0
            else mediaEntries.count { localMedia[it.relativePath]?.exists() != true },
            tombstoneCount = manifest.tombstones.size,
        )

        return RestorePlan(
            addedCount = added,
            updatedCount = updated,
            conflictCount = conflict,
            tombstoneCount = trashed,
            dbEntryCount = manifest.entriesOf("db").size,
            mediaCoverage = mediaCoverage,
            actions = actions,
        )
    }

    /** 冲突副本文件名（与 WebDavSyncService.preserveRemoteCopy 同约定）。 */
    fun conflictCopyName(fileName: String, now: Long): String {
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date(now))
        return "$base.conflict-$stamp$ext"
    }

    /** 变更摘要一行文案（向导 PREVIEW/RESULT 复用）。 */
    fun summarize(plan: RestorePlan): String = buildString {
        append("数据新增 ${plan.addedCount}，更新 ${plan.updatedCount}，冲突 ${plan.conflictCount}")
        if (plan.tombstoneCount > 0) append("，移入回收站 ${plan.tombstoneCount}")
        append("；媒体在备份清单中 ${plan.mediaCoverage.inBackupCount} 项" +
            "（本地缺 ${plan.mediaCoverage.missingLocally}，由媒体同步补齐）")
    }
}
