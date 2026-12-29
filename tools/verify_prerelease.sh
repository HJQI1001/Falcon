#!/usr/bin/env bash
# Falcon 预发布门禁：GPLv3 核心许可、GPLv2-only 隔离、中文注释、红线与构建产物检查
set -u
REPO="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO"
FAIL=0
pass() { echo "  [PASS] $1 -- $2"; }
fail() { echo "  [FAIL] $1 -- $2"; FAIL=$((FAIL+1)); }
if grep -q "GNU GENERAL PUBLIC LICENSE" LICENSE && grep -q "Version 3" LICENSE; then
  pass "LICENSE GPLv3" "GNU GPL v3.0 verified"
else fail "LICENSE GPLv3" "missing GPLv3 text"; fi
if grep -q "MIT License" falcon-rules/LICENSE; then
  pass "falcon-rules MIT" "MIT verified"
else fail "falcon-rules MIT" "missing MIT text"; fi
GPL_LINK=$(grep -rnE "e2fsprogs|libext2fs|libe2p|ext2fs\.h|-lext2fs|debugfs" falcon-core falcon-gfx falcon-guest falcon-rom falcon-app --include="*.c" --include="*.h" --include="*.kt" --include="*.kts" --include="CMakeLists.txt" 2>/dev/null || true)
if [ -z "$GPL_LINK" ]; then pass "GPLv2-only isolation" "0 refs in core/app"
else fail "GPLv2-only isolation" "$GPL_LINK"; fi
NO_CJK=$(python3 - <<'PY'
import re
from pathlib import Path
cjk = re.compile(r"[\u4e00-\u9fff]")
miss = []
for d in ("falcon-app/src", "falcon-core", "falcon-gfx", "falcon-guest", "falcon-rom"):
    for p in Path(d).rglob("*"):
        if p.suffix not in (".c", ".h", ".kt", ".S") or not p.is_file(): continue
        t = p.read_text(encoding="utf-8", errors="ignore")
        cm = "\n".join(re.findall(r"/\*.*?\*/", t, re.S) + re.findall(r"//[^\n]*", t))
        if not cjk.search(cm): miss.append(str(p))
print("\n".join(miss))
PY
)
if [ -z "$NO_CJK" ]; then pass "Chinese comments" "all source files covered"
else fail "Chinese comments" "missing in: $NO_CJK"; fi
TODO_HITS=$(grep -rnE "\b(TODO|FIXME|XXX|HACK|STUB|placeholder)\b|占位|待实现|not implemented|NotImplemented" falcon-app/src falcon-core falcon-gfx falcon-guest falcon-rom tools --include="*.c" --include="*.h" --include="*.kt" --include="*.sh" --exclude=verify_prerelease.sh 2>/dev/null | grep -v "mkdtemp" | grep -v "flc_gfx.h" | grep -v "XXXXXX" || true)
if [ -z "$TODO_HITS" ]; then pass "No TODO/placeholder" "0 hits"
else fail "No TODO/placeholder" "$TODO_HITS"; fi
HOST_PATH_LEAK=$(grep -rInE "/(Users|home)/[A-Za-z0-9_.-]+" falcon-app/src falcon-core falcon-gfx falcon-guest falcon-rom falcon-rules docs README.md CONTRIBUTING.md SECURITY.md .github 2>/dev/null || true)
if [ -z "$HOST_PATH_LEAK" ]; then pass "No hardcoded host paths" "0 hits"
else fail "No hardcoded host paths" "$HOST_PATH_LEAK"; fi
if [ "$FAIL" -eq 0 ]; then echo "VERIFY_PRERELEASE_PASS FAIL=0 BLOCKED=0"; exit 0; fi
echo "VERIFY_PRERELEASE_FAIL FAIL=$FAIL"
exit 1
