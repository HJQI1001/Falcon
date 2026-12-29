#!/usr/bin/env python3
"""unpack_gsi_full.py 安全输出目录校验单测与哨兵拒绝回归用例。"""
from __future__ import annotations

import subprocess
import sys
import tempfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
sys.path.insert(0, str(TOOLS_DIR))

import unpack_gsi_full as ugf  # noqa: E402


def assert_raises(label: str, fn) -> None:
    try:
        fn()
    except ValueError:
        print(f"PASS {label}")
        return
    raise AssertionError(f"FAIL {label}: expected ValueError")


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="flc_unpack_guard_") as td:
        base = Path(td).resolve()
        dummy_in = base / "input.img"
        dummy_in.write_bytes(b"img")

        # 危险路径在有无 --force 时都必须拒绝
        for force in (False, True):
            tag = "force" if force else "noforce"
            for name, bad in (
                ("root", Path("/")),
                ("home", Path.home()),
                ("repo_root", REPO_ROOT),
                ("tmp", Path("/tmp")),
            ):
                assert_raises(
                    f"reject_{name}_{tag}",
                    lambda b=bad, f=force: ugf.validate_and_prepare_out_dir(b, dummy_in, f, REPO_ROOT),
                )
            link_path = base / f"link_{tag}"
            target_dir = base / f"real_{tag}"
            target_dir.mkdir()
            link_path.symlink_to(target_dir)
            assert_raises(
                f"reject_symlink_{tag}",
                lambda lp=link_path, f=force: ugf.validate_and_prepare_out_dir(lp, dummy_in, f, REPO_ROOT),
            )
            assert_raises(
                f"reject_contains_input_{tag}",
                lambda f=force: ugf.validate_and_prepare_out_dir(base, dummy_in, f, REPO_ROOT),
            )

        # 哨兵目录子进程回归：无 --force 时必须失败且保留哨兵文件
        sentinel_dir = base / "sentinel_out"
        sentinel_dir.mkdir()
        sentinel_file = sentinel_dir / "sentinel.txt"
        sentinel_file.write_text("KEEP_ME", encoding="utf-8")
        proc = subprocess.run(
            [sys.executable, str(TOOLS_DIR / "unpack_gsi_full.py"), "--input", str(dummy_in), "--out-dir", str(sentinel_dir)],
            capture_output=True,
            text=True,
        )
        assert proc.returncode != 0, f"expected non-zero exit, got {proc.returncode}"
        assert sentinel_file.is_file() and sentinel_file.read_text(encoding="utf-8") == "KEEP_ME"
        print("PASS subprocess_sentinel_preserved")

        # 带本工具标记的目录允许无 --force 清空重建
        marked_dir = base / "marked_out"
        marked_dir.mkdir()
        (marked_dir / ugf.MARKER_NAME).write_text(ugf.MARKER_CONTENT, encoding="utf-8")
        old_marked = marked_dir / "old.txt"
        old_marked.write_text("OLD", encoding="utf-8")
        res = ugf.validate_and_prepare_out_dir(marked_dir, dummy_in, False, REPO_ROOT)
        assert res == marked_dir.resolve()
        assert not old_marked.exists()
        assert (marked_dir / ugf.MARKER_NAME).is_file()
        print("PASS marked_dir_cleared")

        # 显式 --force 允许清空安全的非空目录并写入标记
        force_dir = base / "force_out"
        force_dir.mkdir()
        old_force = force_dir / "old.txt"
        old_force.write_text("OLD", encoding="utf-8")
        res2 = ugf.validate_and_prepare_out_dir(force_dir, dummy_in, True, REPO_ROOT)
        assert res2 == force_dir.resolve()
        assert not old_force.exists()
        assert (force_dir / ugf.MARKER_NAME).is_file()
        print("PASS force_safe_dir_cleared")

    print("TEST_UNPACK_GSI_FULL_PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
