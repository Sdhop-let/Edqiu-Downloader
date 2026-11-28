# Instagram 平台能力评估报告

> 阶段 3 评估子任务（任务书 6.1 第 3 条）。2026-11-28 起草，评估基线 main @ 698e78b。
> 定位：完成 Instagram「公开内容 / 用户授权内容」范围内的能力评估，明确认证、隐私和访问限制；**不承诺绕过登录、验证码或访问限制**。
> 调研性质：只读代码 + 网络调研，本报告是本任务唯一写动作；所有代码引用基于 main @ 698e78b，调研结论注来源与日期，拿不准处标「待验证」。

---

## 1. 现状盘点（代码占位真实位置与形态）

Instagram 在代码中是「**识别不下载**」占位，共五处关键形态：

| # | 位置 | 形态 |
|---|---|---|
| 1 | `app/src/main/java/com/ed/edqiu/domain/PostUrlParser.kt:31-33` | 正则 `INSTAGRAM_POST`：识别 `instagram.com/(p\|reel)/{shortcode}`，仅 p/reel 两种形态（无 /tv/、无 stories） |
| 2 | `PostUrlParser.kt:48-49` + `:71-72` | parse 产出 `PostRef.Instagram(shortcode)`；KDoc 注明「E-0.1.3 识别不下载，占位」 |
| 3 | `app/src/main/java/com/ed/edqiu/data/repository/DownloaderClient.kt:70` | 下载分派硬编码失败：`is PostRef.Instagram -> LaunchResult.Failed("Instagram 下载通道将在后续版本提供")` |
| 4 | `app/src/main/java/com/ed/edqiu/orchestrator/Platform.kt:11` + `MediaInput.kt:12-13` + `MatchResult.kt:16` | 编排层类型体系已给 IG 留位：`Platform.INSTAGRAM` 枚举、MediaInput.postId=shortcode 口径、MatchResult 映射注释齐备 |
| 5 | `app/src/main/java/com/ed/edqiu/orchestrator/DefaultDownloadOrchestrator.kt:396` | 引擎链构造：`Platform.INSTAGRAM, Platform.UNKNOWN -> emptyList()`——IG 链恒为空 → EngineSelection 返回 NoEngineAvailable（`EngineSelection.kt:106-118` 能力硬过滤口径），fromSkip=true 不烧重试额度 |

订阅线（与下载线不同，**已有实验性通道**）：

| # | 位置 | 形态 |
|---|---|---|
| 6 | `app/src/main/java/com/ed/edqiu/service/SubscriptionManager.kt:277-286` | 订阅检测分支：IG 走 yt-dlp 用户页，失败静默（「网络/风控」，:281） |
| 7 | `SubscriptionManager.kt:517-531` | `fetchInstagramPostIds`：yt-dlp `flat-playlist` 抓 `instagram.com/{handle}/` 用户页取 shortcode 列表（实验性，风控严） |
| 8 | `SubscriptionManager.kt:256-258,279` | cookie 文件仅 IG 通道按需写、用完即删（2026-11-07 审计修复） |
| 9 | `app/src/main/java/com/ed/edqiu/data/database/SubscriptionEntity.kt:14,51` | `PLATFORM_INSTAGRAM = "instagram"`，注释「yt-dlp 用户页（实验性，风控严，失败静默）」 |
| 10 | `app/src/main/java/com/ed/edqiu/ui/subscription/SubscriptionScreen.kt:234` | 订阅页 IG 作品下载入口已隐藏（E-0.1.2 死按钮修复） |

相关决策存档：`docs/PLAN-E-0.1.3.md:39-41`「IG：cookie 依赖 + 平台风控复杂度高，不适合与 Bluesky 同版抢资源」；`:77` 定案「Instagram 不进本版（E 独立版本）」。测试覆盖仅识别口径（`PostUrlParserTest.kt:89-98`）。

**小结**：架构侧（枚举/Resolver 接口/能力模型/订阅识别）全部已为 IG 预留，缺口只在引擎层——无 IG 可用引擎，占位语义由「空引擎链 → NoEngineAvailable」自然表达。

---

## 2. 技术可行性调研

### 2.1 官方 API 路线

| 路线 | 现状（来源与日期） | 对本项目的可用性 |
|---|---|---|
| **Instagram Graph API** | 仅限 Business/Creator 账号，且**只读已 OAuth 授权连入 App 的账号自身内容**（media/caption/media_url/insights）；Meta App Review 必经，第三方数据用例按政策直接拒审。Basic Display API（消费级账号唯一官方读取口）已于 **2024-12-04 退役**，此后不存在读任意个人账号的官方途径（Meta 开发者文档 + CreatorCrawl 2026 年述评，2026-08 核验；GitHub hermes-socmed 笔记 2026-08 核验） | 不可得：本产品是媒体下载 App，不是「账号持有者自助管理工具」，App Review 场景不匹配；且 Graph API 不提供「读任意公开帖子」端点 |
| **Business Discovery**（Graph API 子能力） | 用自有专业账号 token 查询**其他专业账号**的公开计数与 media（含 media_url），但不支持个人账号、拿不到评论文本/stories/ followers，媒体对象无法单独 GET（lurkapi.com 2026 年述评） | 边缘可用但无意义：仅覆盖专业账号公开帖，且要求用户先注册 Meta 应用/专业账号——与「粘贴链接即下载」的产品心智冲突 |
| **oEmbed**（`graph.facebook.com/instagram_oembed`） | **2026-06-15 起公开内容免 token**（2020-10~2026 年中曾要求 App token + oEmbed Read 权限）；2026-11 实测响应只含 `html`（embed.js 片段），**不再返回 thumbnail_url/author_name 等字段**；私有/缺失帖返回 400 code 24（oembedproviders.com 2026-11 实测记录；Meta 官方文档 v27.0） | 不能做下载源：返回的是渲染用 embed HTML，不是媒体直链；仅可用于「确认帖子公开存在/取规范化 embed 页 URL」的间接用途 |

**结论**：官方 API 面对「任意公开帖子」零覆盖。用户授权内容（用户自己的专业账号）理论上可走 Graph API，但需要 Meta App Review 与 OAuth 流程，成本/审 rejection 风险高，与当前产品形态不匹配（详见 §4）。

### 2.2 公开网页与 Embed 页面

| 路面 | 现状 | 可获取面 |
|---|---|---|
| **帖子正文页** `instagram.com/p/{code}/` | 2023 年中起强制登录墙：登出访客只见**首图 + 截断文案 + 登录弹窗**，视频不可播（picuki.site 述评 2026-11；gallery-dl 官方 FAQ「2023 年中起几乎全部内容要求登录」） | 匿名下基本为零，不作为解析源 |
| **Embed 页** `instagram.com/p/{code}/embed/` | 匿名可访问，页面 HTML 中仍含首图 CDN 直链（`*.fbcdn.net` display_url）与作者名；**单视频/Reels 的 video 直链提取不稳定**——部分帖 embed 播放器含可提取的低清/完整视频 URL，部分被风控挡回。商业数据商（upapi.io「Instagram Get Post Info via embed page，2026-11-02 更新」）仍以 embed 页为抓取面，证明该面**存在但属于灰色持续性资产** | 图片帖：首图可得；**Carousel：embed 仅渲染首图，其余 slide 匿名不可得**；视频/Reels：待验证（时有时无）；Stories：embed 体系不支持（devs2.org embed 述评 2026-11） |
| **未公开 GraphQL**（`xdt_shortcode_media`） | 2025-01 有匿名调用成功样例（返回 display_url/video_url/sidecar 全量），但 doc_id 每 2~4 周轮换、X-IG-App-ID 校验、TLS 指纹与风控持续收紧（community.qtorque.io 2025-01 样例；GitHub hermes-socmed 笔记 2026-08） | 技术上最强但**明确属于未公开接口+反爬规避**，触碰「绕过访问控制」红线（见 §3），**不纳入方案** |

### 2.3 第三方开源方案现状（只调研，不引入）

| 工具 | 登录要求 | 被限现状 |
|---|---|---|
| **gallery-dl** | Instagram 提取器自 2023 年中起**强制 cookies**（浏览器导入或 cookies.txt）；无 cookie 直接 401 重定向登录页（gallery-dlp.github.io 2026 文档；issue #7292 2025-04 即使带 cookie 仍被新 bot 检测拦截的实例） | 有 cookie 也需 User-Agent 一致 + 请求间隔 ≥2-3s；数据中心 IP 严限 |
| **instaloader** | 匿名访问「重定向登录页」为常态，官方 Troubleshooting 将 429/VPN/云 IP 严限列为已知问题；登录后仍需速率自控（instaloader.github.io Troubleshooting，2025-2026 持续更新） | 匿名功能实际已废；登录账号有封号风险 |
| **yt-dlp**（项目订阅线现状） | IG 提取器部分场景可用，常用需 cookies；风控严（本项目 `SubscriptionManager.kt:14` 注释自证「实验性，风控严，失败静默」） | 已在订阅线实战，失败率高 |

**结论**：第三方开源方案的共同前提是**登录态 cookie**——即「登录态抓取」，落到条款与封号问题上（§3）。

### 2.4 内容形态可获取性差异汇总

| 形态 | 匿名（公开账号） | 登录态（公开账号） | 私密账号 |
|---|---|---|---|
| 单图帖 | Embed 页首图可得（稳定度中，待真机验证） | 可得 | 不可得 |
| Carousel | **仅首图**；其余 slide 匿名不可得 | 可得全部 | 不可得 |
| 视频 / Reels | embed 播放器偶含直链，**不稳定（待验证）**；无可靠匿名视频面 | 基本可得 | 不可得 |
| Stories / Highlights | 不可得（临时内容，embed 不支持，登录墙） | 可得（24h 窗口） | 需关注关系 |
| 直播回放 | 不可得 | 部分可得 | — |

---

## 3. 认证与隐私边界

### 3.1 内容三分类

1. **公开内容（匿名可达）**：公开账号的 embed 页首图、（部分）embed 视频直链、oEmbed 元数据。Meta v. Bright Data 判决（N.D. Cal., 2024-01-23, Judge Edward Chen）认定「Meta 条款不约束登出状态的公开数据抓取」「CAPTCHA 不等于登录墙，不把公开信息变成私有信息」（Bright Data 官方博客 2024-01；Quinn Emanuel 分析备忘录）——**登出状态下抓公开页面在条款层面有司法背书**，但判决明确是窄口径（仅违约理论、仅地方法院、Meta 后续撤案而非承认逻辑），其他诉由（不當得利/侵权干预）当时仍待审（quinnemanuel.com 备忘录；thunderbit.com 2026 法律述评）。
2. **用户授权内容**：用户自己的账号（Graph API 路线）或用户自己的登录态 cookie（第三方路线）。
3. **私密/受限内容**：私密账号内容、Stories（无授权视角）、登录墙后的完整 Carousel/视频。**一律不可触碰。**

### 3.2 登录态的条款与执法边界

- **条款现状**：Instagram 条款禁止以自动化方式采集信息（除非事先获得许可）。Bright Data 判决将该条款的适用范围限定在「登录使用服务的用户」——即**用账号 cookie 登录后抓取，明确落在条款约束内**，属违约行为（Meta v. Bright Data 判决意见原文，2024-01-23）。
- **执法趋势**：Meta 自述每天拦截 FB/IG/WhatsApp 上数十亿次疑似未授权抓取（thunderbit.com 转述 Meta 隐私进展页，2026）。常见后果阶梯：账号封禁/停权（激进修抓时高概率）→ C&D 律师函 → 民事诉讼（商业性/高流量时）。2021 年 5.33 亿条 FB 数据泄露事件后监管反应强烈；Meta 对登录态/大规模抓取的民事追索意愿明确。
- **对本项目的具体风险**：若内置登录态通道，等于**把条款违约与封号风险转移给最终用户个人账号**（登录 cookie 归属用户），产品方仍可能因「促成绕过」被质疑；且 cookie 是持久凭证，落盘即隐私资产（项目已在订阅线被迫处理「明文 cookie 用完即删」问题，`SubscriptionManager.kt:253-255` 审计注释）。

### 3.3 红线清单（不可做）

1. ❌ 不绕过登录墙/验证码/访问控制（含未公开 GraphQL 端点 + 伪造 App-ID/LSD 头的调用方式）；
2. ❌ 不抓私密账号内容、Stories、Highlights 等任何非公开授权内容；
3. ❌ 不内置/诱导用户提供登录 cookie 的批量抓取通道（用户账号封禁风险 + 条款违约）；
4. ❌ 不做 DRM 保护内容（IG 媒体无 DRM，但服务端签名 URL 有效期机制**不是 DRM、也不应反制**——直链过期属正常现象，不重签不绕签）；
5. ❌ 不做匿名批量/爬虫式抓取（与 Bright Data 判决背书的「低频、单帖、用户主动发起」相区分）。

---

## 4. 合规结论

**「公开内容 + 用户授权内容」范围内可做的最小集合**：

- ✅ **公开账号单图帖**：embed 页匿名解析首图（低频、用户主动粘贴触发）——合规面最稳（登出 + 公开数据 + 单帖粒度，落在 Bright Data 判决背书范围内）；
- ✅ **公开账号 Carousel**：仅明确告知「embed 面只能取首图」，或整帖降级为「首图 + 原帖跳转」——不伪装全量能力；
- ⚠️ **公开账号视频/Reels**：embed 播放器直链提取**技术可行性待真机验证**；若验证通过则同属公开登出面，可纳入；验证不过则该形态本版不可得；
- ❌ **Stories/私密内容/登录态批量抓取**：明确不做（§3.3 红线）；
- 🔶 **用户授权内容**（Graph API + Meta App Review + OAuth）：长期路线，投入大（App Review 1-4 周×N 轮、reject 风险高、仅覆盖专业账号），**本阶段不启动**，仅作为未来「创作者自助备份」功能的候选路径存档。

---

## 5. 技术接入方案（基于现有 orchestrator 架构）

三个分档，全部复用阶段 2 已落地的接口体系（`orchestrator/PlatformResolver.kt:14` / `DownloadEngine.kt:10` / `EngineCapability.kt:17`），适配范式照抄 `adapters/XPlatformResolver.kt`（canHandle 委托 PostUrlParser + fusedResolution）：

### 档位 A：占位报错版（= 现状微调，0.5~1 天）

- 保持 `DownloaderClient.kt:70` 硬编码失败语义，或迁移为「IG resolver（canHandle=EXACT）+ 空引擎链 → NoEngineAvailable」的自然占位（`PHASE2_ORCHESTRATOR_DESIGN.md:124` 既定口径）；
- 补齐 EngineCapability 文案与诊断 UI（`DiagnosticsViewModel.kt:103` 已有平台名映射）。
- **能力声明**：IG / 无引擎 / NoEngineAvailable。零风险，零维护。

### 档位 B：Embed 公开版（受限可做，前置一个 PoC 验证项）

新增两个文件 + 一处注册（不动任何既有引擎）：

```
orchestrator/adapters/IgPlatformResolver.kt
  resolverId = "ig-posturl", platform = INSTAGRAM
  canHandle = PostUrlParser.parse → PostRef.Instagram → EXACT + shortcode（照抄 XPlatformResolver.kt:34-49 范式）
  resolve = 拉取 https://www.instagram.com/{p|reel}/{shortcode}/embed/ 页面 HTML，
            正则/解析提取 fbcdn 图片直链 + 作者名 → ResolveResult(单图)
  fusedResolution = false（IG 需要独立解析阶段）

orchestrator/adapters/IgDownloadEngine.kt
  id = "ig-embed"（新增 DownloadEngineHealth.ENGINE_IG 常量，健康中枢 id 体系扩展点）
  capabilities = EngineCapability(
      platforms = setOf(INSTAGRAM),
      mediaKinds = setOf(IMAGE),          // 视频验证通过后才扩 VIDEO
      requiresAuth = false,
      maxQualityShortEdge = 0（不适用）/ supportsMuxing=false / supportsRangeResumption=false,
      rateLimitRisk = HIGH                // embed 面风控不可控，保守声明；EngineSelection.kt:89 排序天然压后
  )
```

- 注册点：`DefaultDownloadOrchestrator.kt:396` 的 `Platform.INSTAGRAM -> emptyList()` 改为 `listOf(ENGINE_IG)`（一行）；
- ResolveOptions 已带 proxyUrl（`DownloaderClient.kt:111-113` 智能代理口径复用）；端点主机建议纳入 manifest 云控（PLAN-E-0.1.3.md:75 Bluesky 云控同构约定）；
- 失败语义：embed 页 404/风控 → PostGone / Unknown，靠既有熔断/亲和记账（`DownloadEngine.kt:22` preflight 委托）自然兜底，不做激进重试。

**工作量**：PoC 验证 0.5~1 天 + 实装 2~4 天 + 订阅线死按钮恢复/文案 1 天 ≈ **4~6 天**（不含真机回归）。
**前置验证项（PoC，必须先行）**：真机/代理环境抽样 20 张公开单图帖 + 10 条 Reels，统计 embed 页首图直链提取成功率与 video URL 出现率；成功率 <80% 则本档不立项。

### 档位 C：登录态版（用户 cookie 的 yt-dlp 通道复用）

- 技术上最近（订阅线 `fetchInstagramPostIds` 同款基建、`YoutubeDLService` 现成、CookiePreferences 已存在）；
- **不推荐**：落 §3.3 红线第 3 条（条款违约 + 用户账号封禁风险 + cookie 落盘隐私资产）。若未来产品决策必须做，应作为「用户自担风险的显式 opt-in 实验」，与订阅线 IG 现状同等对待——失败静默、不进下载线主链、UI 明示实验性。

---

## 6. 风险评估与建议

| 维度 | 评估 |
|---|---|
| API/页面变化频率 | **高**：embed 页结构与 fbcdn 直链无稳定性承诺；未公开接口 doc_id 2-4 周轮换；oEmbed 2020（收紧）→ 2026-06（放宽）两度反转，政策摇摆记录在案 |
| 维护成本 | 档位 B 属「灰色持续性资产」运营——每次 IG 改版都要热修；云控端点 + 熔断记账可缓释但不消除 |
| 封号/法律风险 | 档位 B（登出+公开+单帖）司法背书最稳（Bright Data 2024-01）但仍窄口径；档位 C 明确违约且转移封号风险给用户 |
| 用户价值 | IG 是 CHANGELOG 里唯一「待后续版本评估」的多平台功能项（PLAN-E-0.1.3.md:10），有真实需求；但档位 B 只覆盖单图/部分视频，能力面窄 |

### 结论：**缓做（分两步走）**

1. **现在（阶段 3/E-0.1.3 之后任一版本）**：做档位 A 收尾——把 IG 占位语义在诊断 UI 与能力清单里正式化（半天级），保持「识别不下载」不变。订阅线 IG yt-dlp 实验通道维持现状（失败静默），不扩权。
2. **下一功能版本候选**：先做档位 B 的 PoC（§5 前置验证项）。**PoC 通过 → 立项 Embed 公开版（仅单图起步，视频待验证面确认后再扩）**；PoC 不通过 → 维持档位 A，IG 长期挂「公开面不可得」，把多平台资源让位给 Bluesky 全量对齐等已定案事项。
3. **不做**：档位 C 登录态版、Stories/私密内容、任何反爬/重签绕过。Graph API 用户授权路线存档为远期候选（需 Meta App Review 与产品形态重构），本阶段不启动。

---

## 7. 与任务书 6.2 能力模型对照表

对齐 `orchestrator/EngineCapability.kt:17-32` 七字段清单：

| 能力项 | 公开内容（匿名，档位 B） | 用户授权内容（Graph API/登录态） | 红线内容 |
|---|---|---|---|
| `platforms`（平台支持） | ✅ 可得：公开账号帖子（p/reel shortcode 已识别） | ✅ 可得：仅用户自己的专业账号 | ❌ 不可得：私密账号/Stories |
| `mediaKinds`（媒体类型） | IMAGE ✅（embed 首图）；VIDEO ⚠️ 待验证（embed 直链不稳定） | ✅（自有媒体 media_url 齐全） | ❌ |
| `requiresAuth`（认证态） | ❌ 不需要（匿名） | ✅ 需要：Graph API=OAuth+App Review；yt-dlp 路线=用户 cookie | — |
| `maxQualityShortEdge`（画质） | ⚠️ embed 首图通常为 CDN 压缩档，**非 orig 原图**（与 X name=orig 口径不等同） | ✅ 可取原图/最高档 | — |
| `supportsMuxing`（音视频合并） | ❌ 不适用（无分轨场景） | ❌ 不适用（IG 不暴露分轨） | — |
| `supportsRangeResumption`（Range 续传） | ✅ 直链是普通 HTTP 资产，理论可续传；单图场景无意义 | ✅ 同左 | — |
| `rateLimitRisk`（限流风险） | **HIGH**（embed 面风控不可控，声明保守档） | Graph API：MEDIUM（~200 次/时/用户 token + hashtag 30 ID/周）；yt-dlp 登录态：HIGH | — |

> 「可得 / 需认证 / 不可得 / 违反条款」四态映射：匿名面=可得（部分待验证）；Graph API 面=需认证（仅专业账号自有内容）；yt-dlp cookie 面=需认证且**违反条款**（登录态抓取落 Meta 条款约束内，Bright Data 判决明确不豁免）；私密/Stories=不可得。

---

## 附：调研来源一览

| 结论 | 来源 | 日期 |
|---|---|---|
| Graph API 仅商户/创作者自有内容；Basic Display 2024-12-04 退役 | Meta 开发者文档（developers.facebook.com/docs/instagram-api）；CreatorCrawl《Instagram Graph API in 2026》；GitHub hermes-socmed ig-data-access 笔记 | 2026-08/11 核验 |
| oEmbed 2026-06-15 起免 token，仅返回 embed HTML，无缩略图字段 | oembedproviders.com Instagram provider 页（2026-11 实测）；Meta 官方 oEmbed 文档 v27.0 | 2026-11 |
| 登出访客登录墙（首图+截断文案+无视频） | picuki.site Instagram Post Viewer 述评 | 2026-11 |
| gallery-dl/instaloader 2023 年中起强制登录；2025 风控再收紧 | gallery-dlp.github.io（pt/instagram.html + troubleshooting）；gallery-dl issue #7292（2025-04）；instaloader.github.io troubleshooting | 2025~2026 |
| 未公开 GraphQL 匿名样例存在但 doc_id 2-4 周轮换、TLS 指纹拦截 | community.qtorque.io（2025-01）；hermes-socmed 笔记（2026-08） | 2025-01/2026-08 |
| Meta v. Bright Data：登出抓公开数据不违 Meta 条款；CAPTCHA≠登录墙；窄口径 | N.D. Cal. 简易判决（2024-01-23）；Bright Data 官方博客；Quinn Emanuel 分析备忘录 | 2024-01 |
| Meta 执法后果阶梯与每日拦截量自述 | thunderbit.com《抓取 Instagram 合法嗎》法律述评 | 2026 |
| Stories/Carousel 在 embed 体系不可嵌入/仅首图 | devs2.org Instagram Embed 述评；upapi.io embed-based API（2026-11-02 更新） | 2026-11 |
| 商业数据商仍以 embed 页为抓取面（该面存在但灰色） | upapi.io Instagram Get Post Info API 文档 | 2026-11-02 |
