# 阶段 2 设计：统一下载引擎调度中心（Downloader Orchestrator）

> 设计子任务：任务书第 5 节「统一下载引擎调度中心」。基线 `main @ e650d2c`，审计依据 `docs/audit/FEATURE_MATRIX.md`。
> 本文档与 `com.ed.edqiu.orchestrator` 包内接口骨架（本阶段已落地）逐条对应；波 2 实施代理直接消费。
> 铁律执行情况：所有映射引用真实文件与符号；`DownloadEngineHealth` 复用不重造；零新依赖；本阶段零行为改动。

## 1. 目标与边界

- **目标**：把「某平台 URL 由哪个引擎处理」的规则从 UI 与零散业务代码中抽离，统一由 Orchestrator 调度。验收口径：现有引擎通过同一接口工作、Fake Engine 可自动化回归、引擎切换不重复创建媒体记录。
- **本阶段产出**：设计文档 + 接口/数据类/纯函数骨架 + `EngineSelectionTest`（零行为逻辑、零接线）。
- **波 2 产出**：既有引擎逐个适配上接口、`DownloaderClient` 收薄、Fake Engine 自动化回归。
- **不做**：不改 `DownloadEngineHealth` 的判定逻辑；不改 Bus 模型与两处聚合正则（见 §4）；不实现新平台通道。

## 2. 既有类 → 目标接口映射表

| 既有实现（真实符号） | 目标接口角色 | 复用点（不重造） |
|---|---|---|
| `domain/PostUrlParser.kt:18`（object）+ `PostRef`（:56） | `PlatformResolver.canHandle/resolve`（X resolver 的一部分） | 正则口径原样复用；波 2 适配器把 `PostRef` 产物映射为 `MediaInput`（Tweet→X/postId、BskyPost→BLUESKY/rkey、Instagram→识别不下载） |
| `downloader/InternalMediaDownloader.kt:53` `downloadTweet:67` | `DownloadEngine`（id=`"fxtwitter"`） | 落盘/sidecar/清单/段并行续传全部留在引擎内；`DownloadedFile`（:55）→ `DownloadedArtifact` 逐字段映射 |
| `downloader/InternalMediaDownloader.downloadFile/writeSidecar`（internal 共享原语） | 被各引擎 Adapter 直接调用（不抽象成接口方法） | 「共享原语可复用」是 2026-09-15 P0-1 既有设计（InternalMediaDownloader.kt:50 注释自证），保持 |
| `service/YoutubeDLService.kt:44` `downloadVideo` | `DownloadEngine`（id=`"ytdlp"`） | 进度回调映射 `DownloadSink.onProgress`；进程取消走既有 `cancelDownload:203` |
| `downloader/ThirdPartyApiResolver.kt:26` `resolve:37` + `DownloaderClient.thirdPartyFallback:743` 的落盘段 | `DownloadEngine`（id=`"thirdparty"`） | `isConfigured` 门控（ThirdPartyApiPreferences）→ `preflight Blocked` 表达，不靠注册表裁剪 |
| `downloader/BlueskyPostResolver.kt:31` `resolve:77` | `PlatformResolver`（BLUESKY） | `BskyPostData`→`ResolveResult`；`PostNotFoundException`→`EngineError.PostGone` |
| Bluesky 双路下载（`DownloaderClient.blueskyDownload:306`：图片直下 / 视频 m3u8 交 yt-dlp） | 波 2 建议落为 `BskyDownloadEngine`（id=`"bsky"`= `DownloadEngineHealth.ENGINE_BSKY`），内部对图片调 internal 原语、对视频调 yt-dlp 引擎 | 健康记账已按 `ENGINE_BSKY` 独立口径存在，无需改 |
| `downloader/DownloadEngineHealth.kt:19`（object：熔断/亲和/自救热修） | `EngineHealthSnapshot`（只读快照）+ 适配器 | **唯一健康真源保持不变**；快照只读映射（isEngineAvailable/engineBreakerNote/failedBefore），写路径（record*）仍由引擎 Adapter 在既有调用点执行 |
| `downloader/DownloadLanes.kt:18` | `DownloadLane`（USER/SUBSCRIPTION）枚举 | 双线隔离语义不动；`ResolveOptions.countTowardBreaker` 承接「manual 才记熔断」（DownloaderClient.kt:213） |
| `downloader/VideoSourcePolicy.kt:4`（纯函数 selectBetter） | 不迁包，保持 `internal object`；其「有声源不得回退纯视频」原则体现在 `EngineCapability.supportsMuxing` 选择因子 | 已是纯函数，无需抽象 |
| `downloader/TweetMediaManifest.kt:9` | 引擎内部实现细节，**不进接口** | 「引擎切换不重复创建媒体记录」的落盘幂等由它保证 |
| `data/repository/DownloaderClient.kt:50` `LaunchResult`（Downloaded/Failed(fromSkip)/TweetGone/Cancelled） | `EngineResult`（Completed/Partial/Failed/Cancelled）+ `DownloadSink.onFailed(fromSkip)` | 四分支语义逐一映射（Cancelled=非失败、fromSkip=不烧额度、Partial=部分成功不算成功） |
| 既有异常：`TweetGoneException`（InternalMediaDownloader.kt:31）/ `PartialMediaDownloadException`（:34）/ `HlsBetterSourceException`（:37） | `EngineError.PostGone` / `EngineError.PartialIncomplete` / **不迁移** | `HlsBetterSourceException` 是死路径（2026-11-20 后无抛出点，DownloaderClient.kt:182-185 注释自证）：波 2 保留旧分支代码原样，orchestrator 链不为它建分类 |
| `data/model/DownloadTask.kt` + `DownloadTaskBus` | `OrchestratorState`（并行观测模型）+ `DownloadSink` | Bus 不改；编排层 Sink 实现内转发 Bus 更新，收件箱聚合正则不动 |
| `data/repository/DownloadRepository.TASK_TWEET_ID:27`、`ui/list/InboxDownloadProgress.TASK_ID:11` | `TaskIdScheme`（前缀契约的生成侧） | 解析正则保留在原处，见 §4 |
| `background/DownloadQueueWorker.kt:85`（PENDING 续跑 5 次封顶）+ `DownloadRetryPolicy` | 波 2 由 Orchestrator.enqueue/retry 承接，WorkManager 队列不动 | 退避/烧额度口径由 `DownloadSink.onFailed(fromSkip)` 语义保持 |
| `service/YtdlpEngineUpdater`（LKG + .prev 回滚，阶段 1 哈希门禁） | `EngineError.IntegrityFailed` 的来源之一 | 门禁逻辑不动 |

## 3. 接口定义总览（与代码一致的最终形态）

`app/src/main/java/com/ed/edqiu/orchestrator/`（17 文件，全部为接口/数据类/纯函数/object 常量）：

| 文件 | 内容 |
|---|---|
| `Platform.kt` | `Platform`（X/BLUESKY/INSTAGRAM/UNKNOWN）、`MediaKind`、`DownloadLane`、`RateLimitRisk` |
| `EngineCapability.kt` | 静态能力快照：platforms/mediaKinds/requiresAuth/maxQualityShortEdge/supportsMuxing/supportsRangeResumption/rateLimitRisk |
| `MediaInput.kt` | rawUrl/platform/postId/normalizedUrl/expectedMediaKinds |
| `ResolveOptions.kt` | lane/proxyUrl/countTowardBreaker/resolveTimeoutMs + `ResolvedMedia` + `ResolveResult` |
| `MatchResult.kt` | resolverId/platform/confidence（EXACT/PROBABLE）/postId |
| `DownloadRequest.kt` | requestId（幂等键）/input/options/resolved（预解析跳过）/preferredEngineId/disabledEngineIds |
| `DownloadSink.kt` | 引擎→编排层单向回调：onPhase/onProgress/onCompleted/onFailed(fromSkip)/onCancelled |
| `EnginePreflight.kt` | Ready/Skip(熔断/亲和)/Blocked(未配置/认证缺失/能力不符)；Skip≠失败 |
| `EngineResult.kt` | `DownloadedArtifact` + Completed/Partial/Failed/Cancelled |
| `EngineError.kt` | 封闭错误分类（PostGone/PartialIncomplete/Cancelled/AuthFailed/RateLimited/Timeout/Network/NoMedia/IntegrityFailed/EngineCrash/Unknown），retriable 内建；映射表见文件 KDoc |
| `PlatformResolver.kt` | `interface canHandle/resolve` |
| `DownloadEngine.kt` | `interface id/capabilities/preflight/download/cancel`；id 必须 = `DownloadEngineHealth.ENGINE_*` 常量值 |
| `DownloadOrchestrator.kt` | `interface enqueue/pause/resume/cancel/retry` + `observeAll(): StateFlow<Map<String, OrchestratorState>>` + `observeTask` |
| `EngineHealthSnapshot.kt` | available/consecutiveFailures/breakerNote/recentSuccessRate(可 null)/lastError/recentFailedPostIds |
| `EngineSelection.kt` | **纯函数** `selectEngine(input, candidates, preferredEngineId, disabledEngineIds)` → `Selected(engineId, reasons)` / `NoEngineAvailable(reasons)` |
| `TaskIdScheme.kt` | 前缀常量 + 生成函数（internal/ytdlp/thirdParty/bgimg/pending），见 §4 |
| `OrchestratorState.kt` | `TaskPhase`（PENDING/RESOLVING/SELECTING/DOWNLOADING/COMPLETED/FAILED/CANCELLED/PAUSED/RETRY_WAITING）+ `DegradationEvent` + `OrchestratorState`（taskId/currentEngineId/retryCount/degradationHistory/selectionReasons…，对齐任务书 5.5） |

### 3.1 EngineSelection 选择策略（核心决策，可解释）

因子优先级（实现于 `EngineSelection.kt`，纯函数、输入相同输出相同）：

1. **用户禁用**：一票排除（禁用优先于指定）；
2. **能力匹配**（硬过滤）：平台 ∈ platforms，且 `expectedMediaKinds ⊆ mediaKinds`（空集=解析前未知，只做平台匹配）；
3. **认证有效性**：requiresAuth 且 authValid=false → 排除（null=未知按可用）；
4. **健康度**：熔断 available=false → 排除；24h 亲和（recentFailedPostIds 含 postId）→ 排除；剩余按 recentSuccessRate（降序，null=0.5 中性）→ consecutiveFailures（升序）；
5. **用户指定**：通过 1-4 的 preferredEngineId 直接当选；
6. **画质/合并**：maxQualityShortEdge 降序 → supportsMuxing 降序（对应 VideoSourcePolicy「有声源不得回退纯视频」）；
7. **Range 断点续传**支持者优先；
8. **限流风险**低者优先；终序 engineId 字典序保证确定性。

输出 `reasons` 为逐因子人类可读文案（"用户指定引擎 X"、"引擎熔断中（连续失败 3 次，冷却 10 分钟）"、"近期成功率优先（95%）"…），供 `OrchestratorState.selectionReasons` 与诊断 UI 展示。全候选被排除时返回 `NoEngineAvailable`（逐候选排除理由），编排层按 **fromSkip=true** 收尾（跳过≠真失败，DownloaderClient.kt:290 口径）。

注意两点现状语义的保留：
- **`fromSkip` 不烧额度**：三层全被跳过时 `LaunchResult.Failed(message, fromSkip=true)`（DownloaderClient.kt:290）→ 编排层 `DownloadSink.onFailed(error, fromSkip=true)`；
- **熔断/亲和写路径不换手**：`recordEngineSuccess/Failure`、`markTweetFailed/Success` 仍由引擎 Adapter 在执行点调用（快照只读），避免 `DownloadEngineHealth` 双写漂移。

## 4. 任务 ID 前缀收敛兼容策略

现状（审计风险 2）：前缀语义散落数据层，与两处聚合正则隐式耦合：

| 前缀 | 生成点 | 下载中心聚合 `DownloadRepository.TASK_TWEET_ID:27` | 收件箱聚合 `InboxDownloadProgress.TASK_ID:11` |
|---|---|---|---|
| `xinvox_{postId}_{n}` | InternalMediaDownloader（taskPrefix 默认 `xinvox`，:78；Bsky 图片同型 :400） | 含，postId 要求纯数字 | 含，postId 允许字母数字（rkey） |
| `ytdlp_{postId}` | DownloaderClient.kt:549 | 含 | 含 |
| `tpapi_{postId}_{n}` | DownloaderClient.kt:785 | 含 | 含 |
| `bgimg_{postId}_{n}` | 补拉图片（DownloaderClient.kt:694 taskPrefix="bgimg"） | 含 | **不含**（刻意） |
| `pending_{postId}` | 占位（DownloaderClient.kt:108/331） | 含 | 含 |

收敛规则（已写入 `TaskIdScheme.kt` KDoc，波 2 执行）：

1. orchestrator 生成的 taskId 一律经 `TaskIdScheme`，禁止裸字符串拼接；
2. 两处正则**本阶段与波 2 前期一律不动**——`TaskIdScheme` 只做生成侧收敛，不做解析侧接管，杜绝双正则漂移；解析职责（`tweetIdOf`）待波 2 末期评估是否随诊断 UI 一并迁移；
3. 新增前缀（如未来 IG 通道）必须同步更新 `DownloadRepository.TASK_TWEET_ID`、`InboxDownloadProgress.TASK_ID` 及 `InboxDownloadProgressTest`，否则视为契约破坏；
4. **DB 历史数据不受影响**：`saved_links`/`download_history` 以文件名+sidecar 关联（DirectoryScanner.kt:33 正则提 tweetId），不含 taskId；Bus 任务是内存态，进程重启即清。两库（xinvox.db v12 / twitter_downloader.db v17）无需迁移。

## 5. 波 2 迁移路径（可验收小步）

每步独立可编译、可验收、可单独回滚（回滚 = revert 该步 commit，无跨步耦合）。

| # | 步骤 | 文件清单 | 行为影响 | 回滚方式 |
|---|---|---|---|---|
| 1 | 接入点就绪：`EngineHealthSnapshot` 适配器 + 单测（object → 快照只读映射） | 新增 `orchestrator/adapters/EngineHealthSnapshotAdapter.kt` + 测试 | 无（纯只读映射，无人调用） | 删文件 |
| 2 | X 平台 resolver 适配（PostUrlParser + FXTwitter 解析段包为 `PlatformResolver`） | 新增 adapter；`MediaInput`/`MatchResult`/`ResolveResult` 映射测试 | 无（DownloaderClient 仍走旧分派） | 删文件 |
| 3 | 引擎一 fxtwitter 适配为 `DownloadEngine`（内部原样调 `InternalMediaDownloader.downloadTweet`；健康写路径留在 Adapter） | 新增 `FxtwitterEngine`；Fake 单测 | 无——DownloaderClient 未切换 | 删文件 |
| 4 | 引擎二 ytdlp 适配（`YoutubeDLService.downloadVideo` + 产物规约化/sidecar 段整体入 Adapter） | 新增 `YtdlpEngine` | 无 | 删文件 |
| 5 | 引擎三 thirdparty 适配 + Bluesky 通道适配（bsky 双路落一个 Engine，健康记账 id=`ENGINE_BSKY`） | 新增 `ThirdPartyEngine`、`BskyDownloadEngine` | 无 | 删文件 |
| 6 | **切换点**：`DefaultDownloadOrchestrator` 落地（EngineSelection 驱动降级链），`DownloaderClient.launch` 改为薄门面调用 orchestrator，`LaunchResult` 由编排结果映射；HlsBetterSource 死路径分支原样保留在旧代码不迁移 | 改 `DownloaderClient.kt`（唯一改既有文件的一步）；新增 `DefaultDownloadOrchestrator.kt` | 降级顺序不变（fxtwitter→ytdlp→thirdparty；bsky 独立）；错误文案聚合格式可能微调（需回归收件箱失败文案） | revert 后恢复旧 launchEngines（本步与前 5 步完全解耦：前 5 步只增不改） |
| 7 | 诊断 UI 状态流 + Fake Engine 回归测试接入 CI 口径 | 新增诊断消费页/VM；`FakeDownloadEngine` 测试件 | 无下载行为变化 | 删文件 |

验收锚点：步骤 6 完成 = 「现有引擎通过同一接口工作」；步骤 7 完成 = 「Fake Engine 可自动化回归」；步骤 3-5 的 Adapter 单测覆盖「引擎切换不重复创建媒体记录」（同一 requestId 复用 taskId、`TweetMediaManifest.begin` 键校验语义）。

## 6. 风险清单

| # | 风险 | 缓解 |
|---|---|---|
| 1 | 引擎切换重复创建媒体记录（Bus 任务/落盘重复） | requestId 幂等键 + TaskIdScheme 序号复用 + TweetMediaManifest 键校验（TweetMediaManifest.kt:12 begin/record 既有防御）；Fake 回归用例 F8 |
| 2 | 两处聚合正则与新 taskId 脱钩（收件箱 99% 卡住类事故，DownloaderClient.kt:666 先例） | §4 规则 2/3：正则不动 + 新前缀强制同步两处正则与测试 |
| 3 | DownloadEngineHealth 双写漂移（快照读 vs Adapter 写不一致） | 快照只读映射，写路径调用点照旧；`EngineHealthSnapshot.recentSuccessRate` 初期恒 null（无统计源），排序因子自动退化，不伪造数据 |
| 4 | Cancelled/TweetGone/Partial 语义在映射中丢失（2026-11-21 审计修复的回归） | EngineError 封闭分类 + retriable 内建；EngineResult KDoc 逐条引用原修复口径；Fake 回归 F2/F4/F6 |
| 5 | fromSkip 误判（全跳过烧重试额度→断网死锁回归，DownloaderClient.kt:142-151 修复） | preflight Skip/Blocked 均不算执行；编排层全被挡 ⇒ onFailed(fromSkip=true)；Fake 回归 F7 |
| 6 | HlsBetterSource 死路径分支被误删/误激活 | 步骤 6 不迁移该分支；旧代码原样保留 |
| 7 | `PostRef.Instagram` 占位语义变化（识别不下载） | canHandle=EXACT 但无引擎候选 → NoEngineAvailable（文案可再议，行为不变） |
| 8 | 自救热修（self-heal，每进程一次）在编排层重复触发或永不触发 | 波 2 步骤 6 把 `shouldAttemptSelfHeal()` 调用点收敛进 DefaultDownloadOrchestrator 单处；16KB 页设备跳过条件保留（DownloaderClient.kt:277-287） |

## 7. Fake Engine 回归场景清单（波 2 步骤 7 消费）

Fake Engine = 实现 `DownloadEngine` 的测试件（可编程 preflight/download/cancel 与结果），经由 `DefaultDownloadOrchestrator` 跑全链：

| # | 场景 | 断言 |
|---|---|---|
| F1 | 单引擎成功 | Completed；artifacts 与 postId/mediaIndex 正确；phase 走 PENDING→RESOLVING→SELECTING→DOWNLOADING→COMPLETED |
| F2 | 引擎超时（Timeout，retriable） | 降级到下一引擎；DegradationEvent 记录；retryCount 按 DownloadRetryPolicy 推进 |
| F3 | 引擎限流（RateLimited） | 换引擎优先于等待重试；下一轮选择时限流风险高的排后 |
| F4 | 认证失败（AuthFailed） | 记亲和不记熔断（订阅线）；用户线熔断计数 +1；文案区分「认证态失效」 |
| F5 | 资源不存在（PostGone） | 链立即终止不回退；不计熔断；终态=TweetGone 等价（saved_links DELETED 口径） |
| F6 | 引擎崩溃（EngineCrash）/ PartialIncomplete | Partial 保持失败交重试补齐，不置 COMPLETED（部分成功≠整单成功） |
| F7 | 全引擎被熔断/亲和/未配置挡住 | onFailed(fromSkip=true)；attemptCount 不烧；熔断冷却文案透出 |
| F8 | 中途换引擎续传 | 同一 requestId/taskId 不重建记录；已落盘 artifact 不重下（Manifest 键校验生效） |
| F9 | 用户取消（Cancelled） | 链终止；不烧额度、不记熔断/亲和；Bus 任务 CANCELLED |
| F10 | 用户禁用+指定组合 | 禁用优先于指定（EngineSelectionTest 已覆盖策略层，F10 验证编排层透传） |

## 8. 本阶段单测

`app/src/test/java/com/ed/edqiu/orchestrator/EngineSelectionTest.kt`：23 用例（JUnit4，风格对齐 `PostUrlParserTest`，样本虚构，零外部依赖）。覆盖：能力硬过滤优先、平台/媒体类型排除、未知媒体类型只查平台、用户禁用（含禁用压指定）、熔断/亲和排除、成功率/连败排序、认证失效排除与未知放行、画质/合并/Range/限流逐因子决胜、逐候选排除理由完整性、空候选失败语义、纯函数确定性、理由文案生成。
