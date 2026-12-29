#!/usr/bin/env python3
"""Falcon 社区规则库校验器（MIT）：校验 falcon-rules/ 下 JSON 结构、安全字段与负例自检。"""
import argparse, json, re, shutil, sys, tempfile
from pathlib import Path

SHA_RE = re.compile(r"^[0-9a-f]{64}$")
ALLOWED_ACTIONS = {"FORCE_SAFE_BACKEND", "FORCE_GLES_TRANSLATE", "DISABLE_HIGH_REFRESH"}

def load_obj(p: Path, errs: list[str]):
    try:
        d = json.loads(p.read_text(encoding="utf-8"))
        if not isinstance(d, dict):
            errs.append(f"{p}: root must be object")
            return None
        return d
    except Exception as e:
        errs.append(f"{p}: invalid json: {e}")
        return None

def validate_all(root: Path) -> tuple[list[str], dict]:
    errs = []
    rdir = root / "falcon-rules"
    stats = {"quirks": 0, "mem_tiers": 0, "gpu_quirks": 0, "gsi": 0, "roms": 0}
    dq = load_obj(rdir / "device-quirks.json", errs)
    if dq:
        if dq.get("schema") != "flc-device-quirks-v1": errs.append("device-quirks schema mismatch")
        for r in dq.get("rules", []):
            if r.get("action") not in ALLOWED_ACTIONS: errs.append(f"bad action: {r}")
            stats["quirks"] += 1
    for p in sorted((rdir / "profiles/mem_tier").glob("*.json")):
        if load_obj(p, errs): stats["mem_tiers"] += 1
    for p in sorted((rdir / "profiles/gpu_quirks").glob("*.json")):
        if load_obj(p, errs): stats["gpu_quirks"] += 1
    for p in sorted((rdir / "gsi-index").glob("*.json")):
        d = load_obj(p, errs)
        if d:
            if not str(d.get("url", "")).startswith("https://"): errs.append(f"{p}: url must be https")
            if not SHA_RE.match(str(d.get("sha256", ""))): errs.append(f"{p}: invalid sha256")
            stats["gsi"] += 1
    for p in sorted((rdir / "roms").rglob("*.json")):
        d = load_obj(p, errs)
        if d:
            if d.get("schema") != "falcon-rom-rule-v1": errs.append(f"{p}: bad schema")
            if not d.get("rule_id") or not d.get("partitions", {}).get("required"): errs.append(f"{p}: missing required fields")
            stats["roms"] += 1
    if not (rdir / "LICENSE").is_file(): errs.append("missing falcon-rules/LICENSE")
    return errs, stats

def run_self_test(root: Path) -> list[str]:
    errs = []
    with tempfile.TemporaryDirectory(prefix="flc_rules_test_") as td:
        tmp_root = Path(td)
        dst = tmp_root / "falcon-rules"
        shutil.copytree(root / "falcon-rules", dst)
        dq_path = dst / "device-quirks.json"
        dq = json.loads(dq_path.read_text(encoding="utf-8"))
        dq["rules"][0]["action"] = "ALLOW_EXEC"
        dq_path.write_text(json.dumps(dq), encoding="utf-8")
        gsi_path = sorted((dst / "gsi-index").glob("*.json"))[0]
        gsi = json.loads(gsi_path.read_text(encoding="utf-8"))
        gsi["url"] = "http://example.com/bad.tar.zst"
        gsi_path.write_text(json.dumps(gsi), encoding="utf-8")
        rom_path = sorted((dst / "roms").rglob("*.json"))[0]
        rom = json.loads(rom_path.read_text(encoding="utf-8"))
        rom["schema"] = "wrong-schema"
        rom_path.write_text(json.dumps(rom), encoding="utf-8")
        neg_errs, _ = validate_all(tmp_root)
        joined = "\n".join(neg_errs)
        for expect in ("bad action", "url must be https", "bad schema"):
            if expect not in joined:
                errs.append(f"self-test missed expected failure '{expect}' (got: {neg_errs})")
    return errs

def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default="")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()
    root = Path(args.root).resolve() if args.root else Path(__file__).resolve().parent.parent
    errs, stats = validate_all(root)
    if args.self_test and not errs:
        errs.extend(run_self_test(root))
    if errs:
        for e in errs: print("ERROR:", e, file=sys.stderr)
        return 1
    print("VALIDATE_RULES_PASS", json.dumps(stats))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
