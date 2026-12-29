<div align="center">

# 🦅 Falcon

**凌空无影，瞬息归真。面向移动端的开源免 Root 高性能 Android 虚拟化与多系统融合引擎。**

*Swift as a dive, silent as a shadow. Open-source, rootless, native-grade Android virtualization & coherence engine.*

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Rules: MIT](https://img.shields.io/badge/ROM%20Rules-MIT-green.svg)](falcon-rules/LICENSE)
[![Platform](https://img.shields.io/badge/Android-14%2B%20Target%20(10--17%20Blueprint)-3DDC84.svg?logo=android)](https://developer.android.com)
[![Arch](https://img.shields.io/badge/ABI-ARM64--v8a%20(4KB%2F16KB)-orange.svg)](#)

[当前进展](#-当前已实现与路线图对照) · [目录结构](#-仓库结构) · [构建指南](#-构建指南) · [规则市场](#-开源-rom-适配规则市场) · [贡献规范](CONTRIBUTING.md)

</div>

---

## 开源协议

- **核心引擎与宿主应用**（`falcon-core/`、`falcon-guest/`、`falcon-gfx/`、`falcon-rom/`、`falcon-app/`、`tools/`）：**[GPL-3.0-or-later](LICENSE)**（贡献请使用 `git commit -s` 签署 DCO）。
- **社区 ROM 适配规则与机型怪癖库**（`falcon-rules/`）：**[MIT](falcon-rules/LICENSE)**。
- 第三方组件保持各自原上游协议（Apache-2.0 / BSD-3-Clause / MIT），见 [NOTICE](NOTICE)。`e2fsprogs`/`debugfs` 等 GPLv2-only 工具仅在开发机离线作为独立子进程调用，绝不链接进 APK 或 native 库。

---

## 当前已实现与路线图对照

> 本仓库基于已实机验证的免 Root ARM64 用户态虚拟化代码全量重构而来（包名 `dev.falcon.vm`，符号前缀 `flc_` / `FLC_` / `Flc`）。下表如实区分**当前代码已实现并在 Android 17（4KB 页）真机验证**的能力与**工程蓝图待完成项**：

| 模块 | 状态 | 说明 |
| :--- | :--- | :--- |
| 免 Root 16KB ELF 装载器 (`falcon-core/ulx`) | **已实现** | freestanding ARM64 动态/静态 ELF、`#!` 脚本、BTI/PAC、真实内核 `[stack]` VMA `8 MiB` 栈对齐 |
| Seccomp/SIGSYS 虚拟化引擎 (`falcon-core/engine`) | **已实现** | 路径隔离、无锁 VPID 表、高号 FD 隐身、多层 OverlayFS、WAL Sidecar 元数据、`fchown`/`fchmod` 虚拟化、`/dev/ashmem` 虚拟驱动、`/proc` 与 `uname()` 一致性净化 |
| 多域纯用户态 `binderd` (`falcon-core/binderd`) | **已实现** | `/dev/binder`、`/dev/hwbinder`、`/dev/vndbinder` 三域隔离、`4 MiB` 事务区、64 线程/进程、32 并发客户端压测零失败 |
| Bionic 属性服务与日志 (`falcon-core/boot`) | **已实现** | `ContextsSplit` 共享内存字典树、`PROP_MSG_SETPROP2`、`futex` 唤醒、原地 `resetprop`、Android 17 ART CC GC 属性预设、`guest.log`/`logcat.log` 滚动双写 |
| 完整 Android 17 运行时地基 (`tools/unpack_gsi_full.py`) | **已实现** | 离线解包 43 个 APEX、生成 `/apex/apex-info-list.xml` 与 `flc_boot_env.sh`、`linkerconfig` 完整命名空间、无 `LD_LIBRARY_PATH` 执行 ART CC GC Java `main()` |
| 120Hz 零拷贝 GPU 管道 (`falcon-gfx`) | **已实现** | 独立 `:gpu_slot` 进程 + `gfxstream` Vulkan/GLES 后端 + AHardwareBuffer 三缓冲 + `OffscreenSink`（默认 120Hz） |
| 协议级 KSU、Zygisk v4、Recovery v3 与宿主融合 UI (`falcon-app`) | **已实现** | Miuix Compose 控制层、悬浮球与水滴胶囊栏、4 模式顶边防冲突、KSU 双协议、Zygisk v4 测试框架、事务级 Recovery 与崩溃脱敏导出 |
| 完整 `SurfaceFlinger` + `zygote64` + `system_server` + `Launcher3` 可点击桌面 | **路线图进行中** | 见 [docs/BLUEPRINT.md](docs/BLUEPRINT.md) 第六部分；M6-1~M6-4 待逐步落地 |
| Per-Slot Bionic Fastpath / 全量 OEM 固件拆解 (`payload.bin`/`tar.md5`/`UPDATE.APP`) | **路线图规划中** | 当前 `falcon-rom` 已实现 Sparse / 只读 EROFS / Sidecar WAL / A/B 槽位 |

---

## 仓库结构

```text
falcon/
├── LICENSE              # GNU GPL v3.0 (GPL-3.0-or-later)
├── NOTICE               # 第三方上游协议与 GPLv2-only 隔离声明
├── docs/BLUEPRINT.md    # 全栈工程指导计划书
├── falcon-app/          # Kotlin + Jetpack Compose 宿主机应用 (dev.falcon.vm)
├── falcon-core/         # 纯 C17 核心虚拟化引擎 (ulx/engine/boot/binderd/jni/host_tests)
├── falcon-gfx/          # 图形零拷贝与媒体外设桥接 (:gpu_slot / :gpu_probe / :hw_bridge)
├── falcon-guest/        # Guest 侧初始化与测试组件 (flc_guest_init / flc_m60_test 等)
├── falcon-rom/          # 离线 Sparse/EROFS/Sidecar WAL 镜像工作台
├── falcon-rules/        # MIT 开源社区 ROM 适配规则、怪癖库与 GSI 索引
├── third_party/         # 上游构建补丁与说明
└── tools/               # 构建/对齐/红线/规则校验与解包脚本
```

## 构建指南

环境要求：JDK 21、Android SDK (`compileSdk=36`)、NDK `30.0.16248370`、CMake `3.31.6`、Python 3。

```bash
# 编译 QA 与 Release APK
./gradlew :falcon-app:assembleQa :falcon-app:assembleRelease

# 运行静态门禁
bash tools/check_align.sh falcon-app/build/outputs/apk/qa/falcon-app-qa.apk
bash tools/redline_scan.sh
python3 tools/validate_rules.py
bash tools/verify_prerelease.sh
```

## 开源 ROM 适配规则市场

`falcon-rules/` 严格采用 **MIT** 协议，**严禁托管或分发任何有版权的 OEM 官方固件包、闭源 GApps 或私密硬件 Keybox**。仅收录声明式 JSON 适配规则、宿主机内核怪癖降级表与开源 GSI 官方发布页索引。
