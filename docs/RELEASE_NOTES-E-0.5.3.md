# E-0.5.3 发布说明

**正式版本**：E-0.5.3（versionCode 108）｜**发布日期**：2026-12-10｜**升级基线**：E-0.5.1 / versionCode 106

> 本版本聚焦液态玻璃质感与动效：玻璃减厚减白让壁纸/背景色域透出，全局面果冻动效，LiquidTabBar 折射镜片重构，以及玻璃亮度锚定 + 文字随壁纸自适应。

## 液态玻璃质感

- **减厚减白**：GlassSurface 白衬底 +0.12→+0.06、tint 0.34→0.28、表面光 0.7→0.55、磨砂 8+28f→8+12f；MediaGlass 深底 60%→50%；CapsuleFeedback 深底 92%→60%、投影 14→10dp。壁纸与背景色域透出更充分。
- **LiquidTabBar 折射镜片**：底栏从透明外壳 + 选中胶囊，重构为半透明折射玻璃壳 + 选中项独立镜片（backdrop 真折射，lens 14→22dp），选中态为独立折射镜片而非实底高亮。
- **玻璃亮度锚定**：壁纸降采样采样亮度（Rec.709），亮壁纸下自动增强磨砂（最高 1.28 倍）压柔壁纸，解决亮壁纸上卡片泛白。
- **文字随壁纸自适应**：新增 `WallpaperLuminance`，按玻璃有效底色估算把 onSurface/onSurfaceVariant 往黑/白 lerp（幅度 ≤15%），换壁纸后小字对比度保持可读。

## 果冻动效

- Pressable 统一 `jellyPressScale`（scaleX 横向鼓起 / scaleY 纵向压缩），替换原统一 0.97 缩放。
- CapsuleFeedback 入场 0.85→0.82 果冻回弹，并接入 reduceMotion。
- DynamicSwitch 重写：自实现玻璃轨道 + 弹性滑块（spring dampingRatio=0.55/stiffness=400）+ ☾/✦ 图标切换 + 外圈辉光，兑现既有注释承诺并清除死代码。

## 修复

- 修复 LiquidTabBar 在 highlight+shadow 同时关闭时 backdrop 渲染空层导致的底栏整体消失回归。

## 页面层适配

- 设置页更新日志滚动框、下载方式行（国内镜像/GitHub 直连）、作者页返回键、播放器「…」菜单与复制帖 ID，统一接入 GlassSurface + pressableNoRipple。

## 移除

- 移除 FCM 作者云控实时推送（Firebase Messaging 客户端、`AuthorCloudControlPush`/`AuthorCloudControlMessagingService`、OIDC 推送工作流与 Firebase 依赖）。云控恢复为纯 HTTPS 轮询兜底（启动/回前台 + 前台 2 分钟轮询 + 手动刷新），行为等同 E-0.5.1；发版不再依赖 Firebase/GCP Variables。

## 验证

- compileDebugKotlin + kspDebugKotlin 通过；assembleRelease + R8 + ELF 对齐扫描通过。
- 真机 PLK110（arm64 / ColorOS 17 / Android 17）验证：底栏/玻璃渲染正常、文字可读性达标、无崩溃。

完整历史见 [CHANGELOG.md](CHANGELOG.md)。
