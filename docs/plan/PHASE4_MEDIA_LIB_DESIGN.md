# 阶段 4 设计：媒体库升级为资源管理中心 —— 数据模型与迁移设计

> 设计子任务：任务书第 7 节。仓库 `D:/Edqiu/repo`，分支 `main`，Commit `412847a`。
> 性质：设计文档 + 骨架代码（未接线）。实装代理按本文分批执行；本文所有结论引用真实代码 `文件:行号`。
> 铁律：任何 DB 变更必须有迁移 + 测试 + 回滚路径；禁止 destructive migration；用户数据安全第一。

---

## 1. 双库归属决策

### 1.1 现状（审计 §5 复核，已读码确认）

| 库 | 文件 | 版本 | schema 导出 | 职责 |
|---|---|---|---|---|
| `data/database/AppDatabase` | `twitter_downloader.db` | v17 | **false**（AppDatabase.kt:20） | 媒体域：download_history / subscriptions / subscription_messages |
| `data/db/EdqiuDatabase` | `xinvox.db` | v12 | true（EdqiuDatabase.kt:16，schemas 实存 2..12.json） | 链接域：saved_links（收件箱）/ deleted_link_history（回收站） |

双库一致性无事务保证：`SavedLinkRepository` 同时持两库 DAO（AppContainer.kt:98-111，`libraryDao = AppDatabase...downloadHistoryDao()`），下载去重/状态回写跨库靠 `refreshStatuses` 周期补偿（SavedLinkRepository.kt:328,362,382）。

### 1.2 决策：**新能力全部进 AppDatabase（twitter_downloader.db）**

收藏/合集/标签/PlaybackProgress/媒体详情扩展列全部加入 AppDatabase v18。理由：

1. **归属即数据域**。新能力全部是「已下载媒体」的属性，主数据是 `download_history`（DownloadHistoryEntity.kt:18-48）。收藏状态、合集归属若放 EdqiuDatabase，媒体库列表页每次渲染都要跨库 join（Room 无跨库 JOIN，只能双查内存拼装），且失去外键 CASCADE 保障。
2. **双库漂移已经付过学费**。SavedLinkRepository 跨库回写靠 15min Worker 补偿（FEATURE_MATRIX §7 风险 4），JSON 备份 restore 跨库写「独立事务语义」（HistoryBackupRepository.kt 注释自证）。再往 EdqiuDatabase 塞媒体域数据等于放大同一病灶。
3. **迁移与维护成本最低**。AppDatabase 一条 v17→v18 迁移闭环；建第三库会引入第三套迁移链、第三份 schema 导出、第三处单例（AppDatabase.kt:333 / EdqiuDatabase.kt:211 两个 getInstance 已够）。
4. **未来收敛方向**：长期方向是链接域（saved_links/deleted_link_history）并入 AppDatabase 统一为单库（ EdqiuDatabase 已有退役先例：backup_ledger v9→v10 DROP，EdqiuDatabase.kt:169-179）。本次不动 saved_links（迁移成本大、与 7.x 无关），但**不朝反方向走**——绝不把媒体域数据加进 xinvox.db。

### 1.3 职责边界（决策后的稳定表述）

- **AppDatabase = 媒体域**：已下载媒体、其元数据/收藏/合集/标签/播放进度 + 作者订阅。
- **EdqiuDatabase = 链接域**：收件箱捕获、重试记账、回收站归档。
- 跨域引用仍用现有 tweetId/url 弱关联（SavedLinkRepository.kt:194 的 `getByTweetId` 查重模式不变）。

---

## 2. Schema 导出补齐方案（AppDatabase v17 基线）

### 2.1 关键发现：schemaLocation 已配置，只差一个开关

- `ksp { arg("room.schemaLocation", "$projectDir/schemas") }` **已存在**（app/build.gradle.kts:208-210）——这正是 EdqiuDatabase 2..12.json 能导出的原因。
- 唯一阻断点：`AppDatabase.kt:20` `exportSchema = false`。

### 2.2 方案（实装代理动作，本设计不改文件）

1. `AppDatabase.kt:20` 改 `exportSchema = true`（**版本号保持 17，不递增**——导出的是当前线上 schema 的快照，不是变更）。
2. 编译一次 → KSP 生成 `app/schemas/com.ed.edqiu.data.database.AppDatabase/17.json` → **提交版本控制**（与 EdqiuDatabase 同目录布局）。
3. 后续每次版本递增（v18 起）编译自动产出对应 json，一并提交。

### 2.3 风险与验证步骤（重要）

**风险 R-1：17.json 是「从实体定义反推」而非真机快照。** 若某老设备历史迁移未按预期执行、或 `ensureDownloadHistoryColumns`（AppDatabase.kt:355-376）分支与实体定义出现漂移，17.json 与真机 schema 不一致 → MigrationTestHelper 以 17.json 为基线的测试通过但真机升级失败。

验证步骤（一次性）：
1. 从真机拉库：`adb pull /data/data/com.ed.Edqiu/databases/twitter_downloader.db`（或用户提供的旧版本安装实机）。
2. `sqlite3 twitter_downloader.db ".schema"` 逐表与 17.json 的 `setupQueries`/`entities` 字段比对：列名/列序/NOT NULL/默认值/索引/主键。
3. 重点关注 `download_history`：`mediaIndex` 是否可空、`fileSize/duration` 默认值、四索引（AppDatabase.kt:210-213）与 DownloadHistoryEntity.kt:11-16 声明是否吻合。
4. 比对结果写入 17.json 同目录的 commit message；不一致则先补一条「对齐迁移」再谈 v18。

**风险 R-2：1→17 历史链永远无法自动化测试**（无历史 schema 快照）。接受现状：历史迁移靠逐版 SQL 审读 + 真机回归；能保证的是 **17→18 起全链有测试**。降级安装仍走 `fallbackToDestructiveMigrationOnDowngrade`（AppDatabase.kt:350，既有政策，不扩大）。

---

## 3. 目标 Schema 设计

### 3.1 核心决策：**扩展现有 download_history，不新建 media_items 表**

两条路对比：

| 路线 | 优点 | 缺点 |
|---|---|---|
| A. 扩展 download_history（推荐） | ALTER ADD COLUMN ×N，存量数据零搬运；DirectoryScanner/PhashService/MediaQualityUpgrader/PlayerViewModel/SavedLinkRepository 等全部现有引用点不动（DirectoryScanner.kt:343-366 直接构造实体） | 表继续变宽（已有 18 列，+6 列） |
| B. 新建 media_items + 回填 | 模型更纯净 | ① 全量回填数千行且要迁移 phash/宽高等已回填数据；② 过渡期双源查询；③ PlayerUiState.currentVideo: DownloadHistoryEntity（PlayerViewModel.kt:38）等 UI 直依赖实体，改动半径失控；④ 违背「小步可验收」 |

**结论：路线 A。** 「MediaItem 就是 download_history」——它已经承载 url/作者/分辨率/时长/大小/phash（7.1 详情要求的大部分字段），缺的只是少量扩展列。Author 归一化表延后（见 3.5）。

### 3.2 v18 变更清单

**① download_history 加列（全部可空或带默认值，零数据搬运）：**

| 列 | 类型 | 说明 |
|---|---|---|
| `isFavorite` | INTEGER NOT NULL DEFAULT 0 | 收藏（7.2 favorite；现全工程零实现，FEATURE_MATRIX §4.6） |
| `favoritedAt` | INTEGER | 收藏时间（收藏智能合集排序） |
| `sha256` | TEXT | 内容哈希（7.3 第一层；文件内容不进 Room、哈希进） |
| `videoCodec` | TEXT | 编码（7.1 详情；null=未探测，MediaMetadataRetriever 回填） |
| `videoBitrate` | INTEGER | 码率 bps |
| `videoFrameRate` | REAL | 帧率 |
| `fileMissing` | INTEGER NOT NULL DEFAULT 0 | 文件缺失标记（见 §6.4 重定位设计，替代静默删行） |

**② 新表（对齐 7.2 模型）：**

```
media_collections        — 自定义合集
  id INTEGER PK AUTOINCREMENT
  name TEXT NOT NULL（唯一索引，防重名）
  createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL

collection_media_cross_ref — 合集 ↔ 媒体 多对多
  collectionId INTEGER NOT NULL（FK → media_collections.id, CASCADE）
  mediaId TEXT NOT NULL（FK → download_history.id, CASCADE）
  addedAt INTEGER NOT NULL
  PK(collectionId, mediaId)；反向索引 index(collection_media_cross_ref_mediaId)

tags                      — 标签
  id INTEGER PK AUTOINCREMENT
  name TEXT NOT NULL（唯一索引）

media_tag_cross_ref       — 媒体 ↔ 标签 多对多
  tagId INTEGER NOT NULL（FK → tags.id, CASCADE）
  mediaId TEXT NOT NULL（FK → download_history.id, CASCADE）
  PK(tagId, mediaId)；反向索引 index(media_tag_cross_ref_mediaId)

playback_progress         — 播放进度（跨会话续播，7.2；现仅会话内 PlayerViewModel.kt:161 syncPlaybackPosition）
  mediaId TEXT PK（FK → download_history.id, CASCADE——按 id 不按 filePath：画质升级换路径保 id，DownloadHistoryDao.kt:58-65 updateMediaFile 只改路径不改 id）
  positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL
  updatedAt INTEGER NOT NULL
```

**外键删除策略总则**：子表全部 `ON DELETE CASCADE`——删媒体行自动清其合集/标签关联与播放进度；删合集/标签自动清关联，媒体本体永不被级联删除（单向引用）。

### 3.3 索引设计

- 新查询热点：收藏视图（`WHERE isFavorite=1`）、智能合集按作者过滤（`uploader`）、按类型+时间排序（`mediaType, publishedAt`）。v18 加：
  - `index_download_history_uploader ON download_history(uploader)`（现状 `getRecentUploaders` 全表 DISTINCT，DownloadHistoryDao.kt:89）
  - `index_download_history_isFavorite ON download_history(isFavorite)`（收藏视图）
- phash/filePath/url/publishedAt 四索引已在位（DownloadHistoryEntity.kt:11-16 / AppDatabase.kt:210-213），不重复建。
- 交叉表 PK 即正向索引，反向 mediaId 单列索引必须显式建（Room 对复合 PK 第二列不自动建索引）。

### 3.4 DAO 分页查询定义

- 现状 `getAllHistory()` 一次性全量 Flow<List>（DownloadHistoryDao.kt:23），千行级尚可。**不引入 Paging3 依赖**（build.gradle.kts 依赖表无 androidx.paging，为小步实施不新增）；分页用 keyset SQL：
  ```
  媒体库分页（按发布时间倒序，与现有排序准则一致 DownloadHistoryDao.kt:16-22）：
  SELECT * FROM download_history
  WHERE (:beforePublishedAt IS NULL OR (publishedAt IS NULL AND ...))
  ORDER BY (publishedAt IS NULL) ASC, COALESCE(publishedAt, completedAt) DESC, id ASC
  LIMIT :limit
  ```
  以 `(COALESCE(publishedAt, completedAt), id)` 为 keyset 游标，`WHERE` 用行值比较 `(cursor, id) < (:before, :beforeId)`。
- 合集/标签成员查询走交叉表 JOIN（同库可用）；收藏视图、未整理（无合集无标签）等智能合集见 §3.6。
- 若实装阶段发现 UI 侧需要 Paging3，列为独立后续步骤，不与 v18 捆绑。

### 3.5 Author 表：**延后，不在 v18**

7.2 列了 Author 实体，但现有作者信息是反范式冗余列（uploader/authorName/avatarUrl，DownloadHistoryEntity.kt:24,39-40），归一化需要全量回填 + 双写。智能合集「指定作者」直接用 `uploader`/`authorName` 过滤（v18 的 uploader 索引已覆盖）。归一化 Author 表（头像去重存储等收益）留给链接域并入单库时一并做。

### 3.6 智能合集实现策略

智能合集（最近下载/收藏/未整理/指定作者/时间范围/高分辨率/大文件/重复媒体）**不落表**——纯查询定义（UI 侧枚举 + DAO 查询）：

- 最近下载：`ORDER BY completedAt DESC LIMIT n`
- 收藏：`WHERE isFavorite=1 ORDER BY favoritedAt DESC`
- 未整理：`NOT EXISTS(collection_media_cross_ref WHERE mediaId=download_history.id) AND NOT EXISTS(media_tag_cross_ref ...)`
- 指定作者：`WHERE uploader=:author OR authorName=:author`
- 时间范围/高分辨率（mediaWidth*mediaHeight ≥ 阈值）/大文件（fileSize ≥ 阈值）：参数化 WHERE
- 重复媒体：`WHERE phash IS NOT NULL` 分组（复用现有 duplicateGroups 逻辑 HistoryViewModel.kt:164-187，数据源换成 DAO 查询而非全量内存列表）

自定义合集才落 `media_collections` 表。

---

## 4. 迁移方案（v17 → v18）

### 4.1 MIGRATION_17_18 SQL 骨架

```kotlin
private val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // ① download_history 加列（可空/带默认值，存量行零搬运）
        database.execSQL("ALTER TABLE download_history ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE download_history ADD COLUMN favoritedAt INTEGER")
        database.execSQL("ALTER TABLE download_history ADD COLUMN sha256 TEXT")
        database.execSQL("ALTER TABLE download_history ADD COLUMN videoCodec TEXT")
        database.execSQL("ALTER TABLE download_history ADD COLUMN videoBitrate INTEGER")
        database.execSQL("ALTER TABLE download_history ADD COLUMN videoFrameRate REAL")
        database.execSQL("ALTER TABLE download_history ADD COLUMN fileMissing INTEGER NOT NULL DEFAULT 0")
        // ② 新索引
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_uploader` ON `download_history` (`uploader`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_isFavorite` ON `download_history` (`isFavorite`)")
        // ③ 新表（5 张，含 FK CASCADE + 反向索引；完整 SQL 见骨架文件 MediaLibMigrations.kt）
        ...
    }
}
```

（完整可编译骨架已交付：`app/src/main/java/com/ed/edqiu/data/database/media/MediaLibMigrations.kt`，**未注册**到 AppDatabase。）

### 4.2 迁移测试策略

前提：§2 的 17.json 已提交。androidTest（依赖已有 androidx.room-testing 需新增 + 现有 androidTest 基建 androidTest.runner 已在 build.gradle.kts:265-268）：

```kotlin
// 模板：AppDatabaseMigrationTest.kt（androidTest，真机/模拟器）
@Test fun migrate17To18() {
    helper.createDatabase(TEST_DB, 17).apply {
        // 造种子数据：download_history 1 行（17 版全列）+ subscriptions 1 行
        execSQL("INSERT INTO download_history (id,url,...) VALUES (...)")
        close()
    }
    val db = helper.runMigrationsAndValidate(TEST_DB, 18, true, MIGRATION_17_18)
    // 验收：① 旧列数据原样；② 新列默认值正确（isFavorite=0, fileMissing=0）；
    //      ③ 5 新表存在且 FK 生效（插入孤儿 mediaId 应报 FK 约束错误）；
    //      ④ CASCADE：DELETE download_history 行 → cross_ref/playback_progress 行自动消失
}
```

- `runMigrationsAndValidate` 的 `validateDroppedTables=true` 会用 18.json 校验迁移后 schema 与实体定义一致——这是「迁移代码与实体注解不同步」的自动防线。
- 旧数据完整性验收对照（7.5）：种子行迁移前后逐列断言（重点 completedAt/publishedAt/phash/mediaWidth 四个回填资产不能丢）。
- 1→17 无快照不可测（R-2），在测试类注释中显式声明，避免后人误以为全链已覆盖。

### 4.3 回滚路径

- 代码回滚：revert v18 提交即可——v18 全部是**增量**变更（加列/建表），回滚后旧代码读旧实体，新增列/表被旧代码忽略，SQLite 无损。
- 版本号不可回退发布：若 v18 发布后发现缺陷，修复必须走 v19 前向迁移，禁止回退版本号（`fallbackToDestructiveMigrationOnDowngrade` 会重建丢库）。

---

## 5. 查重体系设计（7.3）

### 5.1 现状盘点（比任务书预期好：pHash 已有完整实现）

- **pHash 已实现且无第三方依赖**：`PhashService`（PhashService.kt:25-146）——自写 64bit DCT pHash（32×32 灰度 → 二维 DCT → 8×8 低频中位数），汉明距离阈值 ≤4（PhashService.kt:34），10 分钟节流每轮 ≤10 条，媒体库 ON_RESUME 触发。
- 分组 UI 已有：`duplicateGroups` O(n²) 贪心聚组（HistoryViewModel.kt:164-187）。

### 5.2 选型决策：**不引入任何查重库**

- Boofcv/selfimpl 等库（MB 级体积、引入新依赖面）收益为零——现有 DCT 实现已在生产运行。
- dHash/aHash 不补：pHash 对本项目场景（同图重下、画质升级、封面差一档）判别力已够；阈值保守（4）是既有取舍。
- SHA-256 用 `java.security.MessageDigest`——项目已有先例（DirectoryScanner.kt:413-417 syntheticFileId 用 SHA-1），流式 `DigestInputStream` 计算，10MB 视频约百 ms 级。

### 5.3 分层查重与后台计算时机

```
第 1 层 精确：SHA-256 —— 相同内容必删（哈希相同 = 字节相同，零误判）
第 2 层 感知：pHash 汉明 ≤4 —— 疑似重复，仅提示不预删（既有阈值 PhashService.kt:34）
第 3 层（暂不做）：视频逐段抽帧 pHash —— 现仅 1s 处单帧（PhashService.kt:81），多帧成本收益比不佳，留白
```

- **SHA-256 计算时机**：新 WorkManager Worker（低优先级：`setExpedited(OFF)` 普通 + `requiresBatteryNotLow(true)` + `requiresStorageNotLow(true)`，每轮 ≤20 个文件），候选 = `sha256 IS NULL`（v18 新列），下载完成钩子即时算（单文件小成本）。
- **pHash 维持现有通道**，仅把触发从 ON_RESUME 扩到 Worker 兜底（不重写）。
- 视频抽帧限成本：保持单帧 + 每轮限量节流（现状参数即达标，PhashService.kt:29-31）。

### 5.4 预览与保留策略 UI（绝不默认自动删除）

- 查重结果页：分组缩略图预览 + 每组默认勾选「保留策略」（保留最大文件/最新文件/手动逐个勾选），**确认按钮按下前磁盘零改动**。
- 明确红线：现有 `mergeRedownloadedVideos` 是**自动删文件**（DirectoryScanner.kt:174-183）——它靠「同 tweetId + 时长差 <500ms」确定性规则才敢自动删；新查重 UI **不复制该模式**，pHash 层一律人工确认。SHA-256 全等组可在 UI 明示「内容完全相同」降低用户决策成本，但仍需确认。
- 删除动作走 §6.2 媒体回收站（先移 .trash/，30 天可撤销），不直接 `File.delete()`。

---

## 6. 文件操作安全设计（7.4）

### 6.1 文件名清洗规则

现状基点：引擎一 `sanitize`（InternalMediaDownloader.kt:183）、yt-dlp 产物规约化重命名 + 占用递增防覆盖（DownloaderClient.kt:629）。设计将其规约化为 domain 纯函数（实装时单测覆盖）：

1. 非法字符 `\/:*?"<>|` 与控制字符（0x00-0x1F）→ `_`；
2. 首尾空格/点剥除（Windows 兼容 + Android 显示整洁）；保留名（CON/PRN 等）前缀 `_`；
3. 路径穿越防护：文件名段禁止 `..`，含路径分隔符的输入直接拒绝（不清洗不降级）；
4. 长度上限：文件名 ≤200 UTF-16 码元（超长截断保留扩展名）；
5. 规约名冲突：沿用现有「下一个可用序号」递增（DownloaderClient.kt:629 语义）。

### 6.2 媒体文件回收站（现状缺口 → v18 闭环）

现状真相：**链接回收站 ≠ 文件回收站**。`deleted_link_history`（xinvox.db）只归档链接行，媒体文件本体在 `HistoryViewModel.deleteHistory(deleteLocalFile=true)` 时**直接 File.delete()**（HistoryViewModel.kt:150-158）；EdqiuApplication.kt:117-126 的「30 天清理」清的是归档行，不清文件。

设计：
- v18 新表 `deleted_media`：`id TEXT PK`（=download_history.id，无 FK——媒体行删除后回收站行仍需独立存活）、`filePath`、`fileName`、`fileSize`、`deletedAt`、`sha256`（重定位校验用）。
- 删除流：批量二次确认（数量+总大小展示，§6.3）→ 文件移动到 `<下载目录>/.trash/`（同卷 rename 原子）→ DB 行转移至 deleted_media → 恢复 = 移回 + 重建 download_history 行。
- 30 天清理：复用 EdqiuApplication 启动清理模式（EdqiuApplication.kt:117-126），加一段 `.trash/` 过期清空（真删）。

### 6.3 批量操作确认流

- 选择模式 → 操作（删除/移合集/加标签）→ 确认弹层展示「n 个文件 · 共 xx MB」→ 删除类操作二次确认 + 进度条（逐个移动，失败单项跳过不中断批次）。
- 删除一律走回收站（§6.2），「彻底删除」入口只在回收站内且同样二次确认。

### 6.4 文件缺失检测与重定位（不静默清除）

现状冲突点（**必须改造**）：`cleanGhostRows` 在扫描时发现文件不在磁盘**直接删 DB 行**（DirectoryScanner.kt:193-207，2026-10-24 引入的幽灵行清理）——与 7.4「缺失重定位、绝不静默清除」直接冲突。

设计：
1. v18 的 `fileMissing` 列接管该场景：扫描发现缺失 → 置 `fileMissing=1`（不删行）；
2. UI：缺失条目正常展示但打缺失标记，提供「重定位」入口；
3. 重定位流程：SAF `ACTION_OPEN_DOCUMENT_TREE` 选目录 → 按文件名精确匹配 → 文件名对不上再按 `fileSize` +（若已有）`sha256` 或 `duration` 辅助匹配 → 候选确认后调现有 `updateMediaFile(oldPath,newPath,...)`（DownloadHistoryDao.kt:58-65 已支持路径替换）+ 清 `fileMissing`；
4. 自动兜底边界：文件缺失超过 90 天且用户从未处理 → 提示后允许在「设置-存储」手动触发清理（仍需确认），**绝不后台静默删行**；
5. `HiddenHistoryPreferences` 隐藏行语义不变（DirectoryScanner.kt:66,201 既有跳过逻辑不动）。

---

## 7. 分批实施路径（每步可独立验收 + 回滚）

| 步 | 内容 | 触碰 DB？ | 文件清单（估） | 行为影响 | 回滚方式 |
|---|---|---|---|---|---|
| S0 | Schema 导出补齐：exportSchema=true + 17.json 提交 + 真机比对（§2） | 否（版本仍 17） | AppDatabase.kt:20 一行 + schemas/17.json | 无 | 改回 false 删 json |
| S1 | v18 迁移 + Entity/DAO 接线 + MigrationTest | **是（17→18）** | AppDatabase.kt（version/entities/migration）、新 Entity/DAO 文件、download_history 实体加列、androidTest 迁移测试 | 无（纯加列建表，UI 不读新列） | revert 提交（增量变更，旧代码兼容） |
| S2 | 收藏 UI：媒体库心形 + 收藏智能合集 + 持久化 | 否 | MediaLibraryScreen、HistoryViewModel/Repository、DAO 加收藏查询 | 新增能力 | revert UI 提交 |
| S3 | 自定义合集 + 标签 UI（多对多管理页） | 否 | 新 Collection/Tag Screen + ViewModel + DAO 使用 | 新增能力 | revert UI 提交 |
| S4 | 智能合集（8 类查询定义）+ 排序/过滤 SQL 下推（作者/类型/分辨率/时长/大小/日期） | 否 | DAO 新查询 + MediaLibraryScreen 过滤器 | 排序过滤从内存过滤（MediaLibraryScreen.kt:312-314）迁 SQL | revert |
| S5 | 批量操作 + 媒体回收站（deleted_media 表 → **v19 或并入 v18**，见备注）+ 二次确认流 | 二次（若 deleted_media 未进 v18 则 v19） | HistoryViewModel 删除流改造、新回收站 Screen、EdqiuApplication 清理扩展 | 删除行为从直删变回收站（用户可感知，更新日志标注） | revert |
| S6 | 查重：SHA-256 Worker + 查重结果 UI（预览+保留策略） | 否（sha256 列已在 v18） | 新 Worker + Digest 工具 + 查重 Screen | 后台新增低优先级 Worker | revert + Worker 不再调度 |
| S7 | 文件缺失检测重定位：cleanGhostRows 改标记制 + SAF 重定位 UI | 否（fileMissing 列已在 v18） | DirectoryScanner.kt:193-207 改造 + 重定位 Screen | **行为变更**：幽灵行不再被删（正向） | revert（回到删行语义，需注明数据后果） |

备注：`deleted_media` 表与 `fileMissing` 列建议**一并放进 v18**（一次迁移小步多表，S5/S7 只做 UI/行为）——否则 S5/S7 各起一个版本，迁移链碎。上表按「DB 变更全部集中在 S1」重排：**S1 = 全部 v18 DDL**，S2-S7 纯代码。

建议发布切分：S0+S1 一个提交序列（含迁移测试绿）；S2-S4（收藏/合集/智能合集）一批；S5-S7（安全向）一批。

---

## 8. 风险清单（用户数据安全第一）

| # | 风险 | 等级 | 缓解 |
|---|---|---|---|
| R-1 | 17.json 从实体反推而非真机快照，可能存在漂移 → 迁移测试假绿 | **高** | §2.3 真机 .schema 逐表比对后才提交 17.json；比对记录入 commit message |
| R-2 | 1→17 历史迁移无自动化测试（无快照），v18 上线时老设备走的全链不可测 | 中 | 接受现状 + 真机回归覆盖 v16/v17 设备升级；MigrationTest 17→18 必须绿才能发 |
| R-3 | cleanGhostRows 删行语义（DirectoryScanner.kt:193-207）与 7.4 冲突，S7 改造前用户删文件=丢条目 | **高（现状即风险）** | S1 先落 fileMissing 列，S7 尽早改造；改造前不动它 |
| R-4 | 降级安装 fallbackToDestructiveMigrationOnDowngrade（AppDatabase.kt:350）丢整库 | 中（既有政策） | 不扩大；版本号严禁回退发布（§4.3） |
| R-5 | v18 SQL 与实体注解漂移（手写 ALTER/CREATE 与 Room 期望不一致）→ 升级崩溃 | 中 | runMigrationsAndValidate validateDroppedTables=true 自动防线（§4.2） |
| R-6 | 双库跨域一致性仍靠补偿（SavedLinkRepository.kt:362-382），收藏不涉及但收件箱↔媒体库状态窗仍存在 | 低（既有） | 本次不解决；收敛单库为长期方向（§1.2） |
| R-7 | mergeRedownloadedVideos 自动删文件先例（DirectoryScanner.kt:174-183）可能被误推广到查重 | 中 | §5.4 红线：查重一律人工确认 + 走回收站 |
| R-8 | `.trash/` 目录被 DirectoryScanner 扫描根误吞（walkTopDown 含子目录） | 中 | 实装 S5 时扫描根过滤 `.trash/`（DirectoryScanner.kt:46-60 候选链加 filter），纳入该步验收标准 |
| R-9 | playback_progress 按媒体 id 关联，但 id 规则曾变更（DirectoryScanner.kt:344-348 2026-10-22 改公式）| 低 | id 现已稳定（同推文同序号）；PK 选择 §3.2 已论证优于 filePath |

---

## 9. 骨架交付说明

已交付（**未接线，可编译**，实装代理按 S1 步骤注册到 `@Database`）：

- `app/src/main/java/com/ed/edqiu/data/database/media/MediaLibEntities.kt` —— 5 新 Entity（合集/交叉表/标签/标签交叉表/播放进度 + 回收站表）
- `app/src/main/java/com/ed/edqiu/data/database/media/MediaLibDaos.kt` —— 对应 DAO 接口骨架（含智能合集/分页查询定义）
- `app/src/main/java/com/ed/edqiu/data/database/media/MediaLibMigrations.kt` —— MIGRATION_17_18 完整 SQL + 迁移测试模板注释

接线动作（实装代理）：entities 数组追加 5 类、`abstract fun` 追加 DAO、`MIGRATION_17_18` 加入 addMigrations（AppDatabase.kt:340-345）、version=18、download_history 实体加 7 列、exportSchema=true。
