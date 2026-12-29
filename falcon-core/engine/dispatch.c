/* Falcon M3: nr -> 子系统分发；路径缓冲池 */
#include <ucontext.h>
#include "raw.h"

flc_engine_t g_flc;

/* ---- 路径缓冲池：静态槽位，CAS 申请，handler 可重入 ---- */
#define FLC_BUF_SLOTS 8
static flc_pathbuf_t g_bufs[FLC_BUF_SLOTS];
static _Atomic int g_buf_used[FLC_BUF_SLOTS];

flc_pathbuf_t *flc_buf_get(void) {
    for (;;) {
        for (int i = 0; i < FLC_BUF_SLOTS; i++) {
            int expect = 0;
            if (atomic_compare_exchange_strong(&g_buf_used[i], &expect, 1)) return &g_bufs[i];
        }
        /* 槽位全被占用只可能是同线程重入层数过多；让出 CPU 再试 */
        flc_sys4(__NR_sched_yield, 0, 0, 0, 0);
    }
}
void flc_buf_put(flc_pathbuf_t *b) {
    int i = (int)(b - g_bufs);
    if (i >= 0 && i < FLC_BUF_SLOTS) atomic_store(&g_buf_used[i], 0);
}
/* fork 后子进程里其他线程不存在，槽位全部归还 */
void flc_buf_reset_after_fork(void) {
    for (int i = 0; i < FLC_BUF_SLOTS; i++) atomic_store(&g_buf_used[i], 0);
}

/* 宿主 zygote 自带过滤器发出的 SIGSYS（cookie 不同）：默认 -ENOSYS，set*id 虚拟成功 */
long flc_host_filtered(long nr, const uint64_t a[6]) {
    switch (nr) {
    case __NR_setuid: case __NR_setgid: case __NR_setreuid: case __NR_setregid:
    case __NR_setresuid: case __NR_setresgid: case __NR_setgroups:
        return 0;
    case __NR_setfsuid: case __NR_setfsgid:
        return flc_cred_syscall(nr == __NR_setfsuid ? __NR_getuid : __NR_getgid, a);
    default:
        return -ENOSYS;
    }
}

long flc_dispatch(long nr, const uint64_t a[6], ucontext_t *uc) {
    switch (nr) {
    /* 路径虚拟化 */
    case FLC_NR_openat: case FLC_NR_newfstatat: case FLC_NR_fstat: case FLC_NR_statx:
    case FLC_NR_faccessat: case FLC_NR_faccessat2: case FLC_NR_readlinkat:
    case FLC_NR_getdents64: case FLC_NR_getcwd: case FLC_NR_chdir:
    case FLC_NR_inotify_add_watch: case FLC_NR_mknodat: case FLC_NR_mkdirat:
    case FLC_NR_unlinkat: case FLC_NR_symlinkat: case FLC_NR_linkat:
    case FLC_NR_renameat: case FLC_NR_renameat2: case FLC_NR_statfs:
    case FLC_NR_truncate: case FLC_NR_fchmod: case FLC_NR_fchmodat:
    case FLC_NR_fchown: case FLC_NR_fchownat:
    case FLC_NR_utimensat:
        return flc_path_syscall(nr, a);
    case FLC_NR_bind: case FLC_NR_connect:
        return flc_sys_socketaddr(nr, a);
    case FLC_NR_socket:
        return flc_net_socket(a);
    case FLC_NR_getsockopt:
        return flc_net_getsockopt(a);
    case FLC_NR_recvfrom:
        return flc_net_recvfrom(a);
    case FLC_NR_recvmsg:
        return flc_net_recvmsg(a);
    /* ashmem / binder / KSU 虚拟驱动 / libbinder 事务区 */
    case FLC_NR_ioctl:
        if (((uint32_t)a[1] & 0xff00u) == (0x77u << 8)) {
            return flc_ashmem_ioctl((long)a[0], (unsigned long)a[1], (void *)a[2]);
        }
        if (flc_ksu_is_fd((long)a[0])) {
            return flc_ksu_ioctl((long)a[0], (unsigned long)a[1], (void *)a[2]);
        }
        return flc_binder_ioctl((long)a[0], (unsigned long)a[1], (void *)a[2]);
    case FLC_NR_reboot:
        return flc_ksu_reboot(a);
    case FLC_NR_prctl:
        return flc_ksu_prctl(a);
    case FLC_NR_uname:
        return flc_sys_uname((void *)a[0]);
    case FLC_NR_mmap:
        return flc_binder_mmap(a);
    /* 进程与 vpid */
    case FLC_NR_clone:
        return flc_sys_clone(a, uc);
    case FLC_NR_execve:
        return flc_sys_execve((const char *)a[0], (char *const *)a[1], (char *const *)a[2], uc);
    case FLC_NR_getpid: case FLC_NR_gettid: case __NR_getppid:
    case FLC_NR_wait4: case FLC_NR_waitid: case FLC_NR_kill: case FLC_NR_tkill:
    case FLC_NR_tgkill: case FLC_NR_rt_sigqueueinfo: case FLC_NR_rt_tgsigqueueinfo:
    case __NR_getpgid: case __NR_getsid: case __NR_setpgid: case __NR_setsid:
        return flc_proc_syscall(nr, a, uc);
    /* cloaked fd 保护 */
    case FLC_NR_close: case FLC_NR_dup: case FLC_NR_dup3: case FLC_NR_fcntl:
        return flc_cloak_guard(nr, a);
    /* xattr 族：路径类改写后直通，fd 类直接直通 */
    default:
        if (nr >= FLC_NR_setxattr_first && nr <= FLC_NR_xattr_last) return flc_path_syscall(nr, a);
        if ((nr >= FLC_NR_setregid && nr <= FLC_NR_setfsgid) ||
            nr == __NR_getgroups || nr == __NR_setgroups ||
            (nr >= FLC_NR_getpid && nr <= FLC_NR_gettid))
            return flc_cred_syscall(nr, a);
        return -ENOSYS;
    }
}
