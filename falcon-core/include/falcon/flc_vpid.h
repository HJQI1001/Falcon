/* Falcon: 虚拟 PID 共享表布局（架构 3.1 节原文） */
#ifndef FLC_VPID_H
#define FLC_VPID_H
#include <stdatomic.h>
#include <stdint.h>
#include "flc_poly.h"

#define FLC_VPID_SLOTS 1024u
#define FLC_VPID_MAGIC FLC_POLY_VPID_MAGIC /* 运行时多态 VPID 表魔数 */

enum flc_vpid_state { FLC_VP_FREE = 0, FLC_VP_RESERVED = 1, FLC_VP_LIVE = 2, FLC_VP_ZOMBIE = 3 };

typedef struct flc_vpid_entry {
    _Atomic uint32_t state;      /* enum flc_vpid_state，写字段后 release 置 LIVE */
    int32_t  vpid;               /* 单调递增，Guest init = 1，不复用 */
    int32_t  host_pid;           /* 主线程 tid == pid */
    int32_t  vppid;
    int32_t  vpgid, vsid;
    uint32_t vuid, vgid;         /* 默认 2000(shell)；servicemanager 1000 */
    uint64_t host_starttime;     /* /proc/<pid>/stat 第 22 字段，识别宿主 PID 复用 */
    int32_t  exit_status;
    uint32_t reserved;
    char     guest_exe[192];     /* 供 /proc/<vpid>/exe、cmdline 合成；超长截断 */
} flc_vpid_entry_t;

typedef struct flc_vpid_table {   /* memfd，MAP_SHARED，所有 Guest 进程 + 监督进程 */
    uint32_t magic, version;
    _Atomic int32_t  next_vpid;
    _Atomic uint32_t live_count;
    _Atomic uint64_t total_alloc, total_release;
    flc_vpid_entry_t e[FLC_VPID_SLOTS];
} flc_vpid_table_t;
#endif
