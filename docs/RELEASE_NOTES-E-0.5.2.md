# E-0.5.2 候选发布说明

**候选版本**：E-0.5.2（versionCode 107）｜**准备日期**：2026-12-04｜**升级基线**：E-0.5.1 / versionCode 106

> 本候选版本新增作者云控 FCM topic 推送客户端与 GitHub Actions 工作流。当前真实 Firebase/GCP Variables 尚未配置，push job 会跳过且 Release workflow 会 fail-fast；外部项目/OIDC 与实机投递验收完成前，本候选不提供实际实时推送。

## 作者云控通知

- 完成 Firebase/GCP OIDC 配置并启用此通道后，主分支修改 `cloud_config.json` 或 `x_api_manifest.json` 会触发 GitHub Actions 以 OIDC 短时认证到 Google Cloud，通过 FCM topic `author-cloud-control-v1` 发送 data-only 失效消息。消息只携带 commit revision，不带任何配置、账号信息或密钥。
- 安装含 Firebase 客户端 IDs 且 Release 的 E-0.5.2+ Android 客户端会订阅该 topic，收到经白名单验证的 event 后安排联网 Worker，立即重新读取并校验 GitHub 上的原始配置，再显示系统通知。未经服务端/本地校验的 payload 不会应用为云控配置。
- FCM 是 best-effort：离线、系统省电/强停、禁用 Google Play services 或关闭通知权限都会影响投递/可见性。HTTPS 拉取、启动/回前台检查、前台 2 分钟轮询和手动刷新保留作为兜底。
- 设置页显示“作者云控更新”通知渠道；Android 13+ 用户拒绝通知权限时配置刷新仍会运行，但不显示系统通知。

作者端配置与验收见 [CLOUD_CONTROL_PUSH.md](CLOUD_CONTROL_PUSH.md)。当前 Firebase/GCP 项目值尚未设置；发布前必须由项目所有者配置并通过首次 OIDC/FCM workflow 和设备验收。

## 配置及其余体验

- 当前已实现 `cloud_config.flags.showDownloadDiagnostics` Boolean 消费者（默认显示“下载诊断”入口）。未被功能代码注册的 flags 不会自动改变行为。
- 保持 cloud-control invalidation hint 仅作为缓存失效信号：客户端继续从 HTTPS GitHub Raw 源读取、形状校验和持久化配置。

## 验证计划与限制

- 本候选使用的本地构建命令：`:app:testDebugUnitTest :app:assembleDebug :app:lintRelease`。测试、Release lint 和签名 Release APK 结果以本版本实际 CI 工作流记录为准；FCM OIDC/action 与设备投递仍待端到端验收。
- 云端：检查 `.github/workflows/cloud-control-push.yml` main push 运行成功、Google OIDC 交换令牌成功、FCM HTTP v1 为 2xx。
- 设备：使用 Google Play services 设备安装正式签名版 E-0.5.2，测试前台/后台、离线重试、关闭通知权限及从旧版覆盖升级。
- 多设备/厂商省电策略的实际送达时间仍须真机验收；未完成前以“收到 push 时实时触发，未收到时短轮询兜底”描述，不作绝对零延迟保证。
