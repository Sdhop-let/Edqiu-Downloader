package com.ed.edqiu.backup.recovery

import com.ed.edqiu.backup.manifest.BackupManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 阶段 6 冲突治理计划测试（纯 JVM）：新者胜 / 冲突副本 / tombstone 语义 / 变更摘要。
 */
class RestorePlannerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun manifest(createdAt: Long, prefsEntries: List<BackupManifest.ManifestEntry> = emptyList()) = BackupManifest(
        backupId = "b-1",
        deviceId = "dev-1",
        createdAt = createdAt,
        appVersion = "test",
        dbSchemaVersion = 8,
        crypto = com.ed.edqiu.backup.manifest.CryptoParams(),
        entries = prefsEntries,
        tombstones = emptyList(),
    )

    private fun prefsEntry(path: String, sha: String) = BackupManifest.ManifestEntry(
        relativePath = path,
        size = 10L,
        sha256 = sha,
        dataType = "prefs",
    )

    @Test
    fun prefsRestoreAcceptsOnlyXmlBasenames() {
        assertTrue(RestorePlanner.isSafePrefsFileName("cloud_sync.xml"))
        assertTrue(RestorePlanner.isSafePrefsFileName("com.ed.edqiu_preferences.xml"))
        assertFalse(RestorePlanner.isSafePrefsFileName("../databases/xinvox.db"))
        assertFalse(RestorePlanner.isSafePrefsFileName("../../outside.xml"))
        assertFalse(RestorePlanner.isSafePrefsFileName("subdir/prefs.xml"))
        assertFalse(RestorePlanner.isSafePrefsFileName("subdir\\prefs.xml"))
        assertFalse(RestorePlanner.isSafePrefsFileName("prefs.xml.part"))
        assertFalse(RestorePlanner.isSafePrefsFileName("prefs.xml\u0000"))
    }

    // ---------------- tombstone 语义（与阶段 4 回收站协同） ----------------

    @Test
    fun `tombstone 新记录 - 本地文件移入回收站（不真删）`() {
        val local = tmp.newFile("video.mp4")
        val tombstone = BackupManifest.Tombstone(id = "m1", fileName = "video.mp4", deletedAt = 2_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 3_000L).copy(tombstones = listOf(tombstone)),
            localPrefs = emptyMap(),
            localMedia = mapOf("video.mp4" to local),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(1, plan.tombstoneCount)
        val action = plan.actions.single() as RestorePlanner.RestorePlan.Action.Trash
        assertEquals(local, action.localFile)
    }

    @Test
    fun `本地回收站已有不早于 tombstone 的记录 - 不重复动作`() {
        val local = tmp.newFile("video.mp4")
        val tombstone = BackupManifest.Tombstone(id = "m1", fileName = "video.mp4", deletedAt = 2_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 3_000L).copy(tombstones = listOf(tombstone)),
            localPrefs = emptyMap(),
            localMedia = mapOf("video.mp4" to local),
            trashTimes = mapOf("video.mp4" to 2_000L), // 同时刻已删除过
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(0, plan.tombstoneCount)
        assertTrue(plan.actions.isEmpty())
    }

    @Test
    fun `tombstone 匹配不到本地文件或文件已不存在 - 跳过`() {
        val tombstone = BackupManifest.Tombstone(id = "m1", fileName = "gone.mp4", deletedAt = 2_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 3_000L).copy(tombstones = listOf(tombstone)),
            localPrefs = emptyMap(),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(0, plan.tombstoneCount)
    }

    @Test
    fun `DATABASE_ONLY 范围不执行 tombstone`() {
        val local = tmp.newFile("video.mp4")
        val tombstone = BackupManifest.Tombstone(id = "m1", fileName = "video.mp4", deletedAt = 2_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 3_000L).copy(tombstones = listOf(tombstone)),
            localPrefs = emptyMap(),
            localMedia = mapOf("video.mp4" to local),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.DATABASE_ONLY,
        )
        assertEquals(0, plan.tombstoneCount)
        assertTrue(plan.actions.isEmpty())
    }

    // ---------------- 元数据冲突（prefs）：新者胜 + 冲突副本 ----------------

    @Test
    fun `备份较新且内容有差异 - 更新本地`() {
        val local = tmp.newFile("settings.xml")
        local.setLastModified(1_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(
                createdAt = 2_000L,
                prefsEntries = listOf(prefsEntry("settings.xml", "new")),
            ),
            localPrefs = mapOf(
                "settings.xml" to RestorePlanner.LocalFileState(exists = true, lastModified = 1_000L, sha256 = "old"),
            ),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(1, plan.updatedCount)
        assertTrue(plan.actions.single() is RestorePlanner.RestorePlan.Action.Update)
    }

    @Test
    fun `本地较新 - 冲突计数（默认保留本地，可选另存副本）`() {
        val local = tmp.newFile("settings.xml")
        local.setLastModified(3_000L)
        val plan = RestorePlanner.plan(
            manifest = manifest(
                createdAt = 2_000L,
                prefsEntries = listOf(prefsEntry("settings.xml", "new")),
            ),
            localPrefs = mapOf(
                "settings.xml" to RestorePlanner.LocalFileState(exists = true, lastModified = 3_000L, sha256 = "old"),
            ),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(1, plan.conflictCount)
        assertTrue(plan.actions.single() is RestorePlanner.RestorePlan.Action.ReplaceWithConflictCopy)
    }

    @Test
    fun `内容一致 - 跳过（不计变更）`() {
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 2_000L),
            localPrefs = mapOf(
                "settings.xml" to RestorePlanner.LocalFileState(exists = true, lastModified = 1_000L, sha256 = "same"),
            ),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        // manifest 无该条目则无动作 —— 需要一条同哈希条目才有意义，这里构造完整对照
        val withEntry = RestorePlanner.plan(
            manifest = manifest(
                createdAt = 2_000L,
                prefsEntries = listOf(prefsEntry("settings.xml", "same")),
            ),
            localPrefs = mapOf(
                "settings.xml" to RestorePlanner.LocalFileState(exists = true, lastModified = 1_000L, sha256 = "same"),
            ),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(0, withEntry.updatedCount)
        assertEquals(0, withEntry.conflictCount)
        assertEquals(0, withEntry.addedCount)
        assertTrue(withEntry.actions.isEmpty())
        // 第一份 manifest（无条目）同样无动作
        assertEquals(0, plan.actions.size)
    }

    @Test
    fun `本地缺失 - 新增`() {
        val plan = RestorePlanner.plan(
            manifest = manifest(
                createdAt = 2_000L,
                prefsEntries = listOf(prefsEntry("new.xml", "aa")),
            ),
            localPrefs = emptyMap(),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(1, plan.addedCount)
        assertTrue(plan.actions.single() is RestorePlanner.RestorePlan.Action.Add)
    }

    // ---------------- 范围与摘要 ----------------

    @Test
    fun `MEDIA_ONLY 范围不动 prefs 条目`() {
        val plan = RestorePlanner.plan(
            manifest = manifest(
                createdAt = 2_000L,
                prefsEntries = listOf(prefsEntry("new.xml", "aa")),
            ),
            localPrefs = emptyMap(),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.MEDIA_ONLY,
        )
        assertEquals(0, plan.addedCount)
        assertTrue(plan.actions.isEmpty())
    }

    @Test
    fun `媒体覆盖面报告（本体走现有同步，不入包）`() {
        val local = tmp.newFile("have.mp4")
        val mediaEntries = listOf(
            BackupManifest.ManifestEntry("have.mp4", 1, "a", dataType = "media"),
            BackupManifest.ManifestEntry("missing.mp4", 1, "b", dataType = "media"),
        )
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 2_000L).copy(entries = mediaEntries),
            localPrefs = emptyMap(),
            localMedia = mapOf("have.mp4" to local),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        assertEquals(2, plan.mediaCoverage.inBackupCount)
        assertEquals(1, plan.mediaCoverage.missingLocally)
    }

    @Test
    fun `变更摘要包含全部计数`() {
        val local = tmp.newFile("video.mp4")
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 2_000L, prefsEntries = listOf(prefsEntry("new.xml", "aa")))
                .copy(tombstones = listOf(BackupManifest.Tombstone("m1", "video.mp4", 2_000L))),
            localPrefs = emptyMap(),
            localMedia = mapOf("video.mp4" to local),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.ALL,
        )
        val summary = RestorePlanner.summarize(plan)
        assertTrue(summary.contains("新增 1"))
        assertTrue(summary.contains("回收站 1"))
        assertTrue(summary.contains("媒体"))
    }

    @Test
    fun `冲突副本命名与 WebDavSyncService 同约定`() {
        val forFile = RestorePlanner.conflictCopyName("a_b_c.mp4", 0L)
        // 与 preserveRemoteCopy 同约定：base.conflict-<yyyyMMdd-HHmmss>.<ext>（时区无关断言）
        assertTrue(forFile.matches(Regex("a_b_c\\.conflict-\\d{8}-\\d{6}\\.mp4")))
        assertTrue(RestorePlanner.conflictCopyName("novideo", 0L).matches(Regex("novideo\\.conflict-\\d{8}-\\d{6}")))
    }

    @Test
    fun `无变更计划 hasChanges 为 false`() {
        val plan = RestorePlanner.plan(
            manifest = manifest(createdAt = 2_000L),
            localPrefs = emptyMap(),
            localMedia = emptyMap(),
            trashTimes = emptyMap(),
            scope = RestorePlanner.Scope.DATABASE_ONLY,
        )
        assertFalse(plan.hasChanges)
    }
}
