#!/usr/bin/env python3
"""ELF 16KB 内存页对齐扫描门禁。

检查给定文件（APK / ZIP / .so / 任意容器）内全部 ELF 的 PT_LOAD p_align 是否
≥ 0x4000（16KB），并对 zip 容器内嵌套的 zip 载荷（如 youtubedl-android 的
libffmpeg.zip.so / libpython.zip.so）递归扫描。任一不合规即退出码 1（fail build）。

用法：
  python tools/scan_elf_alignment.py <file> [file...]
  python tools/scan_elf_alignment.py --min-align 0x4000 app/build/outputs/apk/release/app-release.apk
"""
import io
import sys
import zipfile
import struct
from pathlib import Path

MIN_ALIGN = 0x4000
ELF_MAGIC = b"\x7fELF"
ZIP_MAGIC = b"PK\x03\x04"


def pt_load_aligns(data: bytes):
    """ELF 全部 PT_LOAD 段的 p_align；非 ELF 返回 None。支持 ELF64（小端）。"""
    if data[:4] != ELF_MAGIC:
        return None
    if data[4] == 1:  # ELF32
        e_phoff, = struct.unpack_from("<I", data, 0x1C)
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x2A)
        unpack_sz, unpack_off = "<I", 4
    elif data[4] == 2:  # ELF64
        e_phoff, = struct.unpack_from("<Q", data, 0x20)
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 0x36)
        unpack_sz, unpack_off = "<Q", 8
    else:
        return None
    aligns = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        if off + 4 > len(data):
            return None
        p_type, = struct.unpack_from("<I", data, off)
        if p_type == 1:  # PT_LOAD
            p_align, = struct.unpack_from("<" + "Q", data, off + 0x30)
            aligns.append(p_align)
    return aligns


class Scanner:
    def __init__(self, min_align=MIN_ALIGN):
        self.min_align = min_align
        self.scanned = 0      # ELF 总数
        self.violations = []  # (path, aligns)

    def scan(self, data: bytes, path: str, depth: int = 0):
        if depth > 4:
            return
        if data[:4] == ZIP_MAGIC:
            self._scan_zip(data, path, depth)
        elif data[:4] == ELF_MAGIC:
            self.scanned += 1
            aligns = pt_load_aligns(data)
            if not aligns or any(a < self.min_align for a in aligns):
                self.violations.append((path, aligns))

    def _scan_zip(self, data: bytes, path: str, depth: int):
        try:
            zf = zipfile.ZipFile(io.BytesIO(data))
        except zipfile.BadZipFile:
            self.violations.append((path, "BAD_ZIP"))
            return
        for info in zf.infolist():
            if info.filename.endswith("/"):
                continue
            if info.file_size > 512 * 1024 * 1024:
                continue
            try:
                inner = zf.read(info.filename)
            except (zipfile.BadZipFile, RuntimeError, OSError):
                continue
            self.scan(inner, f"{path}!/{info.filename}", depth + 1)


def main():
    args = sys.argv[1:]
    min_align = MIN_ALIGN
    if args and args[0] == "--min-align":
        min_align = int(args[1], 0)
        args = args[2:]
    if not args:
        print(__doc__)
        sys.exit(2)
    total_violations = []
    total_scanned = 0
    for f in args:
        p = Path(f)
        if not p.is_file():
            print(f"[elf-scan] 文件不存在: {p}")
            sys.exit(2)
        s = Scanner(min_align)
        s.scan(p.read_bytes(), str(p))
        total_scanned += s.scanned
        total_violations.extend(s.violations)
        status = "PASS" if not s.violations else "FAIL"
        print(f"[elf-scan] {status} {p}  ELF={s.scanned}  违规={len(s.violations)}")
    if total_violations:
        print(f"[elf-scan] FAIL: 发现 {len(total_violations)} 个 ELF 16KB 对齐不合规（阈值 {hex(min_align)}）:")
        for path, aligns in total_violations:
            a = aligns if isinstance(aligns, str) else [hex(x) for x in aligns]
            print(f"[elf-scan]   {path}  p_align={a}")
        sys.exit(1)
    print(f"[elf-scan] PASS: 共扫描 {total_scanned} 个 ELF，全部 p_align >= {hex(min_align)}")
    sys.exit(0)


if __name__ == "__main__":
    main()
