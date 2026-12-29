# 参与 Falcon 贡献指南

## 许可证与 DCO
- 核心引擎与宿主应用提交默认采用 **GPL-3.0-or-later**，请在提交时加 `-s`（`git commit -s`）。
- `falcon-rules/` 目录下的 ROM 适配规则与机型怪癖提交采用 **MIT**。

## 命名与工程规范
- C/C++ 公开符号统一 `flc_` 前缀，宏统一 `FLC_` 前缀，页对齐统一使用动态宏，禁止写死页大小。
- Kotlin 源码位于 `falcon-app/src/main/kotlin/dev/falcon/vm/`，顶层类统一 `Flc` 前缀。
- Guest 进程内代码严禁私自拉起后台线程；严禁引入闭源 SDK 或不安全的 `HostnameVerifier`。
- 所有 `.c`/`.h`/`.kt` 源码保持清晰的中文注释。

## PR 准入门槛
1. `./gradlew :falcon-app:assembleQa :falcon-app:assembleRelease` 通过；
2. `bash tools/check_align.sh` 验证所有 ELF `LOAD Align=0x4000`；
3. `bash tools/redline_scan.sh`、`python3 tools/validate_rules.py` 与 `bash tools/verify_prerelease.sh` 通过。
