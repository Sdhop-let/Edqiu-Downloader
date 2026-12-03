# Edqiu Downloader 安全与隐私审计报告（SECURITY_AND_PRIVACY_AUDIT.md）

- 审计对象：`D:/Edqiu/repo`，分支 `main`，Commit `5f18ab7`（feat: E-0.1.3 Bluesky 下载通道）
- 审计方式：纯静态源码审查（只读），未运行任何动态测试；所有结论均附文件:行号证据
- 审计日期：2026-11-28
- 铁律声明：本报告不复现任何真实密钥/密码/Cookie 值，敏感值一律写「字段存在于 X 文件，值已脱敏」

---

## 1. 审计方法与范围

- 范围：`app/src/main`（Kotlin 源码 + Manifest + res/xml）、`x_api_manifest.json`、`engine/ytdlp-manifest.json`、`updater.txt`、`app/build.gradle.kts`、`.gitignore`、`keystore.properties`（不入库确认）。
- 方法：全库关键词检索（cookie/token/authorization/password/secret/bearer/session/Log.*/trustAll/cleartext 等）+ 逐文件精读核心安全面（凭据存储、WebDAV 引擎、更新链路、引擎更新器、X API 客户端、Manifest 权限与备份规则）。
- 不在范围：third-party 依赖二进制本身的安全（youtubedl-android 0.18.1 库内部仅引用其反编译结论注释）；CI/发版脚本（tools/ 仅抽查引用关系）。

---

## 2. 敏感数据分类表

| 数据类型 | 存储位置 | 加密与否 | 是否可导出（云备份/D2D） | 是否进日志 | 证据文件 |
|---|---|---|---|---|---|
| X Cookie `auth_token` / `ct0`（账号登录态） | SharedPreferences `twitter_cookies.xml`（MODE_PRIVATE） | **是**：AndroidKeyStore 别名 `edqiu_cookie_key`，AES/GCM/NoPadding，IV 前置，`enc:v1:` 前缀版本化；旧明文首次读取自动迁移 | **排除**（data_extraction_rules + full_backup_content 双排除） | 否（仅事件日志；路径日志 debug-only） | `CookiePreferences.kt:27-114`；`data_extraction_rules.xml` |
| yt-dlp Cookie 临时文件（Netscape 明文） | `filesDir/yt-dlp-cookies/twitter-*.txt`，单次下载生命周期 | 否（临时明文；yt-dlp `--cookies` 协议要求） | filesDir 随 auto-backup 理论可上云，但「用后即删 + 每次启动清理」缩短窗口 | 否（文件路径日志仅 debug 构建，`YoutubeDLService.kt:455-457`） | `YoutubeDLService.kt:431-476`；调用方 finally 删除 `InternalMediaDownloader.kt:404` |
| WebDAV 密码（每网盘预设一份） | SharedPreferences `cloud_sync.xml`（`cfg_{pid}_password` 键） | **是**：`SecretBox`（AndroidKeyStore 别名 `edqiu_cloud_sync_key`，同 Cookie 方案），旧明文自动迁移 | **排除**（`cloud_sync.xml` 在两份排除清单中） | 否（用户名掩码 + 密码只记长度，`WebDavEngine.kt:88-96,366-371`） | `CloudSyncPreferences.kt:65-69,220-230`；`SecretBox.kt:26-114` |
| WebDAV serverUrl / username / remotePath | 同上 `cloud_sync.xml` | 明文（非密码级机密，可接受） | 排除 | username 掩码进日志；serverUrl 进日志（`safeUrlForLog` 仅截 160 字符，**不脱敏结构**） | `CloudSyncPreferences.kt:210-213`；`WebDavEngine.kt:85-96` |
| 第三方解析 API Key（付费凭证） | SharedPreferences `third_party_api.xml` | **是**：`SecretBox`（别名 `edqiu_third_party_api`），2026-11-07 修复 | **未排除**（两份排除清单均无 `third_party_api.xml`，见 P2-1） | 否 | `ThirdPartyApiPreferences.kt:14-40` |
| X 公共 Bearer + GraphQL queryId | SharedPreferences `x_api_config.xml` | 明文（X 网页前端公开常量，非账号机密） | 未排除（无实害） | bearer 值不进日志 | `XApiClient.kt:52-56,484-485` |
| 代理 host/port/type | SharedPreferences `proxy_settings.xml` | 明文（无认证代理密码字段，代理不支持鉴权） | 未排除（无实害） | 否 | `ProxyPreferences.kt:12-34` |
| 引擎版本账本 / 远端版本黑名单 | SharedPreferences `youtubedl-android` | 明文（非机密） | 未排除（无实害） | 否 | `YtdlpEngineUpdater.kt:79-86,114-122` |
| 待安装 APK 路径 | SharedPreferences `app_update_pending` | 明文（非机密） | 未排除 | 否 | `AppUpdateService.kt:205-230` |
| 下载历史 / 订阅 / 作者元数据（用户行为数据） | Room DB（`app/src/main/java/com/ed/edqiu/data/db/`） | 明文 | 随 WebDAV 历史备份上传至**用户自己配置的服务器**（用户知情授权）；备份 payload 不含任何 Cookie/Token/密码（`BackupModels.kt` 全文核对） | 部分进日志（见 §3-6 DirectoryScanner） | `data/backup/BackupModels.kt:73-190` |
| 签名密钥（构建期） | `keystore.properties` + `keystore.jks`（本地） | 文件不在 git 内：`.gitignore:12-15` 明确忽略，`git ls-files` 证实未提交 | N/A | N/A | `.gitignore`；`git ls-files` 输出 |

降级路径说明（P2-6）：`CookiePreferences.kt:67-74` 与 `SecretBox.kt:86-93` 在 Keystore 异常（极端设备故障）时**回退明文落盘**（`plain:v1:` 前缀）并仅 `Log.w` 提示——设计权衡保可用性，极端场景凭证明文存在于 SharedPreferences。

---

## 3. 日志脱敏现状与风险点清单

### 3.1 总体现状

- **不存在统一 Log Redactor**（全库无 redactor/redact/统一日志门面；脱敏为各文件自发的局部函数）。
- **release 构建不混淆、不剥离 Log**（`app/build.gradle.kts:82` `isMinifyEnabled = false`），全部 `Log.d/i/w/e` 在 release 包 logcat 可见。
- 全库 `Log.*` 使用约 90+ 处（`android.util.Log` 直用，无 Timber）。
- 已有的良好实践（值得肯定）：
  - `WebDavEngine.kt:88-96` `maskUsername()` 用户名掩码；`:85` `safeUrlForLog()` URL 截断；密码只记长度（`:433`）；
  - 分享正文 / 剪贴板内容（可能含密码验证码）已 debug-gate：`CaptureIntentActivity.kt:152-157`、`ClipContentReader.kt:83-89`；
  - Cookie 文件路径 debug-gate：`YoutubeDLService.kt:455-457`；
  - 同步历史错误字段承诺脱敏（`CloudSyncPreferences.kt:24`）。

### 3.2 可能打印敏感数据的真实代码点（文件:行号）

| # | 位置 | 内容 | 风险说明 |
|---|---|---|---|
| 1 | `InternalMediaDownloader.kt:401` | `Log.w(TAG, "视频格式探测失败，保留渐进源: $url", e)` | 完整媒体 URL 进 release logcat；X CDN URL 一般无签名参数，但异常堆栈可能携带请求上下文 |
| 2 | `InternalMediaDownloader.kt:614` | `Log.w(TAG, "Range 探测失败，降级单流下载：$url", e)` | 同上 |
| 3 | `InternalMediaDownloader.kt:922` | `Log.w(TAG, "下载中断…url=$url 已有 …", e)` | 同上 |
| 4 | `InternalMediaDownloader.kt:860` | `Log.w(TAG, "HTTP 416…清零重下：$url")` | 同上 |
| 5 | `MetadataFetcher.kt:65` | `Log.w("MetadataFetcher", "fetch failed: $url", e)` | 元数据 API URL（含推文 id，可关联用户浏览对象） |
| 6 | `DirectoryScanner.kt:74` | `Log.d(TAG, "Rebuilt history entry: url=${entity.url}, uploader=…")` | **用户下载历史 URL + 作者名**批量进日志（隐私行为画像） |
| 7 | `WebDavEngine.kt:470`（另 `:263,268`） | `Log.w(… "body=$body")` 服务器响应体前 300 字节 | 个别网盘错误页可能回显路径/账号信息（弱风险） |

URL 类风险整体定级 P2：媒体 URL 多为 CDN 直链无签名参数，但 §6 目录扫描日志直接泄露用户浏览/下载记录，建议优先处理。

---

## 4. 备份/凭据安全评估

**结论：凭据存储与备份排除整体做得到位，存在两处收尾缺口（P2-1、P2-6）。**

1. **本地存储**：三类高敏凭证（X Cookie、WebDAV 密码、第三方 API Key）均为 AndroidKeyStore AES/GCM 加密落盘，密钥不可导出（TEE/StrongBox 保护），IV 随机 12 字节、版本化前缀、旧明文自动迁移——方案正确（`CookiePreferences.kt:47-114`、`SecretBox.kt:66-104`）。
2. **云备份/D2D 排除**：`data_extraction_rules.xml` 与 `full_backup_content.xml` 排除了 `twitter_cookies.xml`、`cloud_sync.xml`、`backup_credentials.xml`、`download_path.xml`，并注释说明动机（Keystore 密钥不迁移，密文迁走必解密失败）。缺口：`third_party_api.xml` 未排除（P2-1）。
3. **WebDAV 备份内容**：备份 payload 仅含链接历史/作者元数据（`BackupModels.kt`），核对无 Cookie/Token/密码字段；上传走用户自己配置的 WebDAV 服务器。
4. **传输安全**：WebDAV 走 Basic 预授权 + Digest 自动降级（`WebDavEngine.kt:1084-1110`），Digest 实现 MD5/MD5-sess + qop=auth（`:1133-1174`）。`allowInsecureTls` 开关默认关、开启后 trustAll + hostnameVerifier 恒真（`:139-150`）——NAS 自建场景设计使然，但见 P2-3。`usesCleartextTraffic=true` 下用户填 http:// 地址时 Basic Auth 明文传输，Manifest 注释已自述并指引文档（`AndroidManifest.xml:58-62`），见 P1-2。
5. **日志面**：同步历史 error 字段声明脱敏；引擎日志密码只记长度、用户名掩码——未发现密码/Cookie 值进日志。

---

## 5. 更新链路信任模型评估

### 5.1 App 自更新（`AppUpdateService.kt`）

- 清单来源：GitHub Releases API `api.github.com`（HTTPS）→ 失败回退 `gh-proxy.com` 第三方镜像前缀（`:18-23,282-295`）。
- 安装前校验（`:180-202`）：① APK 归档可解析；② versionCode ≥ 当前（拦降级）；③ **签名证书与已装应用逐字节一致**。
- **当前信任根 = 本机已装应用的签名证书**。这是强信任根：即使 gh-proxy 镜像或 GitHub 资产被替换，重打包无法伪造签名，安装被拦。`.part` 原子写防半截包（`:119-163`）。
- 残余风险：更新弹窗展示的 release notes 文本来自远端 JSON（镜像通道下可被镜像篡改），纯文本渲染风险低（P2-8）。

### 5.2 云控清单（`x_api_manifest.json` → `XApiClient.refreshManifest`）

- 来源：`https://raw.githubusercontent.com/Sdhop-let/Edqiu-Downloader/main/x_api_manifest.json`（`XApiClient.kt:73-74`），无代理时依赖用户代理通道。
- 校验：**只有形状白名单**——queryId `^[A-Za-z0-9_-]{10,}$`、bearer 形状、fxHosts/bskyEndpoint 必须 `https://` 主机形态、webdavPresets id/模板形态、announcements url 须 https（`:389-397,529-606`）。**无签名、无哈希校验**。
- **当前信任根 = GitHub raw TLS + 仓库写权限 + 形状校验（不签名）**。清单的 fxHosts / bskyEndpoint 受内置域后缀基准约束，但 `allowedHostSuffixes` 可云控扩展，`webdavPresets` 的 HTTPS 模板也没有固定服务商域名 allowlist；仓库或账号被攻破仍可能重定向到攻击者控制的 HTTPS 主机。当前 APK 云控刷新上限 2 分钟（旧版保留原 TTL）。后果评估：媒体下载无内容签名校验，恶意实例可返回任意媒体文件（用户误下载内容风险，非代码执行）；代码执行需要配合 §6 引擎链，单独不构成 RCE。定级 P1-3。

### 5.3 updater.txt

- 仓库根 `updater.txt` 内容为一次「ClassNotFound」错误输出（乱码），全库（app/engine/tools）grep 无任何引用——**遗留垃圾文件，非更新机制组成部分**，建议删除（避免误导审计者/用户）。

---

## 6. 引擎载荷完整性评估

### 6.1 yt-dlp 引擎（`YtdlpEngineUpdater.kt`）

- 落位：`noBackupFilesDir/youtubedl-android/yt-dlp/yt-dlp`（`:339-346`）——noBackupFilesDir 不参与云备份。库 init 仅当二进制不存在时才从 APK 释放，云端更新版本重启不被覆盖（`:20-24` 注释，反编译实证）。
- 更新链：GitHub API（代理通道）→ **gh-proxy.com 镜像回退**；release JSON 与二进制**走同一镜像通道**（`fetchTextWithFallback:422-432` + `downloadTo:453-471`）。
- 完整性校验（`validateBinary:401-415`）：① ≥1MB 下限；② 头部 `#!` 或 `PK` 魔数；③ 长度与 GitHub release 元数据 size 精确一致；④ 装后真实环境试运行 `--version`；⑤ 失败回滚 + 远端版本黑名单 + LKG 静态清单回退（`engine/ytdlp-manifest.json`）。
- **无签名/官方哈希校验**。关键缺口：size 元数据本身也经镜像获取——镜像若同时篡改 JSON size 与恶意 zipapp，全部四道校验（除试运行外）均可通过；恶意 zipapp 完全可以 `--version` 正常输出而 payload 任意 Python 代码 → **潜在任意代码执行**。定级 P1-1（详见 §7）。
- LKG 清单同样经镜像拉取且仅校验 `assetUrl` 须 https（`parseManifest:323-337`），与主链同源风险。

### 6.2 运行期完整性

- 落位后的二进制每次启动**不做哈希复检**（库 init 只判断 exists）——root 设备/本地路径篡改后不会被检测。无云备份暴露面（noBackupFilesDir），实际攻击前提高，记入待验证/低风险。

---

## 7. 风险分级表

> P0 = 需立即修复的高危实害；P1 = 明确攻击面/信任模型缺陷，应优先排期；P2 = 纵深防御与合规改进。

| 级别 | 风险描述 | 证据 | 建议方向 |
|---|---|---|---|
| **P0** | 无 | — | — |
| **P1-1** | yt-dlp 引擎云更链路无签名/官方哈希校验，且 release JSON 与二进制同走 gh-proxy 第三方镜像——镜像被攻破/作恶可投递与「伪造元数据 size」一致的恶意 zipapp（试运行可正常通过），形成**任意代码执行**通道（墙内用户主走镜像通道，暴露面现实存在） | `YtdlpEngineUpdater.kt:78,422-432,453-471,401-415`；`engine/ytdlp-manifest.json` | 利用 GitHub release API 的资产 digest（或上游发布物官方 sha256SUMS）做固定哈希校验，哈希来源与下载源分离（如哈希走代理直连、二进制允许镜像）；LKG 清单内固化 verified 哈希 |
| **P1-2** | `usesCleartextTraffic="true"` 全局放行明文 HTTP，无 networkSecurityConfig 收窄——WebDAV Basic Auth 明文凭证可被同网络截获；同时放开了其他所有域名的明文通信 | `AndroidManifest.xml:51,58-62` | 引入 `networkSecurityConfig`：默认 cleartextTrafficPermitted=false，仅对用户显式填写的 http WebDAV 场景引导/警示（无法按域名动态白名单时，至少在设置页对 http 地址强提示） |
| **P1-3** | 云控清单（x_api_manifest.json）无签名验签；fxHosts/bskyEndpoint 默认受域后缀 allowlist 限制，但 `allowedHostSuffixes` 可云控扩展、WebDAV HTTPS 模板不固定到已知域名——仓库或账号被攻破仍可能重定向相关客户端请求（当前 APK TTL 上限 2 分钟，旧版保留历史 TTL）；下载内容无完整性校验 | `XApiClient.kt:73-74,371-439,529-543` | 清单附 Ed25519/Minisign 签名文件 + APK 内置公钥验签；过渡方案：fxHosts 收敛为域名后缀白名单（如限 *.fxtwitter.com 系）+ 换源公告改走 Play 式慢通道 |
| **P2-1** | `third_party_api.xml`（API Key 密文）未加入云备份/D2D 排除清单——密文随 Android 云备份离开设备（Keystore 密钥不迁移，恢复后解密失败回空，无明文实害，但密文离设备不必要） | `ThirdPartyApiPreferences.kt:16-17`；`data_extraction_rules.xml` / `full_backup_content.xml` | 两份排除清单各加一行 `<exclude domain="sharedpref" path="third_party_api.xml" />` |
| **P2-2** | release 包未剥离日志（不混淆）且无统一 Log Redactor；多处 `Log.w/d` 打印完整 URL，其中 `DirectoryScanner.kt:74` 批量泄露用户下载历史 URL/作者名（行为画像），`InternalMediaDownloader` 4 处 + `MetadataFetcher` 1 处泄露访问目标 | `app/build.gradle.kts:82`；§3.2 表 | 引入统一日志门面（release 自动降级/脱敏 URL query+path），或开启 minify + release 剔除 Log.d/v；至少修复 DirectoryScanner 的历史 URL 日志 |
| **P2-3** | `allowInsecureTls` 开启后 trustAll + hostnameVerifier 恒真，WebDAV 凭证与备份内容可被 MITM；开关默认关但 UI 无强风险提示的证据 | `WebDavEngine.kt:103,139-150` | UI 明示「证书不校验，凭证可被截获」；可加仅限私网 IP 提示/限定 |
| **P2-4** | WebDAV 失败日志打印服务器响应体前 300 字节，个别网盘错误页可能回显账号/路径 | `WebDavEngine.kt:263,268,470` | 响应体日志改为仅状态码 + 白名单字段 |
| **P2-5** | yt-dlp Cookie 临时文件为明文 Netscape 格式，进程异常被杀时残留至下次启动才清理（正常路径 finally 删除 + 启动清理已覆盖大窗口） | `YoutubeDLService.kt:431-476`；`EdqiuApplication` 启动清理 | 可接受；可选：落盘前目录设 `Context.MODE_PRIVATE` 已满足，或改用内存 stdin 传递（yt-dlp 不支持则维持现状） |
| **P2-6** | Keystore 异常时凭证降级**明文落盘**（`plain:v1:`），仅 Log.w——极端设备故障下 Cookie/WebDAV 密码明文存在于 SharedPreferences | `CookiePreferences.kt:67-74,106-114`；`SecretBox.kt:86-93` | 降级时提示用户重设设备/重新保存；或拒绝降级改报错（牺牲可用性，需产品决策） |
| **P2-7** | `MANAGE_EXTERNAL_STORAGE` 高敏权限（「所有文件访问」）；业务理由（写公共目录 /storage/emulated/0/edqiu + API30+）成立，侧载分发可接受，但远超 ScopedStorage 最小化原则 | `AndroidManifest.xml:30-32` | 评估改用 SAF/MediaStore 限定目录；若维持现状，在设置页展示权限用途说明 |
| **P2-8** | App 更新弹窗的 release notes 文本与版本信息经 gh-proxy 镜像获取，可被镜像篡改（展示层误导；APK 本体有签名校验兜底，无安装实害） | `AppUpdateService.kt:84,282-295` | release notes 仅在官方直连通道成功时展示；镜像通道标注「来源：镜像」 |
| **P2-9** | 仓库根 `updater.txt` 为遗留错误输出文件（无任何引用），易误导安全审计者与用户 | `updater.txt`；全库 grep 无引用 | 删除 |

权限逐条标注（§审计清单第 9 项）：

| 权限 | 判定 |
|---|---|
| `INTERNET` | 必要 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | 必要（WorkManager 前台备份，API34+ 要求） |
| `POST_NOTIFICATIONS` | 必要（下载进度通知，失败静默降级） |
| `WRITE_EXTERNAL_STORAGE`（maxSdk 29） | 必要（旧设备公共目录） |
| `MANAGE_EXTERNAL_STORAGE` | **必要性存疑**（P2-7：高敏权限，可用 SAF/MediaStore 替代，但侧载下载器场景可辩护） |
| `REQUEST_INSTALL_PACKAGES` | 必要（应用内自更新） |
| 自定义 signature 级 `READ_DOWNLOAD_MEDIA`（3 个变体） | 合理（ContentProvider 按 signature 保护） |
| `<queries>` 4 包名 + 3 authorities | 合理（旧包迁移/分享检测） |

网络安全其余项（§清单第 6/8 项）：XApiClient / DownloaderClient / WebDavEngine 默认通道均走系统信任链，未发现其他 trustAll 或 TLS 禁用点（trustAll 仅 WebDavEngine insecure 开关一处，`WebDavEngine.kt:139-150`）；debug Manifest 仅追加 exported BlurTestActivity（debug-only 实验页，release 不含，可接受）。导出/诊断（§清单第 7 项）：**未发现应用内日志导出/诊断包功能**，日志仅进 logcat，无导出前脱敏问题。

---

## 8. 待验证项清单

1. gh-proxy.com 镜像服务的忠实性与自身安全（无法静态判断；P1-1/P2-8 的暴露面前提）——建议抓包验证其是否原样转发 GitHub 资产。
2. `setUserAuthenticationRequired` 未设置的 Keystore 密钥在锁屏状态下也可被应用自身使用（标准行为，非缺陷）；未验证设备是否实际走 TEE/StrongBox（依厂商）。
3. youtubedl-android 0.18.1 库 init 的「不存在才释放」行为与落点，目前依据源码内反编译注释（`YtdlpEngineUpdater.kt:19-24`），未独立反编译复核。
4. release 包真实运行时的 logcat 输出面（Log 未剥离的静态判断 `build.gradle.kts:82`，未实际安装验证）。
5. 云备份排除清单是否被部分厂商 ROM 的私有备份通道（非标准 Android backup）绕过——超出静态审计能力。
6. Bluesky PDS blob 媒体 URL 是否携带可关联用户的签名参数（决定 §3.2 URL 日志风险的实际敏感度）。
7. `x_api_manifest.json` 的 `webdavPresets` 允许 `http://` 模板（`XApiClient.kt:588`）——云控可推送 http 模板诱导用户配置明文服务器；实际诱导成功率与 UI 呈现方式待产品验证。
