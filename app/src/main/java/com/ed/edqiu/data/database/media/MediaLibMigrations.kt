package com.ed.edqiu.data.database.media

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 阶段 4（2026-11-28 S1 已接线）：AppDatabase v17→v18 迁移 SQL。
 *
 * 接线完成状态（docs/archive/PHASE4_MEDIA_LIB_DESIGN.md §9）：
 * 1. AppDatabase version = 18，exportSchema = true（17.json 基线已锁定）；
 * 2. entities 数组已追加 MediaLibEntities.kt 的 6 个实体；
 * 3. download_history 实体已追加 7 列：
 *    isFavorite(默认0)/favoritedAt/sha256/videoCodec/videoBitrate/videoFrameRate/fileMissing(默认0)；
 * 4. 本迁移对象已加入 addMigrations；
 * 5. androidTest 迁移测试已就位（AppDatabaseMigrationTest.kt）。
 *
 * 铁律：本迁移全部为增量变更（加列/建表/建索引），无 DROP/重建，
 * 代码回滚（revert）后旧代码读旧实体无损（设计文档 §4.3）。
 */
object MediaLibMigrations {

    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(database: SupportSQLiteDatabase) {
            // ---- ① download_history 加列（可空/带默认值，存量行零搬运） ----
            database.execSQL(
                "ALTER TABLE download_history ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0"
            )
            database.execSQL("ALTER TABLE download_history ADD COLUMN favoritedAt INTEGER")
            database.execSQL("ALTER TABLE download_history ADD COLUMN sha256 TEXT")
            database.execSQL("ALTER TABLE download_history ADD COLUMN videoCodec TEXT")
            database.execSQL("ALTER TABLE download_history ADD COLUMN videoBitrate INTEGER")
            database.execSQL("ALTER TABLE download_history ADD COLUMN videoFrameRate REAL")
            database.execSQL(
                "ALTER TABLE download_history ADD COLUMN fileMissing INTEGER NOT NULL DEFAULT 0"
            )

            // ---- ② 新索引（设计文档 §3.3） ----
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_download_history_uploader` " +
                    "ON `download_history` (`uploader`)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_download_history_isFavorite` " +
                    "ON `download_history` (`isFavorite`)"
            )

            // ---- ③ 新表：media_collections ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_collections` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_media_collections_name` " +
                    "ON `media_collections` (`name`)"
            )

            // ---- ④ 新表：collection_media_cross_ref（FK CASCADE + 反向索引） ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `collection_media_cross_ref` (
                    `collectionId` INTEGER NOT NULL,
                    `mediaId` TEXT NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`collectionId`, `mediaId`),
                    FOREIGN KEY(`collectionId`) REFERENCES `media_collections`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`mediaId`) REFERENCES `download_history`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_collection_media_cross_ref_mediaId` " +
                    "ON `collection_media_cross_ref` (`mediaId`)"
            )

            // ---- ⑤ 新表：tags ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `tags` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tags_name` ON `tags` (`name`)"
            )

            // ---- ⑥ 新表：media_tag_cross_ref ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_tag_cross_ref` (
                    `tagId` INTEGER NOT NULL,
                    `mediaId` TEXT NOT NULL,
                    PRIMARY KEY(`tagId`, `mediaId`),
                    FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`mediaId`) REFERENCES `download_history`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_media_tag_cross_ref_mediaId` " +
                    "ON `media_tag_cross_ref` (`mediaId`)"
            )

            // ---- ⑦ 新表：playback_progress ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playback_progress` (
                    `mediaId` TEXT NOT NULL,
                    `positionMs` INTEGER NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`mediaId`),
                    FOREIGN KEY(`mediaId`) REFERENCES `download_history`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_playback_progress_updatedAt` " +
                    "ON `playback_progress` (`updatedAt`)"
            )

            // ---- ⑧ 新表：deleted_media（媒体文件回收站，无 FK——媒体行删除后独立存活） ----
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `deleted_media` (
                    `id` TEXT NOT NULL,
                    `filePath` TEXT NOT NULL,
                    `fileName` TEXT NOT NULL,
                    `fileSize` INTEGER NOT NULL,
                    `deletedAt` INTEGER NOT NULL,
                    `sha256` TEXT,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_deleted_media_deletedAt` " +
                    "ON `deleted_media` (`deletedAt`)"
            )
        }
    }
}

/**
 * 迁移测试模板（androidTest；前提：17.json 基线已提交，见设计文档 §2/§4.2）。
 * 依赖（build.gradle.kts androidTest 块需追加）：androidx.room:room-testing:2.8.5
 *
 * ```kotlin
 * @RunWith(AndroidJUnit4::class)
 * class AppDatabaseMigrationTest {
 *     private val TEST_DB = "migration-test"
 *     private val helper = MigrationTestHelper(
 *         InstrumentationRegistry.getInstrumentation(),
 *         AppDatabase::class.java,
 *     )
 *
 *     @Test fun migrate17To18_preservesDataAndCreatesTables() {
 *         helper.createDatabase(TEST_DB, 17).apply {
 *             execSQL("INSERT INTO download_history (id,url,title,thumbnail,uploader,quality," +
 *                 "mediaIndex,mediaType,filePath,fileSize,duration,createdAt,completedAt) " +
 *                 "VALUES ('t1_0_VIDEO','https://x.com/i/status/1','t','th','u','q',NULL,'VIDEO'," +
 *                 "'/p/f.mp4',100,5,1,2)")
 *             close()
 *         }
 *         val db = helper.runMigrationsAndValidate(TEST_DB, 18, true, MediaLibMigrations.MIGRATION_17_18)
 *         // ① 旧列原样
 *         db.query("SELECT id, uploader, fileSize FROM download_history").use { c ->
 *             check(c.moveToFirst() && c.getString(0) == "t1_0_VIDEO" && c.getLong(2) == 100L)
 *         }
 *         // ② 新列默认值
 *         db.query("SELECT isFavorite, fileMissing FROM download_history").use { c ->
 *             check(c.moveToFirst() && c.getInt(0) == 0 && c.getInt(1) == 0)
 *         }
 *         // ③ FK 生效：孤儿 mediaId 应被拒
 *         try {
 *             db.execSQL("INSERT INTO media_tag_cross_ref (tagId, mediaId) VALUES (1, 'ghost')")
 *             error("FK 约束未生效")
 *         } catch (_: android.database.sqlite.SQLiteConstraintException) { /* 期望 */ }
 *         // ④ CASCADE：删媒体行 → 交叉表/进度行自动消失
 *         db.execSQL("INSERT INTO tags (id, name) VALUES (1, 'test')")
 *         db.execSQL("INSERT INTO media_tag_cross_ref (tagId, mediaId) VALUES (1, 't1_0_VIDEO')")
 *         db.execSQL("DELETE FROM download_history WHERE id = 't1_0_VIDEO'")
 *         db.query("SELECT COUNT(*) FROM media_tag_cross_ref").use { c ->
 *             check(c.moveToFirst() && c.getInt(0) == 0)
 *         }
 *         db.close()
 *     }
 * }
 * ```
 *
 * 注：1→17 历史链无 schema 快照，不可自动化测试（设计文档 R-2）；
 * 17→18 起全链必须有 MigrationTestHelper 用例后才允许发布。
 */
