# webp16k — 16KB 页对齐 libwebp 系替换库（arm64-v8a）

## 用途

youtubedl-android 0.18.1 的 `libffmpeg.zip.so` 载荷内 5 个 libwebp 系库为 4KB 页对齐，
16KB 内存页设备上 ffmpeg 进程会被动态链接器直接 abort（上游 issue
yausername/youtubedl-android#365，截至 2026-11-28 无官方修复 release）。本目录存放
16KB 对齐的替换库，由 `tools/fix_ffmpeg_webp16k.py` 在构建期注入载荷。

## 来源

- 仓库：`github.com/Lizzergas/youtubedl-android`（yausername/youtubedl-android 的 fork，
  issue yausername/youtubedl-android#350 提出的 16KB 适配方案）
- 分支：`arm64-16k-support`
- 提取自：`ffmpeg/src/main/assets/youtubedl-android/arm64-v8a/libffmpeg.zip.so`
  （blob sha `9f20e4d6bc606cc2a7ee33f47cc308eeec1af061`，36,665,942 字节）
- 提取条目：`usr/lib/{libwebp,libwebpdecoder,libsharpyuv,libwebpdemux,libwebpmux}.so`
- 上游 issue #365 描述的构建方式：libwebp 1.6.0 源码 + NDK CMake
  `-Wl,-z,max-page-size=16384` 重链，SONAME 与依赖图保持一致

## 验证记录（2026-11-28，tools 脚本实测）

| 库 | SONAME | p_align | NEEDED | 导出符号 |
|----|--------|---------|--------|----------|
| libwebp.so | libwebp.so | 0x4000 | sharpyuv+libdl+libm+libc（官方为 sharpyuv+libm+libc） | 86=86 对等 |
| libwebpdecoder.so | libwebpdecoder.so | 0x4000 | +libdl | 46=46 对等 |
| libsharpyuv.so | libsharpyuv.so | 0x4000 | +libdl | 7=7 对等 |
| libwebpdemux.so | libwebpdemux.so | 0x4000 | webp+sharpyuv+libdl+libm+libc | 20=20 对等 |
| libwebpmux.so | libwebpmux.so | 0x4000 | webp+sharpyuv+libdl+libm+libc | 27=27 对等 |

- 导出符号面：新库与官方旧库逐一对比，**新增 0、减少 0**（数量与集合完全一致）。
- `libavcodec.so.61.19.101` 的 15 个未定义 WebP 符号（WebPEncode、WebPAnimEncoder* 等）
  全部被新库覆盖；fork 载荷内 libavcodec 与官方 0.18.1 **逐字节一致**（未被改动）。
- fork 载荷全量 112 个 ELF 经 `tools/scan_elf_alignment.py` 扫描全部 16KB 合规。
- 体积代价：5 库合计约 +1.04MB（fork 库未 strip 符号表，功能无影响）。

## 已知限制

- 仅 arm64-v8a 有替换库；`-PemulatorAbi=x86_64` 模拟器构建自动跳过（脚本按 ABI 目录匹配）。
- 替换库含未剥离符号表，如需瘦身可后续用 llvm-strip 处理后更新本目录。
- 上游若发布官方 16KB 修复版（≥0.18.2），应升级依赖并移除本后处理链。
