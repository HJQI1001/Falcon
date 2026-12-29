/* Falcon M3-0b: 多后端抽象虚表与后端准入决策（C17，零外部依赖） */
#ifndef FLC_BACKEND_H
#define FLC_BACKEND_H

#include <stdint.h>
#include <string.h>
#include "falcon/flc_probe.h"

/* 后端类型枚举（PHASE3_ARCH.md §4.2） */
typedef enum {
    FLC_BACKEND_ULX_C17        = 0,  /* 默认主线：纯 C17 ULX + Seccomp-BPF + binderd */
    FLC_BACKEND_GVISOR_SYSTRAP = 1   /* 双引擎高兼容后端：Apache-2.0 gVisor systrap */
} flc_backend_kind_e;

/* 启动模式枚举 */
typedef enum {
    FLC_BACKEND_BOOT_NORMAL   = 0,   /* 常规 Guest 启动 */
    FLC_BACKEND_BOOT_SELFTEST = 1    /* 沙箱内隔离自检模式 */
} flc_backend_boot_mode_e;

/* 后端准入/回落原因码 */
typedef enum {
    FLC_BACKEND_REASON_DEFAULT_ULX      = 0,
    FLC_BACKEND_REASON_GVISOR_SELECTED  = 1,
    FLC_BACKEND_REASON_FALLBACK_PAGE    = 2,
    FLC_BACKEND_REASON_FALLBACK_QUIRK   = 3,
    FLC_BACKEND_REASON_FALLBACK_MISSING = 4,
    FLC_BACKEND_REASON_FALLBACK_UNAUTH  = 5
} flc_backend_reason_e;

/* 后端选择结果快照 */
typedef struct flc_backend_decision {
    flc_backend_kind_e   requested;
    flc_backend_kind_e   selected;
    flc_backend_reason_e reason;
} flc_backend_decision_t;

typedef struct flc_backend_ctx flc_backend_ctx_t;

/* 统一多后端虚表（PHASE3_ARCH.md §4.2） */
typedef struct flc_backend_ops {
    flc_backend_kind_e kind;
    int  (*init)(flc_backend_ctx_t **out, const char *instance_dir, const flc_host_caps_t *caps);
    int  (*start_guest)(flc_backend_ctx_t *ctx, int boot_mode);
    int  (*pause_guest)(flc_backend_ctx_t *ctx);
    int  (*resume_guest)(flc_backend_ctx_t *ctx);
    int  (*stop_guest)(flc_backend_ctx_t *ctx, uint32_t timeout_ms);
    void (*destroy)(flc_backend_ctx_t *ctx);
} flc_backend_ops_t;

/* 解析启动参数或 Intent 传入的后端名；未知值一律归为默认 ULX */
static inline flc_backend_kind_e flc_backend_parse_name(const char *name) {
    if (!name || !*name) return FLC_BACKEND_ULX_C17;
    if (strcmp(name, "gvisor") == 0 || strcmp(name, "gvisor_systrap") == 0) {
        return FLC_BACKEND_GVISOR_SYSTRAP;
    }
    return FLC_BACKEND_ULX_C17;
}

/* 后端类型可读名称 */
static inline const char *flc_backend_kind_name(flc_backend_kind_e kind) {
    return (kind == FLC_BACKEND_GVISOR_SYSTRAP) ? "gvisor" : "ulx";
}

/* 准入/回落原因可读名称 */
static inline const char *flc_backend_reason_name(flc_backend_reason_e reason) {
    switch (reason) {
    case FLC_BACKEND_REASON_DEFAULT_ULX:      return "default_ulx";
    case FLC_BACKEND_REASON_GVISOR_SELECTED:  return "gvisor_selected";
    case FLC_BACKEND_REASON_FALLBACK_PAGE:    return "fallback_page_size";
    case FLC_BACKEND_REASON_FALLBACK_QUIRK:   return "fallback_quirk_blocked";
    case FLC_BACKEND_REASON_FALLBACK_MISSING: return "fallback_binary_missing";
    case FLC_BACKEND_REASON_FALLBACK_UNAUTH:  return "fallback_unauth";
    default:                                 return "unknown";
    }
}

/* 纯函数后端准入判断：默认 ULX；gVisor 需显式授权、产物就位、4KB 页且未命中高危怪癖 */
static inline flc_backend_decision_t flc_backend_select(flc_backend_kind_e requested,
                                                      const flc_host_caps_t *caps,
                                                      int gvisor_bin_present,
                                                      int allow_experimental) {
    flc_backend_decision_t d;
    d.requested = requested;
    d.selected = FLC_BACKEND_ULX_C17;
    d.reason = FLC_BACKEND_REASON_DEFAULT_ULX;
    if (requested != FLC_BACKEND_GVISOR_SYSTRAP) {
        return d;
    }
    if (!allow_experimental) {
        d.reason = FLC_BACKEND_REASON_FALLBACK_UNAUTH;
        return d;
    }
    if (!gvisor_bin_present) {
        d.reason = FLC_BACKEND_REASON_FALLBACK_MISSING;
        return d;
    }
    if (!caps || caps->host_page_size != 4096u /* FLC_ALLOW: gVisor arm64 4KB 页准入判断 */) {
        d.reason = FLC_BACKEND_REASON_FALLBACK_PAGE;
        return d;
    }
    if (caps->quirk_blocked_aggressive != 0u) {
        d.reason = FLC_BACKEND_REASON_FALLBACK_QUIRK;
        return d;
    }
    d.selected = FLC_BACKEND_GVISOR_SYSTRAP;
    d.reason = FLC_BACKEND_REASON_GVISOR_SELECTED;
    return d;
}

#endif
