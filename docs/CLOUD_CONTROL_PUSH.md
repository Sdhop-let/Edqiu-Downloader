# 作者云控实时通知配置（FCM）

E-0.5.2 候选版新增 Firebase Cloud Messaging topic 通知接收端。收到事件后应用立即重新拉取 GitHub 上的权威 JSON，并继续使用客户端现有 schema/allowlist 校验；推送消息本身**不得携带云控字段值**。

## 事件链路

1. 维护者修改并 push `cloud_config.json` 或 `x_api_manifest.json` 到 `main`。
2. `.github/workflows/cloud-control-push.yml` 仅在这两个文件变化时触发；使用 GitHub OIDC 向 Google Cloud Workload Identity Federation 换短期访问令牌，调用 FCM HTTP v1 向 topic `author-cloud-control-v1` 发 data-only 失效事件。
3. FCM 投递给订阅 topic 的新客户端；`AuthorCloudControlMessagingService` 验证 message type/revision 后 enqueues 网络受限 WorkManager。
4. WorkManager 调用 `XApiClient.refreshCloudControlsNow()` 拉取/校验/落缓存，最后显示 Android 系统通知。通知权限关闭时刷新仍执行，只是不显示系统通知。
5. 前台 2 分钟 TTL、启动/回前台检查及设置中手动刷新作为 FCM 未投递的兜底。

FCM 提供低延迟 best-effort delivery，不是绝对的实时/必达保证：设备离线、省电限制、厂商后台限制或强行停止可能延迟消息。没有 Google Play services 的设备无法依赖 FCM，仍会使用拉取兜底。

## 项目连接配置与状态（仓库 Variables 已登记；首次 OIDC/FCM 验收待工作流运行）

### Firebase Android 客户端

1. Firebase 项目中需有 Android app，package/application ID 必须是 **`com.ed.Edqiu`**；本仓库的 Firebase client IDs 已放在 GitHub Variables，但需用首次 Release 构建和 Android 设备测试确认与 Firebase Console 项目匹配。
2. 启用 Cloud Messaging；不需要用 Admin 服务帐号密钥编译客户端。
3. 本仓库已登记下列**客户端公开配置**为 Actions Variables（不是 Secrets）；不要把其值写入代码/报告：
   - `FIREBASE_API_KEY`
   - `FIREBASE_APP_ID`
   - `FIREBASE_PROJECT_ID`
   - `FIREBASE_SENDER_ID`
4. Release workflow 会把这些公开客户端 ID 注入 BuildConfig。缺失时本地/debug 构建仍走现有轮询；正式 Release workflow 会 fail-fast，避免发布一个没有 FCM 客户端配置的版本。Firebase API key 是客户端标识，不得与服务帐号发送凭据混用。

### GitHub Actions → Google Cloud OIDC（无长期 JSON key）

在 GitHub Actions 的 repository Variables 中已经配置了下列标识（值不会写入仓库）；`.github/workflows/cloud-control-push.yml` 会用它们请求 OIDC 并发送 FCM。首次 workflow run 会验证外部 Workload Identity Provider 与 IAM trust 是否正确。若该任务报 OIDC/IAM 错误，项目管理员须在 Google Cloud Workload Identity Federation 中信任 repository `Sdhop-let/Edqiu-Downloader`、ref `refs/heads/main`，并授予专用服务帐号最低 FCM send 权限；不要使用 Owner/Editor，也不要创建长期服务帐号 JSON key。Variables 名称如下：

- `FIREBASE_PUSH_PROJECT_ID`：目标 Firebase / Google Cloud 项目 ID。
- `GCP_WORKLOAD_IDENTITY_PROVIDER`：完整 `projects/.../locations/global/workloadIdentityPools/.../providers/...`。
- `GCP_FCM_SERVICE_ACCOUNT`：专用服务帐号邮箱。

工作流只给 job 授予 `id-token: write`；`google-github-actions/auth@v2` 通过 OIDC 换取短时 access token，再用系统 `curl` 向 `https://fcm.googleapis.com/v1/projects/$PROJECT_ID/messages:send` POST data-only event。无需安装 gcloud、Firebase admin JSON 私钥、FCM server key、设备 token 数据库或通用 webhook secret。此变量的实际值与 Google Cloud IAM trust 要到首次 `Author cloud-control push` Action 成功才算验证。

> 仓库 Variables 名称已设置；如果首次 `Author cloud-control push` workflow 未以成功结束，表示 Google Cloud 的 OIDC Provider/IAM 绑定、FCM API 启用或 Firebase Console 的 Android app 注册仍需项目管理员核实。此时通知通道尚未端到端有效；轮询和手动刷新仍保留。服务帐号 key 不得放入 GitHub 或 Android app。

## Android 实现

- `AuthorCloudControlMessagingService` 只接受 type=`author_cloud_control_invalidated` 且 revision 为 git commit hex 的 data message。
- `AuthorCloudControlPush` 订阅固定 topic，不向作者服务器上报 FCM token。
- `CloudControlRefreshWorker` 在网络可用时调用刷新 API；消息载荷不能用于跳过 GitHub 文件校验。
- 通知渠道 ID 为 `author_cloud_control_updates`。Android 13+ 用户未授权通知时不展示通知，但配置拉取/刷新仍运行。
- Cloud config 与 manifest TTL 检查和手动刷新仍保留；推送仅加速唤醒，不替代权威配置读取或校验。

## 验收步骤

1. 配好上述 Firebase/GCP/GitHub Variables，并发布包含 FCM 客户端的 E-0.5.2 或更高 APK。
2. 在安装了 Google Play services 的设备上启动 App，检查该设备已订阅 topic。
3. push workflow 对 main 云控 JSON 变更运行成功后，检查 GitHub Actions log 中 FCM HTTP v1 为 2xx、设备收到“作者云控配置”系统通知；通知含 revision 短前缀，不含配置值/密钥。
4. 设备前台或后台回到 App，确认设置 WebDAV 预设 / 下载诊断 flag / 强更策略从 GitHub 原文件刷新，并可在设置页立即手动刷新。
5. 断开网络或关闭通知权限：确认失败重试与 2 分钟前台轮询继续工作。

不要用正式 Release notes 宣称作者已配置好 Firebase/GCP，除非项目所有者已完成上述外部配置和设备验收。
