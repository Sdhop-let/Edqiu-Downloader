# 云控配置指南（作者手册）

> 2026-11-29 首次定稿；2026-12-04 按 E-0.5.2（versionCode 107）候选源码复核。需要此版本或更高版本，客户端才具备 FCM 失效通知；FCM 触发后仍从 GitHub HTTPS 拉取并校验配置，不直接信任消息负载。
> 本文档覆盖：两个云控文件的职责与 schema、当前已注册 flags 消费者、强制更新开关操作手册、**0.1.2 以下版本强更排查结论**。

## 1. 体系总览

| 文件（仓库根目录） | 职责 | 托管地址（客户端硬编码） | 消费起始版本 |
|---|---|---|---|
| `x_api_manifest.json` | X API 接口细节：queryId / bearer（enc1 加密）/ fxHosts / bskyEndpoint / bskyMediaHosts / engineHashes / webdavPresets / announcements | `https://raw.githubusercontent.com/Sdhop-let/Edqiu-Downloader/main/x_api_manifest.json` | queryId 自 1.9.3；公告/预设自 E-0.1.2（versionCode 102） |
| `cloud_config.json` | **产品策略面板**：强更开关/门槛/文案 `forceUpdate` + 自定义开关 `flags` | `https://raw.githubusercontent.com/Sdhop-let/Edqiu-Downloader/main/cloud_config.json` | E-0.1.4 起消费（本文档同批代码落地） |

两个文件**独立拉取、独立校验、互不影响**：任一文件 JSON 坏掉 / 校验不过，只影响自己，不会连带。

- **触发与拉取**：配置 JSON 的 `main` 提交会由 GitHub Actions 经 GitHub OIDC → Google Cloud → FCM topic 发 data-only 失效消息（只含 commit revision）；新版 Android 收到后以 WorkManager 立即从 GitHub HTTPS 重新获取并校验两份权威文件。启动/回到前台、前台每 2 分钟轮询、下载/订阅 TTL 检查及设置中手动立即刷新均保留作兜底。FCM best-effort，不是必达保证，也不在推送载荷中包含配置或密钥。
- **拉取通道**（2026-11-29 触达修复）：① 直连 / 用户代理 → ② gh-proxy.com 镜像前缀自动回退。
  此前只走代理通道，无代理用户收不到任何云控；修复后无代理国内直连也可达。
- **安全约定**：所有字段白名单形状校验，非法值整体拒绝、保留原值（垃圾值不落盘）；
  镜像通道响应同过校验。WebDAV 服务商列表仅取自 `x_api_manifest.json` 的 `webdavPresets`，不是客户端内置网盘预设；清单数组为空时仅显示本地“自定义”入口。云控条目只填充表单模板、不执行代码；由于它能指定服务端地址，维护者须核验并固定经信任的域名，用户保存凭证前也须确认地址。

## 2. cloud_config.json（强更 + flags）schema

```json
{
  "schema": 1,
  "updatedAt": "2026-12-04",
  "forceUpdate": {
    "enabled": true,          // 总开关：false = 全体关闭强更（即使旧清单 minVersionCode > 0）
    "minVersionCode": 104,    // 当前示例门槛：versionCode 低于此值 → 全屏强制更新拦截（0 = 不强制）
    "title": "",              // 可选，拦截框标题，≤40 字，空白 = 内置文案
    "message": ""             // 可选，拦截框正文，≤300 字，空白 = 内置文案
  },
  "flags": {                  // 可选；只有代码显式注册消费者的 key 才会驱动功能
    "showDownloadDiagnostics": true
  }
}
```

| 字段 | 约束 | 非法行为 |
|---|---|---|
| `schema` | 必须 = 1 | 整份拒绝 |
| `forceUpdate.enabled` | 必填 bool | 缺失 → 整块拒绝（保留原值） |
| `forceUpdate.minVersionCode` | 0..999_999，缺省 0 | 越界 → 整块拒绝 |
| `forceUpdate.title` / `message` | 可选，≤40 / ≤300 字，空白视为未提供 | 超长 → 整块拒绝 |
| `flags` | key `^[a-z][A-Za-z0-9_]{0,47}$`；value 仅 bool / 整数（拒绝小数）/ string(≤200)；≤50 条 | 任一非法 → 整体拒绝 |
| `webdavPresets`（`x_api_manifest.json`） | 设置页服务商列表唯一来源；最多 20 条完整记录；id `^[a-z0-9_]{1,32}$`（保留字 `custom` 禁止下发）；每条 name ≤20、HTTP(S) serverUrlTemplate ≤180 必填；remotePathTemplate ≤200、description ≤600、needsMembership 为 bool | 任一非法 → 整批拒绝并保留旧缓存；显式 `[]` 清空全部云端服务商，仅保留客户端本地“自定义”入口；仅呈现表单模板，不执行远端代码 |

**生效语义（重要）**：`cloud_config.json` 一旦被客户端成功拉取（`cloudConfigAt > 0`），
强更策略**以本文件为权威**；旧清单 `minVersionCode` 只对"从未拉到过本文件"的存量客户端（E-0.1.3 及更早）生效。
→ **本文件存在后，强更的开关只认这里**；想开强更必须在这里配，删掉 `forceUpdate` 块 = 维持最后一次下发的值。

### 2.1 当前注册的 flags 消费者（E-0.5.1 / versionCode 106 起）

| flag 名称 | 类型 | 默认值 | 已实现行为 | 当前仓库配置 |
|---|---|---:|---|---|
| `showDownloadDiagnostics` | Boolean | `true` | 设置 → 更新与工具中为 `false` 时隐藏“下载诊断”入口；为 `true` 时显示。云控缓存 revision 更新后，已打开的设置页会重组并读取新值。 | `true` |

当前源码里唯一已注册的 `cloud_config.flags` 功能消费者为此 flag（`XApiClient.CloudFlagKeys` → 设置页调用点）。Schema 合法、被保存或能通过 `cloudFlagBoolean` / `cloudFlagInt` / `cloudFlagString` API 读取，不代表它自动产生功能。其他未被功能代码显式读取的合法 flags 目前只是数据，不会改变 UI 或业务行为；增加实际作用必须同时实现消费者并在这里登记。

## 3. 作者云控通知通道

E-0.5.2 候选源码含 FCM topic `author-cloud-control-v1` 与 GitHub Actions OIDC 工作流；但真实 Firebase/GCP Variables 尚未配置，当前实时通知发送 job 会跳过/Release 会 fail-fast，现有已安装客户端仍走轮询。项目管理员需先完成 [CLOUD_CONTROL_PUSH.md](CLOUD_CONTROL_PUSH.md) 中的 Firebase/OIDC 设置；即便后续 Action 成功，Android GMS 设备的 topic 订阅/通知投递仍需实机验收。

## 4. 强制更新操作手册（作者视角）

### 4.1 开启 / 关闭强更

| 想要的效果 | 操作（改 `cloud_config.json` 推 main） |
|---|---|
| 对低于 vN 的所有版本强更 | `"enabled": true, "minVersionCode": <N 的 versionCode>` |
| **关闭强更**（已发的问题版本给用户喘息） | `"enabled": false`（门槛值无所谓） |
| 恢复强更 | `"enabled": true`，门槛照旧 |
| 自定义拦截文案 | 填 `title` / `message`（留空用内置文案） |

生效延迟：在 FCM 与 Android 后台投递正常时，配置提交后会触发一次即时失效通知，客户端随后拉取并刷新当前 UI；离线/GMS 缺失/省电限制/系统强停等情况下，改由启动、回前台或前台最多 2 分钟轮询兜底。作者也可在设置 → 更新与工具手动立即刷新。

> **门槛提醒**：当前源码候选 `versionCode=107`，云控仓库当前值 `minVersionCode=104` 只拦截 `<104` 的客户端，因此不会拦截 104–107；若要拦截 E-0.5.2（107），门槛至少设为 108。

### 4.2 当前版本对应关系（版本体系：E-0.x，versionCode 自 100 起）

| versionName | versionCode | 客户端能力 |
|---|---|---|
| E-0.1.0 | 100 | queryId 云控 ✅ / 公告 ❌ / 强更 ❌ |
| E-0.1.1 | 101 | 同上 |
| E-0.1.2 | 102 | queryId ✅ / 公告 ✅ / 强更 ❌ |
| E-0.1.3 | 103 | queryId ✅ / 公告 ✅ / 强更 ✅（UpdateGate，认旧清单 minVersionCode） |
| E-0.1.4+ | 104+ | `cloud_config.json` 消费；强更以它为权威，flags 经类型化读取；E-0.5.1+ 注册 `showDownloadDiagnostics`；E-0.5.2+ 含 FCM 实时失效客户端 |

## 5. 排查结论：0.1.2 版本以下（≤102）的强制更新

**核心结论：versionCode ≤ 102 的客户端物理上不可强制更新。**

- 强制更新代码（`UpdateGate.kt` 全屏拦截）是 **E-0.1.3（103，commit aade6a5）引入**的；
  102 及更早的 APK 里根本没有这段代码，云端把 `minVersionCode` 调到多高都不会被消费。
- 这也是 2026-11-28 commit bd32260 的既有结论："旧客户端无强制更新代码，物理上限为弹窗引导 +
  应用内更新检查弹窗"。**这是 APK 已分发的既成事实，任何云端配置都无法改变。**

### ≤102 客户端的全部可达通道（按强度排序）

| 通道 | 客户端版本 | 强度 | 操作 |
|---|---|---|---|
| 公告胶囊（收件箱顶部，warn 级引导升级） | 仅 102 | 软引导，可关闭 | 改 `x_api_manifest.json` → `announcements`（`maxApp: 102` 圈定受众，现有 `e013-upgrade-notice` 即此用途） |
| 应用内「设置 → 检查更新」 | 全部 | 用户主动 | 无需操作（GitHub Releases API 双通道，自动发现新版本） |
| GitHub Release 页面 | 全部 | 被动 | 发版自动可见 |

**给 ≤102 用户的最佳实践**：维持 warn 公告（`maxApp: 102`）持续可见 + 发布新版本（更新弹窗自动兜住）。
100/101 连公告解析代码都没有，只剩「检查更新」一条路——若必须触达这批用户，只能依赖他们主动检查。

## 6. 2026-11-29 同批修复 / 变更清单

1. **新建 `cloud_config.json`**（仓库根目录）+ 客户端 `refreshCloudConfig` / `forceUpdateGate()` /
   `cloudFlag*` 读取器（E-0.1.4 消费）；`CloudGateSupport.effectiveForceMinVersionCode` 合并语义纯函数 + 单测。
2. **强更拦截框支持云端自定义标题/文案**（`forceUpdate.title/message`），并修复内置文案硬编码
   "E-0.1.2" 的缺陷（改为动态取当前版本名）。
3. **云控触达修复**：manifest 与 cloud_config 拉取统一走「直连/代理 → gh-proxy 镜像」双通道；
   `maybeQuietUpgrade` 不再因未配置代理直接跳过——无代理用户从此也能收到公告与强更门槛。
4. 单测：`CloudConfigTest`（11 例）+ 既有 xapi 套件 42 例全绿（`testDebugUnitTest` 随 debug 变体全量编译通过）。
