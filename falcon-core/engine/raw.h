/* Falcon 引擎内部头：trampoline 原型、raw syscall 内联封装、引擎全局状态。
 * 引擎是 freestanding 的：不得调用任何 libc 函数，不得使用 __thread。 */
#ifndef FLC_ENGINE_RAW_H
#define FLC_ENGINE_RAW_H
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/mman.h>
#include <asm/unistd.h>
#include <linux/errno.h>
#include <linux/fcntl.h>
#include <linux/stat.h>
#include "falcon/flc_base.h"
#include "falcon/flc_sc.h"
#include "falcon/flc_vpid_ops.h"

/* 唯一允许发 svc 的入口，位于 flc_tramp 段，过滤器按该段放行 */
long flc_raw_syscall6(long nr, long a, long b, long c, long d, long e, long f);
#define flc_sys0(n)                flc_raw_syscall6((n), 0, 0, 0, 0, 0, 0)
#define flc_sys1(n, a)             flc_raw_syscall6((n), (long)(a), 0, 0, 0, 0, 0)
#define flc_sys2(n, a, b)          flc_raw_syscall6((n), (long)(a), (long)(b), 0, 0, 0, 0)
#define flc_sys3(n, a, b, c)       flc_raw_syscall6((n), (long)(a), (long)(b), (long)(c), 0, 0, 0)
#define flc_sys4(n, a, b, c, d)    flc_raw_syscall6((n), (long)(a), (long)(b), (long)(c), (long)(d), 0, 0)
#define flc_sys5(n, a, b, c, d, e) flc_raw_syscall6((n), (long)(a), (long)(b), (long)(c), (long)(d), (long)(e), 0)
#define flc_sys6(n, a, b, c, d, e, f) \
    flc_raw_syscall6((n), (long)(a), (long)(b), (long)(c), (long)(d), (long)(e), (long)(f))
#define flc_is_err(r) ((unsigned long)(r) >= (unsigned long)-4095L) /* FLC_ALLOW:内核错误码上界，非页大小 */

/* SIGSYS 回调里的大缓冲按调用单独映射：线程安全、异步信号安全，且不占信号栈 */
static inline void *flc_scratch_alloc(size_t n) {
    long m = flc_sys6(__NR_mmap, 0, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    return flc_is_err(m) ? 0 : (void *)m;
}
static inline void flc_scratch_free(void *p, size_t n) { flc_sys2(__NR_munmap, p, n); }

/* ---- libc_min.c ---- */
void *memcpy(void *d, const void *s, size_t n);
void *memmove(void *d, const void *s, size_t n);
void *memset(void *d, int c, size_t n);
int memcmp(const void *a, const void *b, size_t n);
size_t strlen(const char *s);
int strcmp(const char *a, const char *b);
int strncmp(const char *a, const char *b, size_t n);
char *strchr(const char *s, int c);
char *strstr(const char *h, const char *n);
size_t flc_strlcpy(char *d, const char *s, size_t cap);
/* 定长字符串拼接器：溢出时置 overflow，内容始终以 NUL 结尾 */
typedef struct flc_sb { char *buf; size_t cap, len; int overflow; } flc_sb_t;
void flc_sb_init(flc_sb_t *sb, char *buf, size_t cap);
void flc_sb_str(flc_sb_t *sb, const char *s);
void flc_sb_mem(flc_sb_t *sb, const void *s, size_t n);
void flc_sb_u64(flc_sb_t *sb, uint64_t v);
void flc_sb_i64(flc_sb_t *sb, int64_t v);
int flc_parse_u64(const char *s, uint64_t *out, const char **end); /* 成功返回 1 */
int flc_has_prefix_dir(const char *path, const char *dir);         /* path == dir 或 dir/... */

/* ---- 引擎全局状态（每进程一份，fork 复制、execve 后由 ulx 重建） ---- */
#define FLC_ENGINE_STR 512
#define FLC_NGROUPS 32
typedef struct flc_engine {
    char root[FLC_ENGINE_STR];       /* 宿主侧 Guest rootfs 绝对路径，无尾斜杠 */
    size_t root_len;
    char run_dir[FLC_ENGINE_STR];    /* files/run */
    char ulx[FLC_ENGINE_STR];        /* nativeLibraryDir/libfalcon_ulx.so */
    char exe[FLC_PATH_MAX];          /* 本进程 Guest 可执行文件路径 */
    int cloak_base;
    int vpid_fd;
    flc_vpid_table_t *vpid;
    int self_slot;
    uint32_t host_uid;
    uint32_t ruid, euid, suid, fsuid;
    uint32_t rgid, egid, sgid, fsgid;
    uint32_t ngroups, groups[FLC_NGROUPS];
    int filter_on;                  /* 0 仅用于 --no-filter 自测 */
    int debuggable;                 /* 1 仅 debuggable 包允许测试开关 */
} flc_engine_t;
extern flc_engine_t g_flc;

/* 路径缓冲池：handler 栈紧张，PATH_MAX 级缓冲一律从静态池按 CAS 申请 */
typedef struct flc_pathbuf {
    char a[FLC_PATH_MAX];   /* 解析后的 Guest 路径 */
    char b[FLC_PATH_MAX];   /* 宿主路径 */
    char c[FLC_PATH_MAX];   /* 解析过程中的剩余串 */
    char d[FLC_PATH_MAX];   /* 临时 */
} flc_pathbuf_t;
flc_pathbuf_t *flc_buf_get(void);
void flc_buf_put(flc_pathbuf_t *b);
void flc_buf_reset_after_fork(void);

/* ---- path.c ---- */
enum flc_path_kind {
    FLC_PK_ROOT = 0, /* rootfs 内普通文件 */
    FLC_PK_HOST,     /* 直通宿主 / 映射到 files/run */
    FLC_PK_PROC,
    FLC_PK_SELINUX,
    FLC_PK_BINDER,
    FLC_PK_HWBINDER,
    FLC_PK_VNDBINDER,
    FLC_PK_ASHMEM,
    FLC_PK_FB
};
/* follow: 是否跟随最后一级符号链接。成功返回 0：a=Guest 绝对路径，b=宿主路径 */
int flc_path_resolve(long dirfd, const char *path, int follow, flc_pathbuf_t *pb, int *kind);
int flc_path_resolve_ex(long dirfd, const char *path, int follow, flc_pathbuf_t *pb, int *kind, int for_write);
/* 宿主路径 -> Guest 路径（去掉 rootfs 前缀，/proc 数字段换回 vpid） */
void flc_path_to_guest(const char *host, char *out, size_t cap);
int flc_fd_guest_path(long fd, char *out, size_t cap);
long flc_path_syscall(long nr, const uint64_t a[6]);
long flc_sys_openat(long dirfd, const char *path, long flags, long mode);
long flc_sys_socketaddr(long nr, const uint64_t a[6]);

/* ---- procfs.c / proc_sanitize.c ---- */
long flc_proc_open(const char *guest, long flags, long mode);
int flc_proc_map_path(const char *guest, char *out, size_t cap); /* /proc/<vpid>/.. -> 宿主 /proc 路径 */
long flc_proc_readlink(const char *guest, char *out, size_t cap); /* 返回长度、-errno 或 1<<30=走默认 */
#define FLC_PASS_DEFAULT (1L << 30)
long flc_proc_getdents(long fd, void *ubuf, size_t count);
void flc_proc_open_stat_prepare(flc_pathbuf_t *pb);
void flc_proc_fix_stat(const char *guest, uint32_t *uid, uint32_t *gid);
long flc_memfd_from(const void *data, size_t n, long flags);
long flc_shm_engine(const char *name, long flags);
long flc_sys_uname(void *ubuf);
long flc_proc_open_mounts(int is_mountinfo, long flags);
long flc_proc_open_cmdline(long flags);
long flc_proc_open_version(long flags);
struct stat;
long flc_proc_synth_global_stat(const char *guest, struct stat *st);
long flc_proc_synth_global_statx(const char *guest, struct statx *sx);

/* ---- selinuxfs.c ---- */
long flc_selinux_open(const char *guest, const char *host, long flags, long mode);
long flc_selinux_attr_current(int32_t vpid, long flags);

/* ---- cred.c ---- */
long flc_cred_syscall(long nr, const uint64_t a[6]);
void flc_cred_from_slot(void);
void flc_cred_grant_ksu(uint32_t target_uid, uint32_t target_gid);

/* ---- proc.c ---- */
long flc_sys_clone(const uint64_t a[6], void *uc);
long flc_proc_syscall(long nr, const uint64_t a[6], void *uc);
long flc_sys_execve(const char *path, char *const argv[], char *const envp[], void *uc);
uint64_t flc_host_starttime(int32_t host_pid);
int32_t flc_self_vpid(void);
int32_t flc_host_of_vpid(int32_t vpid); /* 校验 starttime；找不到返回 0 */

/* ---- binder_client.c ---- */
long flc_binder_open_domain(long flags, uint32_t domain);
long flc_binder_ioctl(long fd, unsigned long cmd, void *arg);
long flc_binder_mmap(const uint64_t a[6]);
int flc_binder_is_fd(long fd);
void flc_binder_after_fork(void);
long flc_fb_open(long flags);

/* ---- ashmem.c ---- */
long flc_ashmem_open(long flags);
long flc_ashmem_ioctl(long fd, unsigned long cmd, void *arg);
void flc_ashmem_after_fork(void);

/* ---- overlay.c ---- */
void flc_overlay_init(void);
void flc_overlay_reload(void);
void flc_overlay_after_fork(void);
int  flc_overlay_active(void);
int  flc_overlay_strip_host_prefix(const char *host, char *out, size_t cap);
int  flc_overlay_resolve_host(const char *guest_path, char *host_out, size_t cap, int *out_layer);
int  flc_overlay_prepare_open_write(const char *guest_path, long flags, char *host_out, size_t cap);
int  flc_overlay_prepare_create(const char *guest_path, char *host_out, size_t cap);
long flc_overlay_unlinkat(const char *guest_path, long flags);
long flc_overlay_rename(const char *old_guest, const char *new_guest, long flags);
void flc_overlay_on_fd_open(long fd, const char *guest_path);
int  flc_overlay_dirfd_guest_path(long fd, char *out, size_t cap);
long flc_overlay_getdents64(long fd, void *ubuf, size_t count);
int  flc_overlay_should_filter_maps(void);
int  flc_overlay_hide_maps_line(const char *line, size_t len);

/* ---- ksu_trap.c ---- */
void flc_ksu_init(void);
void flc_ksu_after_fork(void);
int  flc_ksu_is_fd(long fd);
long flc_ksu_ioctl(long fd, unsigned long cmd, void *arg);
long flc_ksu_reboot(const uint64_t a[6]);
long flc_ksu_prctl(const uint64_t a[6]);

/* ---- meta_hook.c ---- */
void flc_meta_init(void);
void flc_meta_after_fork(void);
void flc_meta_apply_stat(const char *guest_path, uint32_t *uid, uint32_t *gid,
                        uint32_t *mode, uint64_t *rdev);
void flc_meta_apply_statx(const char *guest_path, struct statx *sx);
long flc_meta_on_chmod(const char *guest_path, const char *host_path, uint32_t mode);
long flc_meta_on_chown(const char *guest_path, const char *host_path, uint32_t uid, uint32_t gid);
long flc_meta_on_mknod(const char *guest_path, const char *host_path, uint32_t mode, uint64_t rdev);
void flc_meta_on_unlink(const char *guest_path);
void flc_meta_on_rename(const char *old_guest, const char *new_guest);
long flc_meta_xattr(long nr, const char *guest_path, const char *host_path,
                   const uint64_t a[6], int is_fd);

/* ---- fdcloak.c ---- */
long flc_cloak_fd(long fd);    /* 搬到高槽位（不带 CLOEXEC，execve 后仍有效）并关闭原 fd，返回新 fd 或 -errno */
void flc_uncloak_close(long fd);
long flc_cloak_guard(long nr, const uint64_t a[6]);

/* ---- net_filter.c ---- */
long flc_net_socket(const uint64_t a[6]);
long flc_net_getsockopt(const uint64_t a[6]);
long flc_net_recvfrom(const uint64_t a[6]);
long flc_net_recvmsg(const uint64_t a[6]);

#endif
