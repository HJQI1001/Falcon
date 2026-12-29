#!/usr/bin/env python3
# Falcon Phase 6 (M6-0): 离线完整 Android GSI 镜像解包、APEX 扁平化与环境合成工具。
# 仅在开发机离线执行，调用宿主已安装的 debugfs 提取 ext4；绝不打包进 APK 或链接进 native。
# SPDX-License-Identifier: GPLv3

from __future__ import annotations

import argparse
import json
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import xml.sax.saxutils as xml_esc
import zipfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

# Android Sparse 镜像常量
SPARSE_MAGIC = 0xED26FF3A
SPARSE_RAW = 0xCAC1
SPARSE_FILL = 0xCAC2
SPARSE_DONT_CARE = 0xCAC3
SPARSE_CRC32 = 0xCAC4

# EXT4 / EROFS 魔数
EXT4_SUPER_OFFSET = 1080
EXT4_MAGIC = 0xEF53
EROFS_MAGIC_OFFSET = 1024
EROFS_MAGIC = b"\xe2\xe1\xf5\xe0"

# Classpath 枚举值（ExportedClasspathsJars.Jar.classpath）
CP_BOOT = 1
CP_SYSTEMSERVER = 2
CP_DEX2OAT_BOOT = 3
CP_STANDALONE_SYSTEMSERVER = 4

# APEX 扫描目录与对应 partition 标签
APEX_PARTITIONS: List[Tuple[str, str]] = [
    ("system/apex", "SYSTEM"),
    ("system/system_ext/apex", "SYSTEM_EXT"),
    ("system/product/apex", "PRODUCT"),
    ("vendor/apex", "VENDOR"),
]


def find_debugfs(explicit: Optional[str]) -> str:
    """探测宿主可用的 debugfs 工具路径。"""
    candidates = []
    if explicit:
        candidates.append(explicit)
    candidates.extend([
        "/opt/homebrew/opt/e2fsprogs/sbin/debugfs",
        "/usr/local/opt/e2fsprogs/sbin/debugfs",
    ])
    which = shutil.which("debugfs")
    if which:
        candidates.append(which)
    for c in candidates:
        if c and os.path.isfile(c) and os.access(c, os.X_OK):
            return c
    raise FileNotFoundError("未找到可用的 debugfs（请通过 --debugfs 指定或安装 e2fsprogs）")


def detect_img_format(img_path: Path) -> str:
    """识别镜像格式：sparse / ext4 / erofs / unknown。"""
    with img_path.open("rb") as f:
        head = f.read(1200)
    if len(head) >= 4 and struct.unpack_from("<I", head, 0)[0] == SPARSE_MAGIC:
        return "sparse"
    if len(head) >= EXT4_SUPER_OFFSET + 2 and struct.unpack_from("<H", head, EXT4_SUPER_OFFSET)[0] == EXT4_MAGIC:
        return "ext4"
    if len(head) >= EROFS_MAGIC_OFFSET + 4 and head[EROFS_MAGIC_OFFSET:EROFS_MAGIC_OFFSET + 4] == EROFS_MAGIC:
        return "erofs"
    return "unknown"


def expand_sparse_image(src: Path, dst: Path) -> None:
    """纯 Python 流式展开 Android Sparse 镜像为 RAW 镜像。"""
    with src.open("rb") as fin, dst.open("wb") as fout:
        hdr = fin.read(28)
        if len(hdr) < 28:
            raise ValueError(f"sparse 头部截断: {src}")
        magic, _maj, _min, fhdr_sz, chdr_sz, blk_sz, total_blks, total_chunks, _crc = struct.unpack(
            "<IHHHHIIII", hdr
        )
        if magic != SPARSE_MAGIC:
            raise ValueError(f"非法 sparse 魔数: {hex(magic)}")
        if fhdr_sz > 28:
            fin.seek(fhdr_sz - 28, os.SEEK_CUR)
        out_total = total_blks * blk_sz
        fout.truncate(out_total)
        cur_pos = 0
        zero_buf = b"\x00" * (1 << 20)
        for _ in range(total_chunks):
            ch = fin.read(12)
            if len(ch) < 12:
                raise ValueError("sparse chunk 头部截断")
            ctype, _res, c_blks, c_total_sz = struct.unpack("<HHII", ch)
            if chdr_sz > 12:
                fin.seek(chdr_sz - 12, os.SEEK_CUR)
            payload_sz = c_total_sz - chdr_sz
            out_sz = c_blks * blk_sz
            if ctype == SPARSE_RAW:
                if payload_sz != out_sz:
                    raise ValueError(f"RAW chunk 尺寸不匹配: {payload_sz} != {out_sz}")
                fout.seek(cur_pos)
                rem = payload_sz
                while rem > 0:
                    chunk = fin.read(min(rem, 1 << 20))
                    if not chunk:
                        raise ValueError("RAW chunk 数据截断")
                    fout.write(chunk)
                    rem -= len(chunk)
            elif ctype == SPARSE_FILL:
                if payload_sz != 4:
                    raise ValueError(f"FILL chunk 尺寸非法: {payload_sz}")
                pat = fin.read(4)
                if pat == b"\x00\x00\x00\x00":
                    pass
                else:
                    fout.seek(cur_pos)
                    rep = pat * (max(1, blk_sz // 4))
                    rem = out_sz
                    while rem > 0:
                        w = rep if rem >= len(rep) else rep[:rem]
                        fout.write(w)
                        rem -= len(w)
            elif ctype == SPARSE_DONT_CARE:
                if payload_sz > 0:
                    fin.seek(payload_sz, os.SEEK_CUR)
                if out_sz > 0 and cur_pos + out_sz > out_total:
                    _ = zero_buf
            elif ctype == SPARSE_CRC32:
                if payload_sz > 0:
                    fin.seek(payload_sz, os.SEEK_CUR)
                out_sz = 0
            else:
                raise ValueError(f"未知 sparse chunk 类型: {hex(ctype)}")
            cur_pos += out_sz


def dump_ext4(debugfs: str, img_path: Path, out_dir: Path) -> None:
    """使用宿主 debugfs 提取 ext4 全目录树。"""
    out_dir.mkdir(parents=True, exist_ok=True)
    proc = subprocess.run(
        [debugfs, "-R", f"rdump / {out_dir}", str(img_path)],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"debugfs 提取失败 (rc={proc.returncode}): {img_path}\n{proc.stdout[-800:]}")


def remove_appledouble(root: Path) -> int:
    """递归删除 macOS 生成的 ._* AppleDouble 文件。"""
    removed = 0
    for dp, dns, fns in os.walk(root):
        for fn in list(fns):
            if fn.startswith("._"):
                try:
                    (Path(dp) / fn).unlink()
                    removed += 1
                except OSError:
                    pass
        for dn in list(dns):
            if dn.startswith("._"):
                try:
                    shutil.rmtree(Path(dp) / dn)
                    dns.remove(dn)
                    removed += 1
                except OSError:
                    pass
    return removed


def _read_varint(data: bytes, pos: int) -> Tuple[int, int]:
    val = 0
    shift = 0
    while pos < len(data):
        b = data[pos]
        pos += 1
        val |= (b & 0x7F) << shift
        if not (b & 0x80):
            return val, pos
        shift += 7
    raise ValueError("protobuf varint 截断")


def parse_pb_fields(data: bytes) -> List[Tuple[int, int, object]]:
    """最小无依赖 protobuf wire 解码器（仅处理 varint / length-delimited / fixed32 / fixed64）。"""
    i = 0
    out: List[Tuple[int, int, object]] = []
    n = len(data)
    while i < n:
        tag, i = _read_varint(data, i)
        fnum = tag >> 3
        wt = tag & 7
        if fnum == 0:
            break
        if wt == 0:
            val, i = _read_varint(data, i)
            out.append((fnum, wt, val))
        elif wt == 2:
            ln, i = _read_varint(data, i)
            if i + ln > n:
                break
            out.append((fnum, wt, data[i:i + ln]))
            i += ln
        elif wt == 5:
            if i + 4 > n:
                break
            out.append((fnum, wt, data[i:i + 4]))
            i += 4
        elif wt == 1:
            if i + 8 > n:
                break
            out.append((fnum, wt, data[i:i + 8]))
            i += 8
        else:
            break
    return out


def parse_apex_manifest(zf: zipfile.ZipFile, fallback_name: str) -> Tuple[str, int, bool]:
    """解析 apex_manifest.pb 或 apex_manifest.json，返回 (name, version_code, provide_shared_libs)。"""
    names = set(zf.namelist())
    mod_name = fallback_name
    version_code = 0
    provide_shared = False
    if "apex_manifest.pb" in names:
        fields = parse_pb_fields(zf.read("apex_manifest.pb"))
        for fnum, wt, val in fields:
            if fnum == 1 and wt == 2:
                mod_name = bytes(val).decode("utf-8", "ignore") or mod_name
            elif fnum == 2 and wt == 0:
                version_code = int(val)
            elif fnum == 13 and wt == 0:
                provide_shared = bool(val)
        return mod_name, version_code, provide_shared
    if "apex_manifest.json" in names:
        try:
            mj = json.loads(zf.read("apex_manifest.json").decode("utf-8"))
            mod_name = str(mj.get("name") or mod_name)
            version_code = int(mj.get("version") or 0)
            provide_shared = bool(mj.get("provideSharedApexLibs", False))
        except Exception:
            pass
    return mod_name, version_code, provide_shared


def extract_single_apex(
    debugfs: str,
    apex_path: Path,
    apex_dst: Path,
    work_dir: Path,
    include_virt: bool,
) -> Tuple[str, str, int, bool]:
    """解包单个 .apex/.capex 到 /apex/<moduleName>/。"""
    fallback = apex_path.name
    for suf in (".capex", ".apex"):
        if fallback.endswith(suf):
            fallback = fallback[: -len(suf)]
            break
    if not include_virt and fallback == "com.android.virt":
        return fallback, "skipped_virt", 0, False

    with zipfile.ZipFile(apex_path, "r") as zf:
        names = set(zf.namelist())
        if "original_apex" in names:
            inner = work_dir / f"{fallback}.apex"
            with zf.open("original_apex") as src, inner.open("wb") as dst:
                shutil.copyfileobj(src, dst)
            return extract_single_apex(debugfs, inner, apex_dst, work_dir, include_virt)

        mod_name, version_code, provide_shared = parse_apex_manifest(zf, fallback)
        if not include_virt and mod_name == "com.android.virt":
            return mod_name, "skipped_virt", version_code, provide_shared
        if "apex_payload.img" not in names:
            return mod_name, "no_payload", version_code, provide_shared

        payload = work_dir / f"{mod_name}.payload.img"
        with zf.open("apex_payload.img") as src, payload.open("wb") as dst:
            shutil.copyfileobj(src, dst)
        fmt = detect_img_format(payload)
        dst_dir = apex_dst / mod_name
        if dst_dir.exists():
            shutil.rmtree(dst_dir)
        if fmt == "ext4":
            dump_ext4(debugfs, payload, dst_dir)
            for mf in ("apex_manifest.pb", "apex_manifest.json"):
                if mf in names and not (dst_dir / mf).exists():
                    (dst_dir / mf).write_bytes(zf.read(mf))
            return mod_name, "ok", version_code, provide_shared
        return mod_name, f"unsupported({fmt})", version_code, provide_shared


def write_apex_info_list(apex_dst: Path, entries: List[Dict[str, object]]) -> Path:
    """按 AOSP apexd 格式生成 /apex/apex-info-list.xml 供 linkerconfig 读取。"""
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<apex-info-list>"]
    for e in sorted(entries, key=lambda x: str(x["name"])):
        name = xml_esc.quoteattr(str(e["name"]))
        mod_path = xml_esc.quoteattr(f"/apex/{e['name']}")
        pre_path = xml_esc.quoteattr(str(e["preinstalled"]))
        ver = xml_esc.quoteattr(str(e["version"]))
        shared = "true" if e["shared"] else "false"
        part = xml_esc.quoteattr(str(e["partition"]))
        lines.append(
            f'    <apex-info moduleName={name} modulePath={mod_path} '
            f'preinstalledModulePath={pre_path} versionCode={ver} versionName="" '
            f'isFactory="true" isActive="true" lastUpdateMillis="0" '
            f'provideSharedApexLibs={xml_esc.quoteattr(shared)} partition={part} />'
        )
    lines.append("</apex-info-list>")
    out_xml = apex_dst / "apex-info-list.xml"
    out_xml.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return out_xml


def detect_sdk(root: Path, explicit: Optional[int]) -> int:
    """从 system/build.prop 读取 ro.build.version.sdk，缺省 37。"""
    if explicit is not None:
        return explicit
    bp = root / "system" / "build.prop"
    if bp.is_file():
        for line in bp.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("ro.build.version.sdk="):
                val = line.split("=", 1)[1].strip()
                if val.isdigit():
                    return int(val)
    return 37


def _sdk_match(raw: str, sdk: int) -> Optional[int]:
    s = raw.strip()
    if s.isdigit():
        return int(s)
    return None


def _bcp_tier(jar_path: str) -> int:
    """按 AOSP BOOTCLASSPATH 分层优先级稳定排序（保留 .pb 内部原有依赖顺序）。"""
    if jar_path.startswith("/apex/com.android.art/"):
        return 0
    if jar_path.startswith("/apex/com.android.i18n/"):
        return 1
    if jar_path.startswith("/system/framework/"):
        return 2
    if jar_path.startswith("/system_ext/framework/"):
        return 3
    return 4


def generate_boot_env(root: Path, sdk: int) -> Tuple[Path, Dict[str, int]]:
    """解析 */etc/classpaths/*.pb 并生成 /system/etc/flc_boot_env.sh。"""
    pb_files: List[Path] = []
    for base in (root / "system" / "etc" / "classpaths", root / "system" / "system_ext" / "etc" / "classpaths"):
        if base.is_dir():
            pb_files.extend(sorted(p for p in base.iterdir() if p.is_file() and p.suffix == ".pb"))
    apex_root = root / "apex"
    if apex_root.is_dir():
        for ad in sorted(apex_root.iterdir()):
            cd = ad / "etc" / "classpaths"
            if cd.is_dir():
                pb_files.extend(sorted(p for p in cd.iterdir() if p.is_file() and p.suffix == ".pb"))

    buckets: Dict[int, List[str]] = {
        CP_BOOT: [],
        CP_DEX2OAT_BOOT: [],
        CP_SYSTEMSERVER: [],
        CP_STANDALONE_SYSTEMSERVER: [],
    }
    seen: Dict[int, set] = {k: set() for k in buckets}

    for pf in pb_files:
        for fnum, wt, sub in parse_pb_fields(pf.read_bytes()):
            if fnum != 1 or wt != 2:
                continue
            jar_path = ""
            cp_id = 0
            min_sdk: Optional[int] = None
            max_sdk: Optional[int] = None
            for jf, jw, jv in parse_pb_fields(bytes(sub)):
                if jf == 1 and jw == 2:
                    jar_path = bytes(jv).decode("utf-8", "ignore")
                elif jf == 2 and jw == 0:
                    cp_id = int(jv)
                elif jf == 3 and jw == 2:
                    min_sdk = _sdk_match(bytes(jv).decode("utf-8", "ignore"), sdk)
                elif jf == 4 and jw == 2:
                    max_sdk = _sdk_match(bytes(jv).decode("utf-8", "ignore"), sdk)
            if not jar_path or cp_id not in buckets:
                continue
            if min_sdk is not None and sdk < min_sdk:
                continue
            if max_sdk is not None and sdk > max_sdk:
                continue
            rel = jar_path.lstrip("/")
            if not (root / rel).is_file():
                continue
            if jar_path not in seen[cp_id]:
                seen[cp_id].add(jar_path)
                buckets[cp_id].append(jar_path)

    # 仅按分层做稳定排序，保持各 classpaths/*.pb 内部原始顺序（确保 core-oj.jar 与 framework.jar 居首）
    bcp = sorted(buckets[CP_BOOT], key=_bcp_tier)
    dex2oat_bcp = sorted(buckets[CP_DEX2OAT_BOOT], key=_bcp_tier)
    sscp = buckets[CP_SYSTEMSERVER]
    standalone_ss = buckets[CP_STANDALONE_SYSTEMSERVER]

    env_lines = [
        "# Falcon M6-0 自动生成的完整系统启动环境变量（由 tools/unpack_gsi_full.py 合成）",
        "export ANDROID_ROOT=/system",
        "export ANDROID_ASSETS=/system/app",
        "export ANDROID_DATA=/data",
        "export ANDROID_STORAGE=/storage",
        "export ANDROID_ART_ROOT=/apex/com.android.art",
        "export ANDROID_I18N_ROOT=/apex/com.android.i18n",
        "export ANDROID_TZDATA_ROOT=/apex/com.android.tzdata",
        "export EXTERNAL_STORAGE=/sdcard",
        f"export BOOTCLASSPATH={':'.join(bcp)}",
        f"export DEX2OATBOOTCLASSPATH={':'.join(dex2oat_bcp)}",
        f"export SYSTEMSERVERCLASSPATH={':'.join(sscp)}",
        f"export STANDALONE_SYSTEMSERVER_JARS={':'.join(standalone_ss)}",
        "",
    ]
    out_sh = root / "system" / "etc" / "flc_boot_env.sh"
    out_sh.parent.mkdir(parents=True, exist_ok=True)
    out_sh.write_text("\n".join(env_lines), encoding="utf-8")
    os.chmod(out_sh, 0o644)
    return out_sh, {
        "BOOTCLASSPATH": len(bcp),
        "DEX2OATBOOTCLASSPATH": len(dex2oat_bcp),
        "SYSTEMSERVERCLASSPATH": len(sscp),
        "STANDALONE_SYSTEMSERVER_JARS": len(standalone_ss),
    }


def prepare_runtime_dirs(root: Path) -> None:
    """创建可写运行目录并修正关键 APEX 二进制可执行权限。"""
    for rel in (
        "data/local/tmp",
        "data/dalvik-cache/arm64",
        "data/system",
        "data/misc/apexdata",
        "data/misc/keystore",
        "data/anr",
        "data/tombstones",
        "cache",
        "linkerconfig",
        "dev/socket",
        "proc",
        "sys",
        "mnt",
        "storage",
        "vendor/etc/vintf",
        "vendor/lib64/hw",
        "vendor/lib64/egl",
    ):
        (root / rel).mkdir(parents=True, exist_ok=True)
    # Phase 6 M6-1a: 写入虚拟 Gralloc5 / Composer3 的 VINTF 声明，供 libui / SurfaceFlinger 识别
    manifest_xml = (
        '<manifest version="8.0" type="device">\n'
        '    <hal format="aidl">\n'
        '        <name>android.hardware.graphics.allocator</name>\n'
        '        <version>2</version>\n'
        '        <fqname>IAllocator/default</fqname>\n'
        '    </hal>\n'
        '    <hal format="aidl">\n'
        '        <name>android.hardware.graphics.composer3</name>\n'
        '        <version>5</version>\n'
        '        <fqname>IComposer/default</fqname>\n'
        '    </hal>\n'
        '    <hal format="native">\n'
        '        <name>mapper</name>\n'
        '        <version>5.0</version>\n'
        '        <interface>\n'
        '            <instance>falcon</instance>\n'
        '        </interface>\n'
        '    </hal>\n'
        '</manifest>\n'
    )
    manifest_path = root / "vendor" / "etc" / "vintf" / "manifest.xml"
    manifest_path.write_text(manifest_xml, encoding="utf-8")
    try:
        os.chmod(manifest_path, 0o644)
    except OSError:
        pass
    for rel_dir in ("apex/com.android.runtime/bin", "apex/com.android.art/bin"):
        bd = root / rel_dir
        if bd.is_dir():
            for f in bd.iterdir():
                if f.is_file() and not f.is_symlink():
                    try:
                        os.chmod(f, 0o755)
                    except OSError:
                        pass


MARKER_NAME = ".flc_unpack_full.marker"
MARKER_CONTENT = "created_by=unpack_gsi_full\n"


def validate_and_prepare_out_dir(raw_out: Path, src: Path, force: bool, repo_root: Path) -> Path:
    """安全校验并准备输出目录：拒绝危险路径，非空目录须有标记或显式 --force。"""
    if raw_out.is_symlink():
        raise ValueError(f"拒绝使用符号链接作为输出目录: {raw_out}")
    out_dir = raw_out.resolve()
    repo_res = repo_root.resolve()
    cwd_res = Path.cwd().resolve()
    src_res = src.resolve()
    home_res = Path.home().resolve()
    bad_exact = {
        Path("/"),
        home_res,
        Path("/tmp").resolve(),
        Path("/var").resolve(),
        Path("/private/tmp"),
        Path("/private/var"),
    }
    if out_dir == Path("/") or len(out_dir.parts) <= 2:
        raise ValueError(f"拒绝使用根目录或过浅路径作为输出目录: {out_dir}")
    if out_dir in bad_exact:
        raise ValueError(f"拒绝使用系统或主目录作为输出目录: {out_dir}")
    if out_dir == repo_res or repo_res.is_relative_to(out_dir):
        raise ValueError(f"拒绝使用仓库根目录或其祖先目录作为输出目录: {out_dir}")
    if cwd_res.is_relative_to(out_dir):
        raise ValueError(f"拒绝使用当前工作目录或其祖先目录作为输出目录: {out_dir}")
    if src_res.is_relative_to(out_dir):
        raise ValueError(f"拒绝使用包含输入文件的目录作为输出目录: {out_dir}")
    if out_dir.exists() and not out_dir.is_dir():
        raise ValueError(f"输出路径已存在且不是目录: {out_dir}")

    if out_dir.exists():
        has_entries = any(out_dir.iterdir())
        marker = out_dir / MARKER_NAME
        if has_entries:
            if not marker.is_file() and not force:
                raise ValueError(
                    f"输出目录非空且缺少本工具标记 {MARKER_NAME}，已拒绝删除: {out_dir}（如需清空请显式传 --force）"
                )
            shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / MARKER_NAME).write_text(MARKER_CONTENT, encoding="utf-8")
    return out_dir


def pack_tar_gz(root: Path, out_tar: Path) -> int:
    """以 COPYFILE_DISABLE=1 打包 rootfs，排除 ._* 与标记文件并校验包内 AppleDouble 数量为 0。"""
    out_tar.parent.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ)
    env["COPYFILE_DISABLE"] = "1"
    proc = subprocess.run(
        ["tar", "--exclude=._*", "--exclude=.DS_Store", f"--exclude={MARKER_NAME}", "-czf", str(out_tar), "-C", str(root), "."],
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"tar 打包失败 (rc={proc.returncode}): {proc.stdout}")
    chk = subprocess.run(
        ["tar", "-tzf", str(out_tar)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        check=True,
    )
    apple_hits = sum(1 for ln in chk.stdout.splitlines() if os.path.basename(ln).startswith("._"))
    if apple_hits != 0:
        raise RuntimeError(f"tar 包内仍残留 {apple_hits} 个 ._* AppleDouble 文件")
    return apple_hits


def write_inventory(
    inv_path: Path,
    root: Path,
    results: List[Tuple[str, str, str, str]],
    active_count: int,
    xml_path: Path,
    cp_counts: Dict[str, int],
    apple_removed: int,
) -> None:
    """写入可读的完整镜像解包清点报告。"""
    n_files = 0
    total_bytes = 0
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn == MARKER_NAME:
                continue
            fp = Path(dp) / fn
            if not fp.is_symlink():
                try:
                    total_bytes += fp.stat().st_size
                except OSError:
                    pass
                n_files += 1
    lines = [
        "=== FALCON M6-0 FULL ROOTFS INVENTORY ===",
        f"total_files={n_files}",
        f"total_bytes={total_bytes} ({total_bytes / (1024 ** 3):.2f} GiB)",
        f"apex_scanned={len(results)}",
        f"apex_active={active_count}",
        f"apex_info_list={xml_path}",
        f"appledouble_removed={apple_removed}",
        f"classpath_counts={json.dumps(cp_counts, ensure_ascii=False)}",
        "",
        "--- APEX STATUS ---",
    ]
    for name, st, part, src in results:
        lines.append(f"{name}\t{st}\t{part}\t{src}")
    inv_path.parent.mkdir(parents=True, exist_ok=True)
    inv_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Falcon 离线完整 Android GSI 解包与 APEX 激活工具")
    parser.add_argument("--input", required=True, help="GSI zip 或 system.img 路径")
    parser.add_argument("--out-dir", required=True, help="输出 full_rootfs 目录")
    parser.add_argument("--out-tar", default="", help="可选：输出 .tar.gz 路径")
    parser.add_argument("--debugfs", default="", help="可选：显式指定宿主 debugfs 路径")
    parser.add_argument("--include-virt", action="store_true", help="是否包含 com.android.virt（默认跳过）")
    parser.add_argument("--sdk", type=int, default=None, help="覆盖目标 SDK 版本（默认读取 build.prop）")
    parser.add_argument("--inventory", default="", help="可选：输出清点报告路径")
    parser.add_argument("--force", action="store_true", help="显式允许清空无标记的非空安全输出目录")
    args = parser.parse_args()

    src = Path(args.input).resolve()
    if not src.exists():
        print(f"错误：输入文件不存在: {src}", file=sys.stderr)
        return 2

    repo_root = Path(__file__).resolve().parent.parent
    try:
        out_dir = validate_and_prepare_out_dir(Path(args.out_dir), src, args.force, repo_root)
    except ValueError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 2

    debugfs = find_debugfs(args.debugfs or None)

    with tempfile.TemporaryDirectory(prefix="flc_unpack_full_") as td:
        work_dir = Path(td)
        img_path = src
        if src.suffix.lower() == ".zip":
            with zipfile.ZipFile(src, "r") as zf:
                cand = [n for n in zf.namelist() if os.path.basename(n) == "system.img"]
                if not cand:
                    raise FileNotFoundError(f"zip 中未找到 system.img: {src}")
                img_path = work_dir / "system.img"
                with zf.open(cand[0]) as zsrc, img_path.open("wb") as zdst:
                    shutil.copyfileobj(zsrc, zdst)

        fmt = detect_img_format(img_path)
        if fmt == "sparse":
            raw_img = work_dir / "system.raw.img"
            expand_sparse_image(img_path, raw_img)
            img_path = raw_img
            fmt = detect_img_format(img_path)
        if fmt != "ext4":
            raise RuntimeError(f"当前仅支持 ext4/sparse-ext4 镜像，检测到: {fmt}")

        print(f"[unpack] debugfs={debugfs} format={fmt} -> {out_dir}")
        dump_ext4(debugfs, img_path, out_dir)

        apex_dst = out_dir / "apex"
        apex_dst.mkdir(parents=True, exist_ok=True)
        apex_entries: List[Dict[str, object]] = []
        apex_results: List[Tuple[str, str, str, str]] = []

        for rel_dir, part in APEX_PARTITIONS:
            src_dir = out_dir / rel_dir
            if not src_dir.is_dir():
                continue
            for p in sorted(src_dir.iterdir()):
                if p.suffix not in (".apex", ".capex"):
                    continue
                name, st, ver, shared = extract_single_apex(
                    debugfs, p, apex_dst, work_dir, args.include_virt
                )
                preinstalled = f"/{p.relative_to(out_dir).as_posix()}"
                apex_results.append((name, st, part, preinstalled))
                if st == "ok":
                    apex_entries.append({
                        "name": name,
                        "preinstalled": preinstalled,
                        "version": ver,
                        "shared": shared,
                        "partition": part,
                    })
                print(f"[apex] {name}: {st} (ver={ver}, part={part})")

    prepare_runtime_dirs(out_dir)
    apple_removed = remove_appledouble(out_dir)
    xml_path = write_apex_info_list(out_dir / "apex", apex_entries)
    sdk = detect_sdk(out_dir, args.sdk)
    env_sh, cp_counts = generate_boot_env(out_dir, sdk)
    print(f"[done] apex_active={len(apex_entries)} xml={xml_path} sdk={sdk} env={env_sh} cp={cp_counts} removed_appledouble={apple_removed}")

    if args.inventory:
        write_inventory(Path(args.inventory), out_dir, apex_results, len(apex_entries), xml_path, cp_counts, apple_removed)
        print(f"[inventory] {args.inventory}")

    if args.out_tar:
        tar_path = Path(args.out_tar).resolve()
        hits = pack_tar_gz(out_dir, tar_path)
        print(f"[tar] {tar_path} size_bytes={tar_path.stat().st_size} appledouble_hits={hits}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
