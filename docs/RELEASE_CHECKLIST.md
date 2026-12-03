# 发布门禁清单（RELEASE CHECKLIST）

> 落地任务书 13.5 九项门禁 + 本项目特有项。**任一项未过不得打 tag 发版。**
> 发版通道：main → GitHub Release（推 `v*`/`E*` tag 触发 `.github/workflows/release.yml`，
> 流程细节见 [release-automation.md](release-automation.md)）。

---

## 0. 铁律（违反即回滚，不讨论）

- [ ] **apk_backups / snapshots 不动**：发版前历史安装包备份（`apk_backups/`）与存档快照
  （`snapshots/`）一律**不得删除、覆盖、清理**——回滚与混淆 crash 对照全靠它们。
- [ ] **mapping.txt 留档**：Release workflow 必须验证并将
  `app/build/outputs/mapping/release/mapping.txt` 与 APK、签名证书指纹一同上传为 Release 资产；
  维护者仍需将其按版本归档到 `apk_backups/`。自 E 阶段起 release 开了 R8
  （`minifyEnabled=true`），没有 mapping 的线上 crash 堆栈无法还原。
- [ ] **不动版本号/签名/applicationId**：versionCode/versionName、keystore、
  `applicationId=com.ed.Edqiu` 任何改动须走独立决策，不得搭车发版。
- [ ] **不运行任何未验证脚本**；16KB 修复/扫描脚本只经 gradle 接线执行。

## 1. 构建门禁

- [ ] 本地（或 CI）`assembleRelease` 成功（需本机 `keystore.properties`）：
  ```bash
  JAVA_HOME="<JDK21>" ./gradlew :app:assembleRelease
  ```
- [ ] release APK 开启 R8 生效：APK 内 DEX 数量明显减少、体积显著低于
  未开 R8 基线（119.88MB / 5 DEX / DEX 62.9MB）。
- [ ] mapping.txt 已产出（见上，随 APK 归档）。

## 2. 单测门禁

- [ ] JVM 单测全绿（用例数随迭代变化，以当前 `testDebugUnitTest` 报告为准）：
  ```bash
  ./gradlew :app:testDebugUnitTest
  ```
  注：JVM 单测跑 debug 变体，**不验证 R8**——R8 正确性唯一充分验证是真机冒烟（第 7 项）。

## 3. Room 迁移门禁

- [ ] 迁移测试真机/模拟器执行通过（MigrationTestHelper 快照校验，当前 v17→v18 基线，
  schemas/ 经 androidTest assets 注入；CI 使用 API 35 / x86_64 模拟器）：
  ```bash
  ./gradlew :app:connectedDebugAndroidTest -PemulatorAbi=x86_64
  ```
- [ ] 本版若涉及 schema 变更：新 schema json 已随 KSP 生成落库（`app/schemas/`），
  Migration 已写并纳入迁移测试，`version +1`。
- [ ] 升级路径覆盖安装实测：旧版本装包 → 覆盖安装新版 → 数据完好（真机）。

## 4. Lint 门禁

- [ ] CI `./gradlew :app:lintDebug` 与 Release workflow 的 `./gradlew :app:lintRelease` 均无 Fatal/Error 级问题（Warning 逐条确认或豁免说明）。
- [ ] CI 已有 lint+test 门禁（`.github/workflows/ci.yml`，2026-11-29 补齐），
  tag 发版前确认 CI 全绿。

## 5. 16KB 内存页门禁

- [ ] ELF 对齐扫描通过（assembleRelease 结束后自动 finalizer 执行，不合规直接 fail build；
  也可手动复核）：
  ```bash
  python tools/scan_elf_alignment.py app/build/outputs/apk/release/app-release.apk
  ```
  （扫描递归覆盖 youtubedl-android 载荷内嵌套 zip；构建期
  `tools/fix_ffmpeg_webp16k.py` 自动替换 5 个 4KB 对齐的 libwebp 系库。）
- [ ] 已知遗留：上游 0.18.1 的 ffmpeg zip 载荷内 libwebp* 系 5 库依赖修复后才合规；
  升级上游依赖后必须复测本门禁。

## 6. 敏感信息扫描

- [ ] 仓库与构建产物无密钥/口令/令牌泄漏：`keystore.properties`、`*.jks`、
  签名口令不入库（已被 .gitignore 忽略；CI 走 Secrets 注入）。
- [ ] 新增依赖/代码无硬编码第三方 token、内网地址、测试账号。
- [ ] Release 正文（RELEASE_NOTES）不含隐私/未公开信息。

## 7. 真机冒烟门禁（R8 后必测，缺一不发版）

> R8 收缩后 JVM 单测无法兜底，以下全部在 **release 签名包**上实测（Android 13+ 真机）：

- [ ] 冷启动 + 隐私门（PrivacyGate）→ 主列表加载（Room 双库读取正常）。
- [ ] 下载链路：粘贴链接 → 解析（MetadataFetcher JSON）→ yt-dlp 下载
  （youtubedl-android + 内嵌 Python 起进程）→ 进度 → 落库 → 媒体库可见。
- [ ] 播放：详情页 ExoPlayer（Media3）播放本地视频/音频正常。
- [ ] 备份：加密备份导出（BackupManifest 序列化）→ 生成文件可读。
- [ ] 恢复：恢复向导导入上一步备份文件 → 数据还原完整（序列化字段无丢失/错乱）。
- [ ] WebDAV：PROPFIND 列目录 + 上传/下载一轮（okhttp + XML 解析正常）。
- [ ] 若本版启用或推广端到端加密媒体同步：完成目标 WebDAV、多设备、掉线/断点场景真机验收；未完成前须保持默认关闭并明确标为实验性，不可宣传为唯一备份。
- [ ] 后台任务：至少触发一个 Worker（如垃圾清理/下载队列）正常执行。
- [ ] 更新检查：应用内更新检查流程可用（YtdlpEngineUpdater / 更新弹窗）。

## 8. 签名门禁

- [ ] release 包为正式签名（GitHub Secrets 四项缺一则 Release workflow fail-fast；不再回退 debug 包）——**已装用户才能覆盖升级**。
- [ ] 与上一正式 Release 使用相同正式签名证书；Debug / CI 测试签名不是 Release 签名。
  覆盖安装实测通过（见第 3 项）。
- [ ] 禁止发布 debug 签名包；Release workflow 已要求签名 Secrets 缺失即失败，并只发布正式签名 Release APK。

## 9. 变更说明门禁

- [ ] `docs/RELEASE_NOTES-<版本号>.md` 已写，且文件名排序为 docs/ 内最新
  （自验：`ls docs/RELEASE_NOTES-*.md | sort -V | tail -1`；补丁说明文件名用连字符形式）。
- [ ] `README.md` 版本行、`docs/CHANGELOG.md` 总览表+详细章节已同步。
- [ ] versionName = tag（去 `v` 前缀）；补丁 tag（如 `E0.1.2fix`）例外规则见
  release-automation.md。
- [ ] 本清单九项全部勾选后再打 tag：
  ```bash
  git tag v<版本号> && git push origin main && git push origin v<版本号>
  ```

---

## 附：R8 配置速查（2026-11-29 起）

| 项 | 值 |
|---|---|
| minify / shrinkResources | release 均 true（app/build.gradle.kts release 块） |
| keep 规则 | `app/proguard-rules.pro`（序列化/Room/Worker/youtubedl+Python 运行时/DI/数据层兜底） |
| mapping 归档 | `app/build/outputs/mapping/release/mapping.txt` → 随 APK 进 apk_backups |
| 新增反射/JNI/Worker 面 | **必须同步补 keep 规则并过第 7 项冒烟** |
