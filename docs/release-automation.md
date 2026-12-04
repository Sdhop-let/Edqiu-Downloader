# 发版流程（GitHub Release）

本仓库（`Sdhop-let/Edqiu-Downloader`）的发版**全部在 GitHub 侧自动完成**：
推送 `v*` 或 `E*` tag → GitHub Actions 构建 APK → 创建 Release 并上传资产。

- 工作流：[`.github/workflows/release.yml`](../.github/workflows/release.yml)
- 资产名：`Edqiu-<tag>.apk`（E-0.5.1 的 Release 资产大小以 CI 实际产物为准；体积随版本变化，远低于 GitHub 普通文件 100 MB 限制，无需 Git LFS）
- **本地不需要 `gh release create`**，也不需要能访问 `api.github.com`——只需能 `git push`。发布候选 E-0.5.2 还会检查 Firebase/GCP Variables，并在 Release 构建时把 Firebase client IDs 注入 APK；GitHub Actions 的云控推送工作流另以 OIDC 发 FCM invalidation。

> ⚠️ 历史方案已废弃（脚本已移入 [`archive/scripts/`](archive/scripts/)）：
> 早期由 `publish-github-release.ps1` 把 APK 以 Git LFS 推到独立公开仓
> （`qiuqiu-fist/Edqiu-application-public-`），配合 `watch-and-publish.ps1` 监听自动发布。
> 该链路与当前 Release 通道冲突，**不要再用**。

## 构建产物与签名

正式 Release **必须**配置 `SIGNING_KEYSTORE_BASE64` / `SIGNING_STORE_PASSWORD` / `SIGNING_KEY_ALIAS` / `SIGNING_KEY_PASSWORD` 四项仓库 Secrets；缺少任一项，Release workflow 会 fail-fast，不会发布 debug 签名包。工作流构建 `assembleRelease`、运行 Release lint，验证 APK 签名与 R8 `mapping.txt`，并将 APK、mapping 与证书指纹作为 Release 资产上传。

CI 的 Debug 单测 APK 与 instrumented-test APK 使用**独立测试 keystore**，通过 GitHub encrypted secrets `CI_TEST_KEYSTORE_BASE64`、`CI_TEST_KEYSTORE_PASSWORD`、`CI_TEST_KEY_ALIAS` 注入；它与正式 Release keystore 完全不同，不可用于用户升级。fork PR 拿不到 repository secrets 时跳过测试 keystore 注入，使用 Android 临时 debug key，仅执行验证、不发布资产。Gradle 的 `release` buildType 始终只引用正式 `keystore.properties`。

## 发版步骤

1. **更新版本号**：在 `app/build.gradle.kts` 中将 `versionCode` 在上个正式版本基础上递增，并设置与新发布版本一致的 `versionName`。不要复用旧版本号示例；当前正式 Release 为 E-0.5.1（versionCode 106）；候选 E-0.5.2 为 107。后续版本基于最后已发布 versionCode 单调递增，禁止复用。
   例外：**补丁 tag**（如 `E0.1.2fix`，workflow 自 2026-11-21 起同时接受 `v*` 与 `E*`）——
   用于把 tag 后追加的修复/功能在**不 bump 版本**的前提下重出同一 versionCode 的安装包
   （与前一 tag 包覆盖安装兼容；注意：应用内更新检查对补丁 tag 不弹提示，需手动下载）。

2. **写本版说明**：新建 `docs/RELEASE_NOTES-<版本号>.md`。
   CI 取 `docs/RELEASE_NOTES-*.md` 中**版本号最大**的一份作为 Release 正文，因此文件名必须与 tag 一致。
   ⚠️ **文件名排序坑（E0.1.2plus 实测）**：CI 用 `sort -V` 选最新——`RELEASE_NOTES-E0.1.2plus.md`
   （无连字符）版本排序反而落在 `E-0.1.2.md` 之前会被无视，正文被旧版覆盖；补丁说明文件名须用
   连字符形式 `RELEASE_NOTES-E-0.1.2plus.md`（tag 名仍按补丁约定 `E0.1.2plus`），推前可本地自验：
   `ls docs/RELEASE_NOTES-*.md | sort -V | tail -1` 是否命中新文件。

3. **同步文档**：
   - `README.md` 顶部的版本行；
   - `docs/CHANGELOG.md` 的版本总览表与详细章节各追加一条。

4. **本地验证构建**（建议，CI 失败时排查成本更高）：

   ```bash
   JAVA_HOME="<JDK21 路径>" ./gradlew :app:assembleDebug
   JAVA_HOME="<JDK21 路径>" ./gradlew :app:assembleRelease   # 需自备 keystore.properties
   ```

5. **提交并打 tag**：

   ```bash
   git add -A
   git commit -m "release: <版本号与摘要>"
   git tag <本次 tag>
   ```

6. **推送**（tag 是触发器，必须单独推）：

   ```bash
   git push origin main
   git push origin <本次 tag>
   ```

   > 本机若直连 github.com 超时，可临时挂代理（不改全局配置）：
   > `git -c http.proxy=http://127.0.0.1:7890 push origin main`

7. **确认 Release**：在 Actions 页看工作流跑完（约 5 分钟）。
   构建失败时 CI 会把日志推到 `ci-logs` 分支并在 run summary 里贴出尾部，便于公开排查。

## 一致性检查清单（推送 tag 前）

- [ ] `app/build.gradle.kts` 的 `versionName` = 本次 tag（去掉 `v` 前缀）
- [ ] `docs/RELEASE_NOTES-<版本>.md` 已就位，且版本号在 `docs/` 中最大
- [ ] `README.md` 版本行、`docs/CHANGELOG.md` 已同步
- [ ] 本地 `assembleDebug` / `assembleRelease` 至少跑通一个；若在 x86_64 模拟器跑仪器测试，使用 `-PemulatorAbi=x86_64`（测试门禁详见 `RELEASE_CHECKLIST.md`）
