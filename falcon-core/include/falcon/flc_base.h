/* Falcon: 页对齐宏与统一错误码（架构 3.1 节原文） */
#ifndef FLC_BASE_H
#define FLC_BASE_H
#include <stddef.h>
#include <stdint.h>
#if defined(__linux__) || defined(__ANDROID__)
#include <linux/limits.h>
#else
#include <limits.h>
#endif

/* 页大小：进程启动时写一次。bionic 进程: (size_t)sysconf(_SC_PAGESIZE)；
 * freestanding 的 ulx stub: 读自身 auxv AT_PAGESZ（与 bionic sysconf 同源）。 */
extern size_t g_pc_host_page_size;

#define FLC_PAGE_ALIGN_DOWN(v) ((uintptr_t)(v) & ~((uintptr_t)g_pc_host_page_size - 1u))
#define FLC_PAGE_ALIGN_UP(v)   FLC_PAGE_ALIGN_DOWN((uintptr_t)(v) + g_pc_host_page_size - 1u)
#define FLC_PATH_MAX PATH_MAX
#define FLC_PROTO_VERSION 1u
#define FLC_CLOAK_RESERVE 256 /* 高槽位隐藏 FD 保留区大小，覆盖 FLC_CLOAK_DYNAMIC 最大偏移 128 与动态槽位 */

typedef enum flc_err {
    FLC_OK = 0,
    FLC_E_SYS = -1,        /* 系统调用失败，附带 -errno */
    FLC_E_NOMEM = -2,
    FLC_E_ELF = -3,        /* 非法/不支持的 ELF */
    FLC_E_INTERP = -4,     /* linker64 缺失 */
    FLC_E_PROTO = -5,      /* IPC 帧版本/长度错误 */
    FLC_E_NOSLOT = -6,     /* 定长表已满 */
    FLC_E_NOENT = -7,
    FLC_E_PERM = -8,
    FLC_E_DEAD = -9,       /* 对端进程已退出 */
    FLC_E_TIMEOUT = -10,
    FLC_E_ALIGN = -11      /* 16KB 段对齐或同页 W+X 权限冲突 */
} flc_err_t;

#if !__STDC_HOSTED__
#else
#include <unistd.h>
static inline void flc_page_init(void) { g_pc_host_page_size = (size_t)sysconf(_SC_PAGESIZE); }
#endif
#endif
