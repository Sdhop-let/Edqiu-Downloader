package com.ed.edqiu.data.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ed.edqiu.data.database.media.MediaLibMigrations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * AppDatabase v17 → v18 迁移测试（阶段 4 S1，设计文档 docs/archive/PHASE4_MEDIA_LIB_DESIGN.md §4.2）。
 *
 * 前提：app/schemas/com.ed.edqiu.data.database.AppDatabase/17.json 基线已由 S0 编译生成并锁定
 * （build.gradle.kts 已把 schemas 目录注册为 androidTest assets）。
 *
 * 覆盖点（设计文档 §4.2）：
 * ① 旧列数据逐列原样（重点 completedAt/publishedAt/phash/mediaWidth 四个回填资产不丢）；
 * ② 新列默认值正确（isFavorite=0 / fileMissing=0，其余 NULL）；
 * ③ 6 新表存在且 FK 生效（孤儿 mediaId 插入被拒）；
 * ④ CASCADE：删 download_history 行 → 交叉表/播放进度行自动消失；
 * ⑤ runMigrationsAndValidate 自动用 18.json 校验迁移后 schema 与实体定义一致（防线 R-5）。
 *
 * 范围声明（R-2）：1→17 历史链无 schema 快照，不可自动化测试——本类只覆盖 17→18。
 * ⚠️ 需要真机/模拟器执行（androidTest），当前仓库无 CI instrumentation 环境，标注待执行。
 */
@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {

    private val TEST_DB = "appdb-migration-test.db"

    private val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java
    )

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(TEST_DB)
    }

    @Test
    fun migrate17To18_preservesDataAndCreatesTables() {
        // ── ① 以 17.json 建空库（Room 快照建表）并造种子数据：download_history 1 行（v17 全列） ──
        helper.createDatabase(TEST_DB, 17).apply {
            execSQL(
                """
                INSERT INTO download_history (
                    id, url, title, thumbnail, uploader, quality, mediaIndex, mediaType,
                    filePath, fileSize, duration, createdAt, completedAt,
                    publishedAt, phash, avatarUrl, authorName, mediaWidth, mediaHeight
                ) VALUES (
                    't1_0_VIDEO', 'https://x.com/i/status/1', '标题A', 'th.jpg', 'userA', '1080p',
                    NULL, 'VIDEO', '/sdcard/Download/a.mp4', 102400, 5, 111, 222,
                    333, 456789, 'http://avatar/1', '显示名A', 1920, 1080
                )
                """.trimIndent()
            )
            close()
        }

        // ── ② 执行 MIGRATION_17_18 并用 18.json 校验 schema（validateDroppedTables=true） ──
        val db = helper.runMigrationsAndValidate(
            TEST_DB, 18, true, MediaLibMigrations.MIGRATION_17_18
        )

        // ③ 旧列数据逐列断言（回填资产四个重点：completedAt/publishedAt/phash/mediaWidth）
        db.query(
            """
            SELECT id, url, title, thumbnail, uploader, quality, mediaIndex, mediaType,
                   filePath, fileSize, duration, createdAt, completedAt,
                   publishedAt, phash, avatarUrl, authorName, mediaWidth, mediaHeight
            FROM download_history
            """.trimIndent()
        ).use { c ->
            assertTrue("种子行应存在", c.moveToFirst())
            assertEquals("t1_0_VIDEO", c.getString(0))
            assertEquals("https://x.com/i/status/1", c.getString(1))
            assertEquals("标题A", c.getString(2))
            assertEquals("th.jpg", c.getString(3))
            assertEquals("userA", c.getString(4))
            assertEquals("1080p", c.getString(5))
            assertTrue(c.isNull(6))
            assertEquals("VIDEO", c.getString(7))
            assertEquals("/sdcard/Download/a.mp4", c.getString(8))
            assertEquals(102400L, c.getLong(9))
            assertEquals(5L, c.getLong(10))
            assertEquals(111L, c.getLong(11))
            assertEquals(222L, c.getLong(12))
            assertEquals(333L, c.getLong(13))
            assertEquals(456789L, c.getLong(14))
            assertEquals("http://avatar/1", c.getString(15))
            assertEquals("显示名A", c.getString(16))
            assertEquals(1920, c.getInt(17))
            assertEquals(1080, c.getInt(18))
        }

        // ④ 新列默认值：isFavorite=0 / fileMissing=0，其余 NULL
        db.query(
            """
            SELECT isFavorite, favoritedAt, sha256, videoCodec, videoBitrate,
                   videoFrameRate, fileMissing
            FROM download_history
            """.trimIndent()
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertTrue(c.isNull(1))
            assertNull(c.getString(2))
            assertNull(c.getString(3))
            assertTrue(c.isNull(4))
            assertTrue(c.isNull(5))
            assertEquals(0, c.getInt(6))
        }

        // ⑤ FK 生效：孤儿 mediaId 插入交叉表应被拒
        // （Room 生成链路默认 PRAGMA foreign_keys=ON；显式再置一次，防 helper 连接状态差异）
        db.execSQL("PRAGMA foreign_keys = ON")
        val fkRejected = runCatching {
            db.execSQL("INSERT INTO media_tag_cross_ref (tagId, mediaId) VALUES (1, 'ghost_id')")
        }.isFailure
        assertTrue("FK 约束未生效：孤儿 mediaId 被允许插入", fkRejected)

        // ⑥ CASCADE：删媒体行 → 交叉表/播放进度行自动消失
        db.execSQL("INSERT INTO tags (id, name) VALUES (1, '测试标签')")
        db.execSQL("INSERT INTO media_tag_cross_ref (tagId, mediaId) VALUES (1, 't1_0_VIDEO')")
        db.execSQL(
            "INSERT INTO playback_progress (mediaId, positionMs, durationMs, updatedAt) " +
                "VALUES ('t1_0_VIDEO', 1000, 5000, 1)"
        )
        db.execSQL("DELETE FROM download_history WHERE id = 't1_0_VIDEO'")
        db.query("SELECT COUNT(*) FROM media_tag_cross_ref").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("删媒体行后交叉表应级联清空", 0, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM playback_progress").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("删媒体行后播放进度应级联清空", 0, c.getInt(0))
        }
        db.close()
    }
}
