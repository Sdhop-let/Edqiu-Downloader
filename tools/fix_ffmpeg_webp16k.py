#!/usr/bin/env python3
"""构建期后处理：把 ffmpeg AAR 的 libffmpeg.zip.so 载荷内 5 个 4KB 对齐的 libwebp 系库
替换为 16KB 对齐版本，使 16KB 内存页设备（Android 15+ 部分机型）可正常加载 ffmpeg。

背景（上游 issue yausername/youtubedl-android#365）：
- youtubedl-android 0.18.1 的 ffmpeg zip 载荷内 usr/lib/{libwebp,libwebpdecoder,libsharpyuv,
  libwebpdemux,libwebpmux}.so 仍是 4KB 页对齐（p_align=0x1000），16KB 页设备上动态链接器
  直接 abort 进程。
- 不能删除：libavcodec.so.61 的 DT_NEEDED 直接依赖 libwebpmux.so / libwebp.so。
- 替换库来源与验证见 tools/webp16k/README.md（SONAME 一致、导出符号面 100% 对等）。

用法：python tools/fix_ffmpeg_webp16k.py <merged_native_libs_out_dir>
     （即 app/build/intermediates/merged_native_libs/<variant>/merge<V>NativeLibs/out）
幂等：载荷内 5 个库已全部 16KB 对齐时 no-op。
"""
import sys
import zipfile
import struct
import shutil
import tempfile
from pathlib import Path

TARGETS = [
    "usr/lib/libwebp.so",
    "usr/lib/libwebpdecoder.so",
    "usr/lib/libsharpyuv.so",
    "usr/lib/libwebpdemux.so",
    "usr/lib/libwebpmux.so",
]
REPLACEMENTS_BASE = Path(__file__).resolve().parent / "webp16k"
MIN_ALIGN = 0x4000


def pt_load_aligns(data: bytes):
    """ELF64 全部 PT_LOAD 段的 p_align；非 ELF 返回 None。"""
    if data[:4] != b"\x7fELF" or data[4] != 2:
        return None
    e_phoff, = struct.unpack_from("<Q", data, 0x20)
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x36)
    aligns = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type, = struct.unpack_from("<I", data, off)
        if p_type == 1:
            p_align, = struct.unpack_from("<Q", data, off + 0x30)
            aligns.append(p_align)
    return aligns


def payload_needs_fix(zf: zipfile.ZipFile):
    """返回 (需要替换的条目列表)。条目不存在于载荷时也列入（缺库异常）。"""
    todo = []
    for name in TARGETS:
        try:
            data = zf.read(name)
        except KeyError:
            todo.append(name)
            continue
        aligns = pt_load_aligns(data)
        if not aligns or any(a < MIN_ALIGN for a in aligns):
            todo.append(name)
    return todo


def fix_payload(zip_path: Path) -> bool:
    # 按 ABI 匹配替换库目录（.../lib/<abi>/libffmpeg.zip.so）；无对应替换库的 ABI
    # （如 -PemulatorAbi=x86_64 模拟器逃生口）跳过不处理，保持原样
    abi = zip_path.parent.name
    repl_dir = REPLACEMENTS_BASE / abi
    if not repl_dir.is_dir():
        print(f"[webp16k] 无 {abi} 替换库，跳过（保持原样）: {zip_path}")
        return False
    with zipfile.ZipFile(zip_path) as zf:
        todo = payload_needs_fix(zf)
        if not todo:
            print(f"[webp16k] OK（已合规，跳过）: {zip_path.name}")
            return False
        # 读出全部条目（顺序、目录条目均保留），替换目标条目
        entries = []
        for info in zf.infolist():
            if info.filename.endswith("/"):
                entries.append((info.filename, b""))
                continue
            data = zf.read(info.filename)
            if info.filename in todo:
                repl = repl_dir / Path(info.filename).name
                if not repl.is_file():
                    raise FileNotFoundError(f"缺少替换库: {repl}")
                new_data = repl.read_bytes()
                new_aligns = pt_load_aligns(new_data)
                if not new_aligns or any(a < MIN_ALIGN for a in new_aligns):
                    raise ValueError(f"替换库不合规 16KB: {repl}")
                print(f"[webp16k] 替换 {info.filename}: {len(data)} -> {len(new_data)} bytes")
                data = new_data
            entries.append((info.filename, data))
    # 原地重写（先写临时文件再替换，避免写一半损坏）
    tmp_fd = tempfile.NamedTemporaryFile(
        delete=False, dir=zip_path.parent, suffix=".tmp"
    )
    tmp_fd.close()
    with zipfile.ZipFile(tmp_fd.name, "w", zipfile.ZIP_DEFLATED) as out:
        for name, data in entries:
            out.writestr(name, data)
    shutil.move(tmp_fd.name, zip_path)
    # 复验：全载荷 16KB 合规
    with zipfile.ZipFile(zip_path) as zf:
        for t in TARGETS:
            aligns = pt_load_aligns(zf.read(t))
            if not aligns or any(a < MIN_ALIGN for a in aligns):
                raise ValueError(f"替换后复验失败: {t} aligns={aligns}")
    print(f"[webp16k] 已修复并复验通过: {zip_path}")
    return True


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    root = Path(sys.argv[1])
    if not root.is_dir():
        # 2026-11-29 硬失败：mergeNativeLibs 前置任务必然产出此目录，不存在=构建异常
        # （曾用"静默跳过"——大写路径 bug 在 CI Linux 上导致修复整体 no-op 而门禁仍 PASS）
        print(f"[webp16k] 目录不存在（构建异常，硬失败）: {root}")
        sys.exit(2)
    payloads = sorted(root.rglob("libffmpeg.zip.so"))
    if not payloads:
        print(f"[webp16k] 目录下无 libffmpeg.zip.so（构建异常，硬失败）: {root}")
        sys.exit(2)
    for p in payloads:
        fix_payload(p)
    sys.exit(0)


if __name__ == "__main__":
    main()
