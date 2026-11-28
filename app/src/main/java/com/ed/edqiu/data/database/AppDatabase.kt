package com.ed.edqiu.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ed.edqiu.data.database.media.CollectionMediaCrossRef
import com.ed.edqiu.data.database.media.DeletedMediaEntity
import com.ed.edqiu.data.database.media.MediaCollectionDao
import com.ed.edqiu.data.database.media.MediaCollectionEntity
import com.ed.edqiu.data.database.media.MediaLibMigrations
import com.ed.edqiu.data.database.media.MediaTagDao
import com.ed.edqiu.data.database.media.MediaTagCrossRef
import com.ed.edqiu.data.database.media.PlaybackProgressDao
import com.ed.edqiu.data.database.media.PlaybackProgressEntity
import com.ed.edqiu.data.database.media.DeletedMediaDao
import com.ed.edqiu.data.database.media.TagEntity
import com.ed.edqiu.data.model.MediaType

@Database(
    entities = [
        DownloadHistoryEntity::class,
        SubscriptionEntity::class,
        SubscriptionMessageEntity::class,
        // 阶段4 v18（2026-11-28）：媒体资源管理中心 6 新表（设计文档 §3.2/§7）
        MediaCollectionEntity::class,
        CollectionMediaCrossRef::class,
        TagEntity::class,
        MediaTagCrossRef::class,
        PlaybackProgressEntity::class,
        DeletedMediaEntity::class,
    ],
    version = 18,
    // 2026-11-28 阶段4 S0：首次开启 schema 导出（room.schemaLocation 早已配置于
    // app/build.gradle.kts ksp 块）——本次编译生成 17.json 基线。
    // ⚠️ 待真机验证（设计文档 R-1）：17.json 由实体定义反推生成，与历史手写迁移 SQL
    // 可能存在微小漂移；生产设备数据库禁止任何操作，风险由迁移测试 + 用户装机验收覆盖。
    // 17.json 一经生成即锁定基线，后续版本递增（v18 起）不再改动它。
    exportSchema = true
)
@TypeConverters(AppDatabase.Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun downloadHistoryDao(): DownloadHistoryDao

    abstract fun subscriptionDao(): SubscriptionDao

    abstract fun subscriptionMessageDao(): SubscriptionMessageDao

    // ── 阶段4 v18 媒体库 DAO ──
    abstract fun mediaCollectionDao(): MediaCollectionDao

    abstract fun mediaTagDao(): MediaTagDao

    abstract fun playbackProgressDao(): PlaybackProgressDao

    abstract fun deletedMediaDao(): DeletedMediaDao

    class Converters {
        @TypeConverter
        fun mediaTypeToString(value: MediaType): String = value.name

        @TypeConverter
        fun stringToMediaType(value: String?): MediaType = runCatching {
            MediaType.valueOf(value ?: MediaType.VIDEO.name)
        }.getOrDefault(MediaType.VIDEO)
    }

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureDownloadHistoryColumns(database)
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureDownloadHistoryColumns(database)
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ensureDownloadHistoryColumns(database)
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_tasks` (
                        `id` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `thumbnail` TEXT NOT NULL,
                        `uploader` TEXT NOT NULL,
                        `formatId` TEXT NOT NULL,
                        `quality` TEXT NOT NULL,
                        `ext` TEXT NOT NULL,
                        `mediaType` TEXT NOT NULL,
                        `mediaIndex` INTEGER,
                        `progress` REAL NOT NULL,
                        `etaSeconds` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `outputPath` TEXT NOT NULL,
                        `errorMessage` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `completedAt` INTEGER,
                        `downloaderType` TEXT NOT NULL,
                        `isCancelled` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // 旧版 download_history 混入了作者残留列（authorName/authorAvatar），
                // 与当前实体列集不符，Room 会因 schema 不一致直接崩溃。
                // 重建为标准列集并保留原有数据，同时补建 download_tasks 表。
                database.execSQL("ALTER TABLE `download_history` RENAME TO `download_history_old`")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_history` (
                        `id` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `thumbnail` TEXT NOT NULL,
                        `uploader` TEXT NOT NULL,
                        `quality` TEXT NOT NULL,
                        `mediaIndex` INTEGER,
                        `mediaType` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `fileSize` INTEGER NOT NULL,
                        `duration` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `completedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT INTO `download_history`
                        (`id`,`url`,`title`,`thumbnail`,`uploader`,`quality`,`mediaIndex`,`mediaType`,`filePath`,`fileSize`,`duration`,`createdAt`,`completedAt`)
                    SELECT
                        `id`,`url`,`title`,`thumbnail`,`uploader`,`quality`,`mediaIndex`,`mediaType`,`filePath`,`fileSize`,`duration`,`createdAt`,`completedAt`
                    FROM `download_history_old`
                    """.trimIndent()
                )
                database.execSQL("DROP TABLE `download_history_old`")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_tasks` (
                        `id` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `thumbnail` TEXT NOT NULL,
                        `uploader` TEXT NOT NULL,
                        `formatId` TEXT NOT NULL,
                        `quality` TEXT NOT NULL,
                        `ext` TEXT NOT NULL,
                        `mediaType` TEXT NOT NULL,
                        `mediaIndex` INTEGER,
                        `progress` REAL NOT NULL,
                        `etaSeconds` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `outputPath` TEXT NOT NULL,
                        `errorMessage` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `completedAt` INTEGER,
                        `downloaderType` TEXT NOT NULL,
                        `isCancelled` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                
            }
        }

        /** 2026-09-15：download_history 加推文发布时间（媒体库按发布时间排序，无值垫底）。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN publishedAt INTEGER")
            }
        }

        /**
         * 2026-09-15 v2 批次3/4：
         * ① download_history 加感知哈希 phash（64bit DCT pHash，重复媒体检测）；
         * ② 新建 subscriptions 表（作者订阅自动下载）。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN phash INTEGER")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `subscriptions` (
                        `screenName` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastCheckedAt` INTEGER,
                        `lastVideoAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`screenName`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * 2026-09-16 v1.6.3 播放页作者信息：
         * download_history 加作者头像 avatarUrl 与显示名 authorName（FXTwitter author 来源，
         * sidecar/下载链路写入，DirectoryScanner 扫描回填），播放页显示真头像与 X 风作者行。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN avatarUrl TEXT")
                database.execSQL("ALTER TABLE download_history ADD COLUMN authorName TEXT")
            }
        }

        /**
         * 2026-10 整改（v10）：download_history 补热查询索引——pHash 补算（phash IS NULL）、
         * 发布时间回填（publishedAt IS NULL）、URL/路径配对（url、filePath）此前全表扫描，
         * 目录扫描/媒体库进入/各周期 Worker 每轮都触发。
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_filePath` ON `download_history` (`filePath`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_url` ON `download_history` (`url`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_publishedAt` ON `download_history` (`publishedAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_phash` ON `download_history` (`phash`)")
            }
        }

        /**
         * 2026-10-02 批次B（v11）：download_history 加媒体显示宽高 mediaWidth/mediaHeight
         * （px，视频为旋转校正后的显示尺寸；NULL=未知）。供播放器滑动切条比例动画取比例，
         * 存量记录由 MediaDimensionsBackfillWorker 纯本地回填（MediaMetadataRetriever/BitmapFactory）。
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN mediaWidth INTEGER")
                database.execSQL("ALTER TABLE download_history ADD COLUMN mediaHeight INTEGER")
            }
        }

        /**
         * 2026-10 真正作品订阅（v12）：subscriptions 加 platform 列（twitter/bluesky/
         * instagram），存量订阅默认 twitter；检测器按平台分发（推/ytdlp、蓝/公共 AppView、
         * IG/ytdlp 实验性）。
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE subscriptions ADD COLUMN platform TEXT NOT NULL DEFAULT 'twitter'"
                )
            }
        }

        /**
         * 2026-10-17（v13）：subscriptions 加 lastError/lastErrorAt——检测失败原因持久化，
         * 订阅页展示具体原因（未走代理/代理超时/账号被限/Cookie 失效/接口轮换失败），
         * 杜绝旧版 twitter 通道静默失败却显示「暂无新作品」。
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE subscriptions ADD COLUMN lastError TEXT")
                database.execSQL("ALTER TABLE subscriptions ADD COLUMN lastErrorAt INTEGER")
            }
        }

        /**
         * 2026-10-17（v14）：新建 subscription_messages 表——订阅事件收纳箱
         * （新作品/失败/恢复正常/降级提示），供「作品订阅」页订阅消息分区展示。
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `subscription_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `read` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * 2026-10-17（v15）：subscriptions 加 startFromAt——订阅起始检测日期
         * （null=不限），轮询只捞该日期后发布的推文；存量订阅默认 null 行为不变。
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE subscriptions ADD COLUMN startFromAt INTEGER")
            }
        }

        /**
         * 2026-11-07（v16）：subscriptions 主键 screenName → (screenName, platform) 复合——
         * 旧单列主键下跨平台同 handle 订阅互相整行 REPLACE 覆盖（订阅配置丢失）。
         * SQLite 不能改主键，重建表迁移；数据全量平移，无破坏。
         */
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `subscriptions_new` (
                        `screenName` TEXT NOT NULL,
                        `platform` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastCheckedAt` INTEGER,
                        `lastVideoAt` INTEGER,
                        `lastError` TEXT,
                        `lastErrorAt` INTEGER,
                        `startFromAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`screenName`, `platform`)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT INTO subscriptions_new
                        (screenName, platform, enabled, lastCheckedAt, lastVideoAt, lastError, lastErrorAt, startFromAt, createdAt)
                    SELECT screenName, platform, enabled, lastCheckedAt, lastVideoAt, lastError, lastErrorAt, startFromAt, createdAt
                    FROM subscriptions
                    """.trimIndent()
                )
                database.execSQL("DROP TABLE subscriptions")
                database.execSQL("ALTER TABLE subscriptions_new RENAME TO subscriptions")
            }
        }

        /**
         * 2026-11-21（v17）：删除 download_tasks 死表。全库审计（2026-11-21）证实该层
         * 从未通电：DAO 的 upsert 无任何调用方（updateTask/removeTask 全部依赖已有行）、
         * recoverInterruptedTasks 零调用，任务账本实际完全落在内存 TaskBus + WorkManager
         * 队列上。删除实体与整层死代码（DownloadTaskDao/DownloadTaskEntity/DownloadTaskRepo），
         * 存量表 DROP（表内从未写入过业务数据）。
         */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP TABLE IF EXISTS `download_tasks`")
            }
        }

        /**
         * 阶段4（v18，2026-11-28）：媒体资源管理中心——download_history 加 7 列
         * （isFavorite/favoritedAt/sha256/videoCodec/videoBitrate/videoFrameRate/fileMissing）
         * + 6 新表（合集/交叉表/标签/标签交叉表/播放进度/媒体回收站），全部增量 DDL
         * （ALTER ADD COLUMN + CREATE TABLE/INDEX，无 DROP，存量数据零搬运）。
         * 完整 SQL 见 media/MediaLibMigrations.kt；回滚 = revert 提交（旧代码忽略新列新表）。
         */
        val MIGRATION_17_18 = MediaLibMigrations.MIGRATION_17_18

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "twitter_downloader.db"
                )
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                    MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17,
                    MIGRATION_17_18
                )
                // 2026-10 安全整改：移除 fallbackToDestructiveMigration()——
                // 升级路径 schema 漂移时它会把整库（下载历史/任务/订阅）静默删除重建。
                // 1→9 迁移链完整（含 5_6 重建 download_history 处理旧残留列），升级无需兜底；
                // 仅降级安装（回滚 APK）时允许重建，与 EdqiuDatabase 政策保持一致。
                .fallbackToDestructiveMigrationOnDowngrade()
                .build().also { INSTANCE = it }
            }
        }

        private fun ensureDownloadHistoryColumns(database: SupportSQLiteDatabase) {
            val existingColumns = mutableSetOf<String>()
            database.query("PRAGMA table_info(download_history)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0) existingColumns += cursor.getString(nameIndex)
                }
            }

            if ("mediaIndex" !in existingColumns) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN mediaIndex INTEGER")
            }
            if ("fileSize" !in existingColumns) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN fileSize INTEGER NOT NULL DEFAULT 0")
            }
            if ("duration" !in existingColumns) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN duration INTEGER NOT NULL DEFAULT 0")
            }
            if ("mediaType" !in existingColumns) {
                database.execSQL("ALTER TABLE download_history ADD COLUMN mediaType TEXT NOT NULL DEFAULT 'VIDEO'")
            }
        }
    }
}
