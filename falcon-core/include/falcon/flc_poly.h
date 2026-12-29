/* Falcon M5-1a: 编译期多态运行时常量入口与静态约束。
 * 若构建目录存在 CMake 生成的 flc_build_poly.h 则优先引入；
 * 否则回退到基线默认值，保证独立 C17 单测与工具零依赖编译。
 * 磁盘持久化魔数与外部 UAPI/KSU 常量严禁纳入本文件进行多态化。 */
#ifndef FLC_POLY_H
#define FLC_POLY_H

#if defined(__has_include)
#if __has_include("flc_build_poly.h")
#include "flc_build_poly.h"
#endif
#endif

#ifndef FLC_POLY_GENERATED
#define FLC_POLY_GENERATED     0
#endif
#ifndef FLC_POLY_FINGERPRINT
#define FLC_POLY_FINGERPRINT   "default000000000"
#endif

/* 运行时 IPC 魔数默认回退值 */
#ifndef FLC_POLY_CTL_MAGIC
#define FLC_POLY_CTL_MAGIC     0x4C544350u /* "PCTL" */
#endif
#ifndef FLC_POLY_GPU_MAGIC
#define FLC_POLY_GPU_MAGIC     0x55504750u /* "PGPU" */
#endif
#ifndef FLC_POLY_HW_MAGIC
#define FLC_POLY_HW_MAGIC      0x57484350u /* "PCHW" */
#endif
#ifndef FLC_POLY_RING_MAGIC
#define FLC_POLY_RING_MAGIC    0x474E5250u /* "PRNG" */
#endif
#ifndef FLC_POLY_VPID_MAGIC
#define FLC_POLY_VPID_MAGIC    0x44495056u /* "VPID" */
#endif
#ifndef FLC_POLY_BW_MAGIC
#define FLC_POLY_BW_MAGIC      0x52444250u /* "PBDR" */
#endif
#ifndef FLC_POLY_FB_MAGIC
#define FLC_POLY_FB_MAGIC      0x31424650u /* "PFB1" */
#endif

/* 运行时 Unix Socket 基名默认回退值（logdw 与 kumquat-gpu-0 保持标准名不变） */
#ifndef FLC_POLY_SOCK_CTL
#define FLC_POLY_SOCK_CTL      "ctl.sock"
#endif
#ifndef FLC_POLY_SOCK_BINDERD
#define FLC_POLY_SOCK_BINDERD  "binderd.sock"
#endif
#ifndef FLC_POLY_SOCK_GPU_OUT
#define FLC_POLY_SOCK_GPU_OUT  "gpu_out.sock"
#endif
#ifndef FLC_POLY_SOCK_GPU
#define FLC_POLY_SOCK_GPU      "flc_gpu"
#endif
#ifndef FLC_POLY_SOCK_HW
#define FLC_POLY_SOCK_HW       "flc_hw"
#endif

/* Cloaked FD 动态槽位起始偏移（区间 [8, 128]，前 8 槽预留给固定用途） */
#ifndef FLC_POLY_CLOAK_DYNAMIC
#define FLC_POLY_CLOAK_DYNAMIC 8
#endif

/* 内部引导环境变量名（仅 flc_guest_init 与 flc_testservice 内部传递） */
#ifndef FLC_POLY_ENV_NONCE
#define FLC_POLY_ENV_NONCE     "FLC_NONCE"
#endif

/* 静态约束：范围检查、非保留值、两两互异及严禁撞击冻结磁盘/UAPI 魔数 */
_Static_assert(FLC_POLY_CLOAK_DYNAMIC >= 8 && FLC_POLY_CLOAK_DYNAMIC <= 128,
               "FLC_POLY_CLOAK_DYNAMIC out of [8, 128]");

#define FLC_POLY_CHECK_MAGIC(m, name)                                                         \
    _Static_assert((m) != 0u && (m) != 0xFFFFFFFFu && (m) != 0x12345678u,                    \
                   name " must not use reserved value");                                     \
    _Static_assert((m) != 0x50434D57u && (m) != 0x50434D44u &&                               \
                   (m) != 0xED26FF3Au && (m) != 0xE0F5E1E2u &&                               \
                   (m) != 0xFEE1DEADu && (m) != 0x28121969u,                                 \
                   name " must not collide with frozen magic")

FLC_POLY_CHECK_MAGIC(FLC_POLY_CTL_MAGIC,  "FLC_POLY_CTL_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_GPU_MAGIC,  "FLC_POLY_GPU_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_HW_MAGIC,   "FLC_POLY_HW_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_RING_MAGIC, "FLC_POLY_RING_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_VPID_MAGIC, "FLC_POLY_VPID_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_BW_MAGIC,   "FLC_POLY_BW_MAGIC");
FLC_POLY_CHECK_MAGIC(FLC_POLY_FB_MAGIC,   "FLC_POLY_FB_MAGIC");

_Static_assert(FLC_POLY_CTL_MAGIC != FLC_POLY_GPU_MAGIC &&
               FLC_POLY_CTL_MAGIC != FLC_POLY_HW_MAGIC &&
               FLC_POLY_CTL_MAGIC != FLC_POLY_RING_MAGIC &&
               FLC_POLY_CTL_MAGIC != FLC_POLY_VPID_MAGIC &&
               FLC_POLY_CTL_MAGIC != FLC_POLY_BW_MAGIC &&
               FLC_POLY_CTL_MAGIC != FLC_POLY_FB_MAGIC &&
               FLC_POLY_GPU_MAGIC != FLC_POLY_HW_MAGIC &&
               FLC_POLY_GPU_MAGIC != FLC_POLY_RING_MAGIC &&
               FLC_POLY_GPU_MAGIC != FLC_POLY_VPID_MAGIC &&
               FLC_POLY_GPU_MAGIC != FLC_POLY_BW_MAGIC &&
               FLC_POLY_GPU_MAGIC != FLC_POLY_FB_MAGIC &&
               FLC_POLY_HW_MAGIC  != FLC_POLY_RING_MAGIC &&
               FLC_POLY_HW_MAGIC  != FLC_POLY_VPID_MAGIC &&
               FLC_POLY_HW_MAGIC  != FLC_POLY_BW_MAGIC &&
               FLC_POLY_HW_MAGIC  != FLC_POLY_FB_MAGIC &&
               FLC_POLY_RING_MAGIC != FLC_POLY_VPID_MAGIC &&
               FLC_POLY_RING_MAGIC != FLC_POLY_BW_MAGIC &&
               FLC_POLY_RING_MAGIC != FLC_POLY_FB_MAGIC &&
               FLC_POLY_VPID_MAGIC != FLC_POLY_BW_MAGIC &&
               FLC_POLY_VPID_MAGIC != FLC_POLY_FB_MAGIC &&
               FLC_POLY_BW_MAGIC  != FLC_POLY_FB_MAGIC,
               "runtime IPC magics must be pairwise distinct");

#endif
