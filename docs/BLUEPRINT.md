# Falcon — 开源免 Root 安卓虚拟化引擎全栈工程指导计划书

> **文档版本**：v1.0.0-Blueprint  
> **项目名称**：Falcon  
> **应用包名**：`dev.falcon.vm`  
> **核心符号前缀**：C/C++ `flc_` · 宏 `FLC_` · Kotlin `Flc`  
> **开源协议**：核心引擎与宿主应用 `GPLv3` · 社区 ROM 适配规则与机型怪癖库 `MIT`  
> **兼容基线**：免 Root 宿主机 · Android 10–17（API 29–37）· ARM64-v8a · 动态适配 4KB / 16KB 内存页 · 全品牌 SoC 通用  

---

# 第一部分：GitHub 高星项目标准 README（可直接作为仓库首页）

<div align="center">

# 🦅 Falcon

**凌空无影，瞬息归真。面向移动端的开源免 Root 高性能 Android 虚拟化与多系统融合引擎。**

*Swift as a dive, silent as a shadow. Open-source, rootless, native-grade Android virtualization & coherence engine.*

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Rules: MIT](https://img.shields.io/badge/ROM%20Rules-MIT-green.svg)](falcon-rules/LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%20--%2017%20(API%2029--37)-3DDC84.svg?logo=android)](https://developer.android.com)
[![Arch](https://img.shields.io/badge/ABI-ARM64--v8a%20(4KB%2F16KB)-orange.svg)](#)
[![CI](https://img.shields.io/badge/Build-GitHub%20Actions%20Reproducible-2088FF.svg?logo=githubactions)](.github/workflows/ci-build-release.yml)

[快速开始](#-快速开始) · [核心特性](#-核心特性) · [架构概览](#-架构概览) · [开源 ROM 适配市场](#-开源-rom-适配市场) · [参与贡献](#-参与贡献)

</div>

---

### 为什么叫「Falcon」？

> **「疾若流星，掠空无痕；明眸千里，一击必中。」**

* **疾（极速性能）**：游隼俯冲时速冠绝自然界。Falcon 摒弃笨重的全量模拟与软渲染，以纯 C17 三层混合引擎、无锁共享内存环与零拷贝 Vulkan 图形管线，让免 Root 虚拟机逼近原生金属性能。
* **隐（无痕拟态）**：高空盘旋，不留痕迹。Falcon 从 VFS、`/proc`、图形驱动到 Binder 报文全链路还原标准真机一致性，底层参数 100% 开放自定义，让系统如空气般自然存在。
* **锐（洞穿壁垒）**：隼目锐利，洞悉毫末。无论是纯净 AOSP GSI，还是小米 HyperOS、三星 OneUI、荣耀 MagicOS 等大厂官方固件包，皆可拆解、适配、无损运行于掌中。
* **融（天地合一）**：既可独辟完整系统空间自由折腾，亦可化整为零融入宿主机桌面与多任务，真正做到日用级低功耗与无感切换。

### 核心特性

* **纯免 Root 运行，全品牌兼容**：支持 Android 10–17 主流 ARM64 设备（骁龙 / 天玑 / Exynos / Tensor / 麒麟），动态兼容 4KB 与 Android 15–17 16KB 内存页。
* **GSI 与 OEM 官方固件通吃**：支持标准 `.img`/`.img.xz`/`.zip` GSI，以及 HyperOS / OneUI / MagicOS / ColorOS / OriginOS 整包拆解（`payload.bin` / `super.img` / sparse / `tar.md5` / `UPDATE.APP`）与实验性克隆本机系统。
* **协议级 KernelSU + 原生 Zygisk**：引擎原生实现新版 Supercall（`reboot -> anon_fd -> ioctl`）与旧版 `prctl` 双协议，宿主机无痕控制台管理授权与模块，Guest 磁盘零 `su` 残留。
* **双模式交互 + 按应用「隐身真后台」**：
  * **体验模式**：全屏独立系统 + 自由拖拽悬浮小窗 + 息屏挂机遮罩。
  * **融合模式（Coherence）**：宿主机桌面独立图标 + 系统最近任务多卡片 + 宿主机输入法直连 + 剪贴板与通知双向同步。
  * **隐身真后台**：按应用独立开关，切走宿主机卡片或锁屏时维持亮屏、焦点与虚拟 VSync（支持省电空帧渲染），关闭时自动冻结并主动压缩内存换出。
* **三态全真外设映射**：定位（含完整卫星星座与 GPX 轨迹回放）、Wi-Fi、4G/5G 基站、蓝牙 H4、相机、麦克风、传感器（含静止微抖动）、电池全支持「宿主直通 / 自定义虚拟 / 禁用」热切换。
* **事务级 Recovery v3 与阅后即焚沙箱**：原子提交刷入补丁/模块/OTA、7 天 + 3 次冷启动自动过期回滚、卡开机一键禁用补丁与 Root 救砖；支持 1 秒瞬时克隆与关机即销毁的阅后即焚模式。
* **100% 开源透明**：零闭源商业统计 SDK、零自建黑盒崩溃服务器，完全基于 GitHub Actions 实现可复现构建与崩溃堆栈自动符号化。

---

# 第二部分：全局架构与仓库工程规划

## 2.1 系统总体分层架构

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│  宿主机层 (dev.falcon.vm · Kotlin + Jetpack Compose · 免 Root)               │
│  ├─ 主进程：实例编排 / ROM 导入与契约分析 / Recovery v3 / KSU 控制台 / 市场  │
│  ├─ 融合多任务层：FlcFusionTaskActivity 池 + ShortcutManager + 悬浮窗        │
│  └─ 运维与权限：无线调试配对 + Shizuku Phantom 解限 + 纯 GitHub 崩溃闭环     │
├──────────────────────────────────────────────────────────────────────────────┤
│  独立隔离进程池 (4 并发槽位，单实例崩溃零波及)                               │
│  ├─ :slot0 ~ :slot3  ──► libfalcon_core.so (纯 C17 三层混合引擎 + binderd)   │
│  ├─ :gpu0  ~ :gpu3   ──► libfalcon_gpu.so  (gfxstream Vulkan / GLES 降级)   │
│  └─ :probe0~ :probe3 ──► libfalcon_probe.so (空 Application 轻量能力探针)    │
├──────────────────────────────────────────────────────────────────────────────┤
│  三层混合极速引擎 (Guest 进程内零引擎后台线程，额外一致性损耗 <= 2%)         │
│  ├─ [85% 无害调用] ──► Seccomp-BPF 头层白名单直通宿主机内核 (原生金属性能)   │
│  ├─ [15% 敏感·常规] ──► 静态融入 libc.so 的 Bionic Fastpath (Per-Slot 无锁)  │
│  └─ [15% 敏感·直调] ──► Seccomp-BPF -> SIGSYS 兜底处理器 (防内联汇编绕过)    │
├──────────────────────────────────────────────────────────────────────────────┤
│  Guest 虚拟系统层 (内容寻址共享只读 EROFS 基底 + 实例可写增量层)             │
│  ├─ flc_guest_init (统一初始化 / KSU 策略库 / Zygisk / Setup RRO / 封存)    │
│  ├─ 虚拟 Vendor HAL (三态外设 + 隐身网络代理 + 可选 microG 独立只读层)       │
│  └─ 用户系统分区 (ARM64 GSI 或拆包后的 OEM 全量扩展分区)                     │
└──────────────────────────────────────────────────────────────────────────────┘
```

## 2.2 Monorepo 仓库目录树

```text
falcon/
├── LICENSE                          # GPLv3 核心开源协议
├── README.md                        # 项目首页
├── CONTRIBUTING.md                  # 贡献指南、代码规范与 Docker NDK 一键编译
├── SECURITY.md                      # 沙箱逃逸边界与安全漏洞响应流程
├── .github/
│   ├── ISSUE_TEMPLATE/
│   │   ├── bug_report.yml           # 崩溃与启动失败预填模板
│   │   └── rom_adaptation.yml       # 固件适配工单模板
│   └── workflows/
│       ├── ci-build-release.yml     # 公开可复现构建 + 剥离调试符号归档 Release
│       ├── crash-symbolize.yml      # Issue 触发自动拉符号表 + llvm-symbolizer 还原
│       └── rules-validate.yml       # 社区 ROM 规则与机型怪癖 JSON 自动化 Schema 校验
├── falcon-app/                      # Kotlin + Jetpack Compose 宿主机应用
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── res/xml/
│       │   ├── network_security_config.xml  # 强制 HTTPS，禁用明文流量
│       │   └── flc_file_paths.xml           # 最小化 FileProvider 导出目录
│       └── kotlin/dev/falcon/vm/
│           ├── FlcApplication.kt
│           ├── FlcComponentFactory.kt       # :probe* 进程直接返回空 Application
│           ├── data/                        # 实例仓、内容寻址 Blob、配置与存储计量
│           ├── rom/                         # 导入管线、契约分析、OEM 适配器、试启动
│           ├── recovery/                    # Recovery v3 事务、Root 校验、回滚策略
│           ├── runtime/                     # 槽位调度、内存准入、后端选择、崩溃打包
│           ├── fusion/                      # 融合多任务池、桌面快捷方式、IME 桥、悬浮窗
│           ├── bridge/                      # 外设三态服务端、GPX 回放、Shizuku/Phantom
│           ├── market/                      # 开源 ROM 适配规则与开源 GSI 索引市场客户端
│           └── ui/                          # Compose 全套界面（实例库/详情/KSU控制台/日志）
├── falcon-core/                     # 纯 C17 核心虚拟化引擎 (CMake / NDK)
│   ├── include/falcon/
│   │   ├── flc_types.h              # 基础类型、4KB/16KB 动态页对齐宏、错误码
│   │   ├── flc_probe.h              # Phase 0 跨品牌真机能力探针
│   │   ├── flc_backend.h            # RuntimeBackend 多后端抽象虚表
│   │   ├── flc_fastpath.h           # Per-Slot 无锁共享内存 RingBuffer 协议
│   │   ├── flc_seccomp.h            # BPF 决策树与 SIGSYS 兜底上下文
│   │   ├── flc_vfs.h                # 双向路径翻译、UID 权限墙、高号 FD 隐身
│   │   ├── flc_procfs.h             # /proc 与 /sys 虚拟化合成器
│   │   ├── flc_clock.h              # 冻结恢复时钟平滑器
│   │   ├── flc_binderd.h            # Per-Client mmap 零拷贝 binderd 与报文重写
│   │   ├── flc_ksu.h                # 协议级 KSU (Supercall + prctl) 与 Zygisk
│   │   ├── flc_conformance.h        # 全量真机一致性指纹与单应用覆写模型
│   │   └── flc_ipc_proto.h          # 三态外设统一二进制帧格式
│   └── src/
├── falcon-guest/                    # Guest 侧 C17/C++ 组件
│   ├── init/                        # flc_guest_init (统一初始化/KSU/Setup/PhoneInj)
│   ├── fastpath_patcher/            # .capex/.apex 解包 + ARMv9 BTI/PAC 兼容补丁器
│   ├── hal/                         # 无特征虚拟 Vendor HAL (Audio/Cam/GNSS/RIL/WiFi/BT/Sensor/KeyMint)
│   ├── overlay_templates/           # 1.5KB 空 WizardScript 静态 RRO 模板
│   └── ime_bridge/                  # 融合模式极简隐形 IME 桥接服务
├── falcon-gfx/                      # 图形与零拷贝显示子系统 (C++20 / Rust)
│   ├── host_renderer/               # gfxstream Vulkan 零拷贝 + 原生 GLES 直译后端
│   ├── gpu_identity_spoof/          # Adreno/Mali 显卡身份覆写与扩展对齐层
│   ├── vsync_pacer/                 # 刷新率与隐身真后台虚拟 VSync 节拍器
│   └── video_codec_bridge/          # HardwareBuffer / YUV420 零拷贝编解码桥
├── falcon-rom/                      # 纯 C17 固件拆解与文件系统工具链
│   ├── payload_bin/                 # A/B OTA payload.bin (Protobuf + XZ/BZ2/ZSTD/LZ4)
│   ├── super_lp/                    # Android 动态分区 super.img / sparse 重组
│   ├── oem_formats/                 # 三星 tar.md5/lz4、荣耀 UPDATE.APP 解析
│   └── fs_tools/                    # EROFS 构建、EXT4/F2FS 只读校验提取
└── falcon-rules/                    # 独立 MIT 开源社区规则与适配市场仓库
    ├── LICENSE                      # MIT
    ├── schema/                      # JSON Schema 自动校验定义
    ├── device-quirks.json           # 宿主机内核/芯片高危怪癖与安全降级表
    ├── profiles/                    # 标准真机一致性指纹模板 (按机型/SDK 联动校验)
    ├── gsi-index/                   # 开源 GSI 官方发布页索引 (仅元数据与官方链接)
    └── roms/                        # 社区共建 OEM 适配规则 (hyperos/oneui/magicos/...)
```

---

# 第三部分：各核心模块详细规划与数据结构

## 3.1 模块一：Phase 0 跨机型能力探针与怪癖防御（`flc_probe.h`）

在首次安装或宿主机系统更新后，由 `:probe0` 空 Application 进程执行 <150ms 探测，自动适配 4KB/16KB 页、SoC 与内核特性，并结合 `device-quirks.json` 拦截已知高危内核（如特定魔改内核直通导致宿主机重启）。

```c
typedef enum {
    FLC_SECCOMP_ALLOW   = 0,
    FLC_SECCOMP_TRAP_OK = 1,
    FLC_SECCOMP_EPERM   = 2,
    FLC_SECCOMP_KILL    = 3   // 宿主机直接 KILL_PROCESS，绝不可触碰宿主机内核
} flc_seccomp_probe_e;

typedef enum {
    FLC_GPU_VULKAN_AHB     = 0, // 最优：gfxstream Vulkan + AHardwareBuffer 零拷贝
    FLC_GPU_GLES_TRANSLATE = 1, // 次优：宿主机原生 GLES 指令直译（老旧 GPU）
    FLC_GPU_SW_FALLBACK    = 2  // 兜底：CPU 软件渲染
} flc_gpu_path_e;

typedef struct {
    uint32_t            host_api_level;           // 29..37+
    uint32_t            host_page_size;           // 4096 或 16384
    uint32_t            kernel_major, kernel_minor, kernel_patch;
    char                kernel_release[128];
    char                soc_model[64];
    uint32_t            cpu_core_count;
    uint32_t            big_core_mask;
    uint64_t            total_ram_bytes;
    uint64_t            total_swap_bytes;
    uint8_t             shm_backend;              // 0:memfd 1:ashmem 2:tmpfile
    bool                has_bti_pac;              // ARMv8.5-A BTI/PAC 硬件特性探测
    bool                has_madv_pageout;         // Linux 5.4+ 内存主动换出支持
    bool                has_avf_non_protected;    // 预留 Android 16+ 免 Root AVF 能力
    flc_seccomp_probe_e seccomp_reboot_res;
    flc_seccomp_probe_e seccomp_mount_res;
    flc_seccomp_probe_e seccomp_prctl_res;
    flc_gpu_path_e      recommended_gpu_path;
    bool                vk_has_ahb_ext;
    bool                vk_has_sync_fd;
    char                host_gl_vendor[64];
    char                host_gl_renderer[128];
    bool                quirk_force_safe_backend; // 命中高危内核怪癖表时置 true
    char                quirk_rule_id[64];
} flc_host_caps_t;

#define FLC_PAGE_ALIGN_UP(val, page_sz) \
    (((uint64_t)(val) + (uint64_t)(page_sz) - 1ULL) & ~((uint64_t)(page_sz) - 1ULL))
```

## 3.2 模块二：三层混合极速引擎与多后端抽象（`falcon-core`）

### 核心优化设计
1. **Per-Slot 独立 Futex 无锁环**：彻底消除多线程并发调用 `openat`/`fstatat` 时的全局锁惊群效应。
2. **ARMv9 BTI/PAC 与 `.capex` 兼容**：补丁工具链原生解包重封 Runtime APEX，生成的入口跳转严格对齐 `bti c` 与 PAC 指令。
3. **Per-Client `mmap` 零拷贝 `binderd`**：为每个 Guest 进程分配独立共享内存映射区，大块 Parcel 零拷贝直读；`/dev/binder` 与 `/dev/hwbinder` 拆为独立工作线程，防止后台装包阻塞前台 120Hz 渲染。
4. **主动内存换出 + 时钟平滑**：融合窗口退后台冻结前，先发 `trimMemory` 再对匿名内存执行 `madvise(MADV_PAGEOUT)` 压入宿主机 zRAM（物理内存立降 50%–70%）；唤醒时由 `flc_clock` 平滑校准 `CLOCK_BOOTTIME` 与 `CLOCK_MONOTONIC`，消除时间断层。
5. **动态去特征化**：所有内部 IPC Socket、共享内存名与临时目录均由启动期 32 位随机令牌 `flc_runtime_nonce` 动态拼装，源码零硬编码特征。

```c
// Per-Slot 无锁共享内存环 (flc_fastpath.h)
#define FLC_FP_MAGIC      0x464C4346U  // "FLCF"
#define FLC_FP_RING_SLOTS 256
#define FLC_FP_DATA_MAX   4096

typedef struct __attribute__((aligned(64))) {
    _Atomic uint32_t slot_state;             // 0:FREE 1:REQ_READY 2:RESP_READY (独立 Per-Slot Futex 字)
    uint16_t         opcode;                 // openat/fstatat/readlinkat/uname/ksu/procfs/mount...
    uint16_t         flags;
    uint32_t         guest_pid;
    uint32_t         guest_uid;
    uint64_t         args[6];
    int64_t          ret_val;
    int32_t          errno_val;
    int32_t          aux_fd;                 // 经 SCM_RIGHTS 透传的 FD
    uint32_t         data_len;
    uint8_t          data[FLC_FP_DATA_MAX];
} flc_fp_slot_t;

typedef struct __attribute__((aligned(64))) {
    uint32_t         magic;
    uint32_t         page_size;
    int32_t          reserved_fd_base;       // 高号隐藏 FD 区间 [960, 1023]
    int32_t          reserved_fd_end;
    flc_fp_slot_t    slots[FLC_FP_RING_SLOTS];
} flc_fastpath_ring_t;

// 零拷贝 binderd 与虚拟主屏报文重写 (flc_binderd.h)
typedef struct {
    char             iface_descriptor[128];  // 如 "android.hardware.display.IDisplayManager"
    uint32_t         tx_code;                // 导入期静态契约扫描出的精准事务号
    uint8_t          hook_kind;              // 1:getDisplayIds->[0] 2:getDisplayInfo->ID 0 3:hidePkg 4:oemStubOk
    bool             non_system_only;
} flc_binder_hook_t;
```

## 3.3 模块三：协议级 KernelSU、原生 Zygisk 与标准真机一致性

* **双协议 KSU + 宿主机无痕控制台**：同时实现新版 `reboot -> [ksu_driver] anon_fd -> ioctl` 与旧版 `prctl`；授权白名单、App Profile 与模块启停默认在宿主机控制面板管理，Guest 磁盘零 `su` 文件、默认零管理器 APK；按 UID 隔离的 VFS 隐身层对非授权 App 彻底抹除模块与挂载点。
* **原生 Zygisk**：由 `flc_guest_init` 在 `Zygote` 启动链路原生注入钩子，模块 `.so` 映射在 `/proc/self/maps` 合成层自动隐匿。
* **四道标准真机一致性防线**：
  1. `binderd` 层虚拟主屏欺骗（融合模式不暴露 `VirtualDisplay`）。
  2. `/proc` 与 `/sys` 内存合成（只读 `dm-verity` `mountinfo` 且对齐 `st_dev`；保留 `Seccomp: 2` 且锁定 `TracerPid: 0`；限制 `/proc/self/net/unix` 与 `arp`）。
  3. 无痕隔离（Fastpath 静态融进 `libc.so`、Guest 零引擎线程、高号 FD 隐身、双向路径反翻译与 UID 权限墙）。
  4. 硬件与外设全联动自定义（内核 `uname`/`cmdline`、`Build.*`/IMEI/MAC、显卡抹除 `gfxstream` 透传或自定义 Adreno/Mali 型号、电池容量与 `PowerProfile` 对齐、传感器静止微抖动、Guest 内恒关 ADB、预留 KeyMint Keybox 导入与按包名 `fake_wifi`/`fake_touch` 规则）。

## 3.4 模块四：全固件导入、OEM 适配与 Recovery v3

* **全格式拆包**：纯 C17 解析 `.img` / `.img.xz` / `.zip`、`payload.bin`（XZ/BZ2/ZSTD/LZ4）、`super.img`（sparse/动态逻辑分区）、三星 `AP_*.tar.md5`（lz4）、荣耀 `UPDATE.APP`，以及实验性克隆宿主机系统（`falcon-clone://local/system`）。
* **内容寻址共享基底（Shared Base Blobs）**：所有只读系统与 OEM 扩展分区（`mi_ext`、`prism`、`optics`、`my_product`、`cust` 等）统一转为高压缩只读 EROFS 并按 SHA-256 去重存储，多开同底包实例仅占增量空间。
* **四大防卡开机护栏**：
  1. **1.5KB 静态 Setup RRO 模板**：动态改写 `targetPackage` 为 OEM 开机向导包名，以空 `<WizardScript/>` 暴力跳过引导卡死。
  2. **PhoneInjection 定向封存**：解析 OEM `telephony_injection.xml` 与 `android.uid.phone` 注入包，原生初始化阶段定向隔离。
  3. **静态 Binder 契约扫描 + 通用替身 HAL**：扫描 ROM DEX 生成缺失私有 HAL 替身规则与 `IDisplayManager` 事务号。
  4. **ART / `dex2oat` 专项监控 + 预检**：启动前校验 SDK≥29、防漏选 `product` 分区、校验 128 MiB 存储余量；实时追踪首次启动 AOT 编译并在完成后自动平滑重启。
* **事务级 Recovery v3**：支持声明式补丁、KSU 模块、完整 OTA 与 `update-binary` 卡刷包；全量 `ATOMIC_MOVE` 原子提交 + 独立 `recovery-install.log`；自动回滚备份执行 **7 天 + 3 次成功冷启动 + 最近一次成功** 停机清理策略；启动失败提供**一键禁用全部补丁与 Root 救砖**。

## 3.5 模块五：图形渲染、双模式融合与精选增强功能

* **图形管线**：主线 `gfxstream` Vulkan + `AHardwareBuffer` 零拷贝上屏，支持 30–144Hz 自定义刷新率；老旧 GPU 由探针自动切入原生 GLES 指令直译；透明 Subsurface 图层合成；预留外接显示器（USB-C DP）类 DeX 自由多窗口桌面模式。
* **双模式与隐身真后台**：
  * 体验模式（全屏 + 自由拖拽悬浮小窗 + OLED 纯黑息屏挂机防误触遮罩）。
  * 融合模式（桌面独立图标 + 系统最近任务多卡片 + 宿主机 WindowInsets/挖孔区同步 + 宿主机原生输入法桥 + 双向音频焦点联动 + 默认绝缘且可按应用开启的跨界 Intent 互通）。
  * 按应用独立开关「隐身真后台」：`FLC_BG_FREEZE_ON_HIDE`（省电冻结 + 内存换出） / `FLC_BG_STEALTH_NULL_RENDER`（默认隐身省电空帧，保 VSync/焦点/亮屏） / `FLC_BG_STEALTH_FULL_RENDER`（满血离屏真实渲染）。
* **效率与极客工具集**：
  * **1 秒瞬时克隆分支 & 阅后即焚沙箱（Ephemeral Mode）**：关机即销毁一切写入，零污染测试高危软件/模块。
  * **三档性能预设 + 旅行模式**：省电（30Hz）/ 均衡（60Hz）/ 满血（绑大核 120Hz），宿主机电量 <20% 自动降频省电。
  * **宿主机应用极速克隆导入**（含 Split APKs / OBB）与**可视化存储拆解面板**。
  * **可选纯开源 microG 独立只读挂载层**（绝不内置闭源 GApps）与 **预留 ARM32 二进制转译插件钩子**。

## 3.6 模块六：三态外设映射与隐身网络（`flc_ipc_proto.h`）

统一 32 字节对齐二进制帧头（`FLC_IPC_MAGIC_V1`），支持 `FLC_MAP_HOST / FLC_MAP_VIRTUAL / FLC_MAP_DISABLED` 不重启热切换：
* **GNSS**：实时定位 + 完整卫星星座（`svid` / 星座 / `cn0` / 仰角 / 方位角 / 载波频率）+ **GPX 轨迹剧本回放**（联动步频与加速度计）。
* **Wi-Fi / 4G5G 基站 / 蓝牙**：各支持最多 64 条自定义记录（严格校验单播 BSSID、全制式 RSRP/RSRQ/CQI 与真实运营商名）；蓝牙音频/键鼠走宿主机，BLE 按需走 H4 代理。
* **音视频与相机**：AAudio MMAP 低延迟共享环；Camera2 + `AHardwareBuffer` 零拷贝帧通道；宿主机 `MediaCodec` 硬解桥。
* **网络与弱网注入**：默认高性能拦截直通 + 实例级隐身 HTTP/SOCKS5 代理（Guest 无代理/VPN 痕迹）；高阶隔离/抓包模式可选用户态协议栈；内置弱网延迟/丢包注入。

## 3.7 模块七：100% 纯 GitHub 崩溃诊断闭环

* 客户端零硬编码 Token、零第三方商业统计 SDK。
* 捕获崩溃或启动失败后，本地脱敏生成 Markdown 摘要（<=3KB，含 `gitCommitSha`、SoC、API、页大小、原始地址帧）与完整诊断 `.zip`，用户预览后可选择**「一键预填 GitHub Issue」**或**「仅离线导出诊断包」**。
* GitHub Actions `ci-build-release.yml` 自动归档剥离的 Native 调试符号包；`crash-symbolize.yml` 监听新 Issue 自动拉取对应版本符号表，调用 `llvm-symbolizer` 还原 C/C++ 源码行号并自动打标签、聚类查重。

---

# 第四部分：开源 ROM 适配市场（Falcon Rules Market）参与方式与规范

> **法务与版权红线声明**：为了保护开源项目长期合规存活，Falcon 官方仓库、客户端及社区市场 **严禁托管、分发任何带有版权的第三方 OEM 官方固件包、闭源 GApps 或私密硬件 Keybox**。  
> **开源 ROM 适配市场** 定位为 **「声明式 ROM 适配规则库 + 开源 GSI 官方发布索引」**（采用宽松的 `MIT` 协议），类似 Steam 的 ProtonDB——用户自行准备固件包，客户端联网拉取社区规则即可一键丝滑开机！

## 4.1 市场包含的 4 类社区贡献内容

1. **OEM 固件适配规则（`falcon-rules/roms/<oem>/<device_or_series>.json`）**：针对 HyperOS / OneUI / MagicOS / ColorOS / OriginOS 特定版本声明需要挂载的扩展分区、开机向导包名、需封存的 `PhoneInjection` 目标、需挂起替身的私有 HAL 接口及启动属性补丁。
2. **开源 GSI 官方索引（`falcon-rules/gsi-index/*.json`）**：仅收录合法开源 GSI（如 AOSP、LineageOS、PixelOS、crDroid 等）的元数据、SHA-256 校验值与**官方 GitHub Releases 跳转链接**。
3. **宿主机怪癖库（`falcon-rules/device-quirks.json`）**：记录特定宿主机内核/芯片的已知底层缺陷与自动安全降级策略。
4. **标准真机一致性模板（`falcon-rules/profiles/*.json`）**：公开机型硬件参数联动模板（严禁包含任何真实个人设备的 IMEI/序列号/隐私数据）。

## 4.2 OEM 适配规则 JSON 标准示例

```json
{
  "schema": "falcon-rom-rule-v1",
  "rule_id": "hyperos_2_a15_generic",
  "oem_family": "hyperos",
  "display_name": "Xiaomi HyperOS 2.0 (Android 15)",
  "maintainer_github": "@your_handle",
  "match": {
    "min_sdk": 35,
    "max_sdk": 35,
    "prop_contains": {
      "ro.mi.os.version.name": "OS2.0"
    }
  },
  "partitions": {
    "required": ["system", "product", "system_ext"],
    "optional_oem_ext": ["mi_ext"]
  },
  "setup_wizard_pkg": "com.android.provision",
  "seal_phone_injection": true,
  "stub_hal_services": [
    "vendor.xiaomi.hardware.misys.IMiSys/default",
    "vendor.xiaomi.hardware.mlipay.IMlipayService/default"
  ],
  "property_overrides": {
    "persist.sys.miui_optimization": "true"
  },
  "verified_hosts": ["Snapdragon 8 Elite (API 35-37)", "Snapdragon 778G (API 34)"],
  "known_issues": ["首次启动 AOT 约需 90 秒，请勿强杀"]
}
```

## 4.3 社区成员参与 ROM 适配市场的标准流程

1. **导入并收集证据**：在 Falcon 客户端导入你手头的固件包，开启“适配诊断模式”执行隔离试启动，导出脱敏后的 `rom-inventory.json` 与 `flc-start-failure.log`。
2. **编写或微调规则**：Fork `falcon-rules` 仓库，在对应目录新增/修改 JSON 规则文件，在客户端「本地加载规则」验证能稳定进入桌面且核心功能正常。
3. **提交 PR 接受自动化校验**：发起 Pull Request，GitHub Actions `rules-validate.yml` 会自动校验 JSON Schema、字段合法性、是否包含违规版权直链或隐私敏感字段。
4. **合并与全网推送**：维护者复核通过并合并后，所有 Falcon 客户端即可在「适配市场」内实时同步到你的规则，并在规则详情页永久展示你的 GitHub 署名。

---

# 第五部分：参与 Falcon 核心项目的工程要求与贡献规范

## 5.1 协议、合规与安全铁律

* **许可证合规**：向主仓库提交代码默认按 `GPLv3` 开源，并需在 Commit 中签署 DCO（`git commit -s` 附带 `Signed-off-by`）；向 `falcon-rules` 提交规则按 `MIT` 开源。
* **中立纯粹定位**：所有代码、注释与 PR 描述统一使用**“标准真机一致性（Standard Device Conformance）”**与**“沙箱隔离（Sandbox Isolation）”**等中立技术术语，**严禁提交针对任何特定商业软件的硬编码对抗逻辑或黑产灰产功能**。
* **动态去特征化铁律**：核心引擎层严禁硬编码可被静态枚举的固定 Socket 名、共享内存名或全局路径，必须经由 `flc_runtime_nonce` 派生。
* **零闭源与零遥测**：严禁引入任何闭源 `.so` 预编译二进制或第三方数据采集/广告 SDK；所有依赖必须可从源码公开复现编译。
* **安全边界**：任何涉及宿主机文件共享、Recovery 刷入或 Shizuku 命令执行的代码，必须通过路径规范化防穿越（`../`）、文件大小/条目预算限制与白名单索引校验；发现沙箱逃逸漏洞请勿公开提 Issue，按 `SECURITY.md` 私密上报。

## 5.2 代码与命名规范

| 语言 / 模块 | 标准与格式化工具 | 命名与架构硬性要求 |
| :--- | :--- | :--- |
| **C17 (`falcon-core`, `falcon-rom`, `falcon-guest`)** | ISO C17 · `clang-format` (Google 风格衍生，4 空格缩进) · `-Wall -Wextra -Werror` | 全部公开符号以 `flc_` 开头、宏以 `FLC_` 开头；Guest 进程内逻辑严禁私自 `pthread_create` 后台线程；所有页对齐必须调用 `FLC_PAGE_ALIGN_UP()`，严禁写死 `4096`。 |
| **C++20 / Rust (`falcon-gfx`)** | C++20 / Rust 2021 · `clang-format` / `rustfmt` + `clippy` | 零拷贝路径严禁引入隐式全帧 CPU 拷贝；必须兼容 Vulkan AHB 与 GLES 直译双路径降级。 |
| **Kotlin (`falcon-app`)** | Kotlin 2.x · Jetpack Compose · `ktlint` / `detekt` | 类名统一 `Flc` 前缀；严禁在主线程执行磁盘/解包/Binder 阻塞操作；所有状态流统一使用 `StateFlow`；网络层严禁重写不安全的 `HostnameVerifier`。 |

## 5.3 Git 工作流与 PR 准入门槛

1. **分支模型**：`main` 为受保护稳定主干，所有开发从 `main` 切出 `feat/<topic>`、`fix/<topic>`、`perf/<topic>` 分支。
2. **提交信息规范（Conventional Commits）**：
   * 格式：`<type>(<scope>): <subject>`
   * 示例：`feat(binderd): implement per-client mmap zero-copy transport`、`fix(fastpath): align ARMv9 BTI landing pads in libc patcher`
3. **PR 合并强制门禁（CI Gates）**：
   * 全部 C/C++/Rust/Kotlin 静态检查与单元测试通过；
   * 4KB 页与 16KB 页链接对齐检查（`readelf -l` 验证 `LOAD` 段 16KB 对齐）通过；
   * 涉及核心引擎或反检测修改的 PR，必须附带在至少一台 Android 14+ 真机上的基准耗时对比（确保额外性能损耗符合预算）。

---

# 第六部分：分阶段 MVP 研发路线图

| 阶段 | 里程碑目标 | 核心交付物 | 验收标准（DoD） |
| :--- | :--- | :--- | :--- |
| **Phase 0** | 跨品牌真机探针与基线摸底 | `flc_probe`（C17 + CMake）+ `device-quirks.json` | 在多代骁龙/天玑 Android 10–17 真机上跑通，精准输出页大小、BTI/PAC、Seccomp 嵌套动作与 Vulkan/AHB 能力。 |
| **Phase 1** | 最小可启动闭环（纯 ARM64 GSI） | `falcon-core`（Per-Slot Fastpath + Seccomp + 零拷贝 `binderd` + VFS）+ `flc_guest_init` | 免 Root 宿主机点亮 Android 14–17 标准 AOSP GSI 进入桌面；纯 CPU 损耗 <10%；无宿主机路径泄露。 |
| **Phase 2** | 协议级 KSU 与真机一致性层 | `flc_ksu`（双协议 + 宿主控制台 + Zygisk）+ `flc_conformance` + `flc_procfs` + `flc_clock` | 宿主机一键授权 Root，Guest 零 `su`/零管理器；全参数自定义生效；通过主流环境一致性与 Native 映射复核，额外损耗 <=2%。 |
| **Phase 3** | OEM 全固件适配与 Recovery v3 | `falcon-rom` 全格式拆包 + Setup RRO + PhoneInjection + 契约扫描 + Recovery v3 | 成功开机首批社区适配的 HyperOS / OneUI / MagicOS 固件；Recovery 断电无损回滚与卡开机一键救砖通过回归。 |
| **Phase 4** | 零拷贝图形、三态外设与融合模式 | `falcon-gfx` + 三态外设 + GPX 回放 + 融合多任务 + 隐身真后台 + 悬浮窗 + 阅后即焚 | 60/120Hz 零拷贝流畅运行；融合模式独立图标与多任务卡片就位；隐身真后台零前台丢失感知；关闭后自动冻结并 `madvise` 压缩内存。 |
| **Phase 5** | 开源首发与社区市场上线 | `ci-build-release.yml` + `crash-symbolize.yml` + `falcon-rules` 市场客户端 | 公开可复现构建上线，提交崩溃 Issue 2 分钟内自动符号化回复，正式发布 `Falcon v0.1.0-alpha`。 |