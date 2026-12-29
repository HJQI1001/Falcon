/* Falcon M3-1a: 纯用户态多层 OverlayFS（freestanding，零宿主挂载，高槽位快照 FD）。
 * 优先级栈：[模块 N ... 模块 1] -> [用户增量层] -> [只读基础层]。 */
#include <asm/unistd.h>
#include <linux/fcntl.h>
#include <sys/stat.h>
#include "raw.h"
#include "falcon/flc_overlay.h"

#define FLC_OVL_AT_FDCWD     (-100)
#define FLC_OVL_DIRFD_SLOTS  64
#define FLC_OVL_SESS_SLOTS   16
#define FLC_OVL_SNAP_CAP     131072u /* 目录快照上限 128 KiB */
#define FLC_OVL_NAMES_CAP    65536u  /* 已见/已掩盖文件名集合上限 64 KiB */
#define FLC_OVL_RAW_BUF_CAP  32768u  /* 单层 getdents64 临时缓冲 32 KiB */
#define FLC_OVL_COPY_BUF_CAP 8192u   /* 写时拷贝块大小 8 KiB */
#define FLC_OVL_CFG_CAP      32768u  /* 与 ctl_server/FlcModuleInstaller 统一的 overlay.cfg 上限 */

struct flc_ovl_dirent64 {
    uint64_t       d_ino;
    int64_t        d_off;
    unsigned short d_reclen;
    unsigned char  d_type;
    char           d_name[];
};

typedef struct flc_ovl_dirfd_ent {
    int      used;
    int      fd;
    uint64_t dev;
    uint64_t ino;
    char     guest_path[FLC_PATH_MAX];
} flc_ovl_dirfd_ent_t;

typedef struct flc_ovl_dir_sess {
    int      used;
    int      fd;
    uint64_t dev;
    uint64_t ino;
    uint32_t vuid;
    int      snap_cloaked_fd;
    size_t   snap_len;
    size_t   cursor;
    uint64_t last_use;
    char     guest_dir[FLC_PATH_MAX];
} flc_ovl_dir_sess_t;

/* 合并快照临时状态（通过 flc_scratch_alloc 分配，不占信号栈） */
typedef struct flc_ovl_merge_ws {
    char   snap[FLC_OVL_SNAP_CAP];
    size_t snap_len;
    int64_t next_off;
    char   seen[FLC_OVL_NAMES_CAP];
    size_t seen_len;
    char   wh[FLC_OVL_NAMES_CAP];
    size_t wh_len;
    char   raw[FLC_OVL_RAW_BUF_CAP];
    char   path_a[FLC_PATH_MAX];
    char   path_b[FLC_PATH_MAX];
} flc_ovl_merge_ws_t;

static flc_ovl_cfg_t g_ovl;
static _Atomic int g_ovl_lock;
static uint64_t g_ovl_tick;
static char g_ovl_cfg_path[FLC_ENGINE_STR + 32];
static int g_ovl_present;
static uint64_t g_ovl_ino;
static int64_t g_ovl_mtime_sec;
static int64_t g_ovl_mtime_nsec;
static int64_t g_ovl_size;
static flc_ovl_dirfd_ent_t g_dirfd_tab[FLC_OVL_DIRFD_SLOTS];
static flc_ovl_dir_sess_t g_ovl_dirs[FLC_OVL_SESS_SLOTS];

static void ovl_lock(void) {
    int expect = 0;
    while (!atomic_compare_exchange_weak(&g_ovl_lock, &expect, 1)) {
        expect = 0;
        flc_sys4(__NR_sched_yield, 0, 0, 0, 0);
    }
}

static void ovl_unlock(void) {
    atomic_store(&g_ovl_lock, 0);
}

static void clear_all_dir_sess_locked(void) {
    for (int i = 0; i < FLC_OVL_SESS_SLOTS; i++) {
        if (g_ovl_dirs[i].used && g_ovl_dirs[i].snap_cloaked_fd >= 0) {
            flc_uncloak_close(g_ovl_dirs[i].snap_cloaked_fd);
        }
        g_ovl_dirs[i].used = 0;
        g_ovl_dirs[i].snap_cloaked_fd = -1;
    }
}

static void ovl_load_locked(const struct stat *st, int present) {
    clear_all_dir_sess_locked();
    memset(&g_ovl, 0, sizeof(g_ovl));
    g_ovl_present = present;
    if (!present || !st) {
        g_ovl_ino = 0u;
        g_ovl_mtime_sec = 0;
        g_ovl_mtime_nsec = 0;
        g_ovl_size = 0;
        return;
    }
    g_ovl_ino = (uint64_t)st->st_ino;
    g_ovl_mtime_sec = (int64_t)st->st_mtim.tv_sec;
    g_ovl_mtime_nsec = (int64_t)st->st_mtim.tv_nsec;
    g_ovl_size = (int64_t)st->st_size;

    /* 超出统一上限时拒绝静默截断，保留空配置避免半生效 */
    if ((uint64_t)st->st_size >= FLC_OVL_CFG_CAP) return;
    long fd = flc_sys4(__NR_openat, FLC_OVL_AT_FDCWD, g_ovl_cfg_path, O_RDONLY | O_CLOEXEC, 0);
    if (fd < 0) return;
    char *buf = flc_scratch_alloc(FLC_OVL_CFG_CAP);
    if (!buf) {
        flc_sys1(__NR_close, fd);
        return;
    }
    size_t got = 0u;
    while (got < FLC_OVL_CFG_CAP - 1u) {
        long r = flc_sys3(__NR_read, fd, buf + got, FLC_OVL_CFG_CAP - 1u - got);
        if (r <= 0) break;
        got += (size_t)r;
    }
    char extra = 0;
    long over = flc_sys3(__NR_read, fd, &extra, 1u);
    flc_sys1(__NR_close, fd);
    if (over > 0) {
        flc_scratch_free(buf, FLC_OVL_CFG_CAP);
        return;
    }
    buf[got] = '\0';
    (void)flc_ovl_parse_cfg_text(buf, got, g_flc.root, &g_ovl);
    flc_scratch_free(buf, FLC_OVL_CFG_CAP);
}

/* 读取 <run_dir>/overlay.cfg 构建层优先级栈，并缓存路径与元数据供热重载检测 */
void flc_overlay_init(void) {
    memset(&g_ovl, 0, sizeof(g_ovl));
    g_ovl_cfg_path[0] = '\0';
    g_ovl_present = 0;
    g_ovl_ino = 0u;
    g_ovl_mtime_sec = 0;
    g_ovl_mtime_nsec = 0;
    g_ovl_size = 0;
    atomic_store(&g_ovl_lock, 0);
    if (!g_flc.run_dir[0] || !g_flc.root[0]) return;
    flc_sb_t sb;
    flc_sb_init(&sb, g_ovl_cfg_path, sizeof(g_ovl_cfg_path));
    flc_sb_str(&sb, g_flc.run_dir);
    flc_sb_str(&sb, "/overlay.cfg");
    if (sb.overflow) {
        g_ovl_cfg_path[0] = '\0';
        return;
    }
    struct stat st;
    int present = (flc_sys4(__NR_newfstatat, FLC_OVL_AT_FDCWD, g_ovl_cfg_path, &st, AT_SYMLINK_NOFOLLOW) == 0);
    ovl_lock();
    ovl_load_locked(&st, present);
    ovl_unlock();
}

/* 检测 overlay.cfg 变化并热重载（同时清空旧目录合并快照以免跨视角污染） */
void flc_overlay_reload(void) {
    if (!g_ovl_cfg_path[0]) return;
    struct stat st;
    int present = (flc_sys4(__NR_newfstatat, FLC_OVL_AT_FDCWD, g_ovl_cfg_path, &st, AT_SYMLINK_NOFOLLOW) == 0);
    if (present == g_ovl_present) {
        if (!present) return;
        if ((uint64_t)st.st_ino == g_ovl_ino &&
            (int64_t)st.st_mtim.tv_sec == g_ovl_mtime_sec &&
            (int64_t)st.st_mtim.tv_nsec == g_ovl_mtime_nsec &&
            (int64_t)st.st_size == g_ovl_size) {
            return;
        }
    }
    ovl_lock();
    /* 持锁后再核对一次，避免并发重复重载 */
    if (present != g_ovl_present ||
        (present && ((uint64_t)st.st_ino != g_ovl_ino ||
                     (int64_t)st.st_mtim.tv_sec != g_ovl_mtime_sec ||
                     (int64_t)st.st_mtim.tv_nsec != g_ovl_mtime_nsec ||
                     (int64_t)st.st_size != g_ovl_size))) {
        ovl_load_locked(&st, present);
    }
    ovl_unlock();
}

/* fork 后子进程仅保留自身线程，重置锁以免死锁 */
void flc_overlay_after_fork(void) {
    atomic_store(&g_ovl_lock, 0);
}

int flc_overlay_active(void) {
    flc_overlay_reload();
    return g_ovl.enabled;
}

int flc_overlay_strip_host_prefix(const char *host, char *out, size_t cap) {
    if (!g_ovl.enabled) return 0;
    return flc_ovl_strip_host_prefix(&g_ovl, host, out, cap);
}

int flc_overlay_should_filter_maps(void) {
    flc_overlay_reload();
    return g_ovl.enabled && flc_ovl_uid_is_umounted(&g_ovl, g_flc.euid);
}

int flc_overlay_hide_maps_line(const char *line, size_t len) {
    if (!g_ovl.enabled) return 0;
    return flc_ovl_maps_line_hidden(&g_ovl, line, len, g_flc.euid);
}

static int host_lstat(const char *host, struct stat *st) {
    long r = flc_sys4(__NR_newfstatat, FLC_OVL_AT_FDCWD, host, st, AT_SYMLINK_NOFOLLOW);
    return (r == 0) ? 0 : (int)r;
}

static int host_exists(const char *host) {
    struct stat st;
    return host_lstat(host, &st) == 0;
}

/* 检查当前层在 guest_path 任意祖先目录处是否存在 .wh..wh..opq 或 .wh.<seg> 阻断 */
static int layer_blocks_ancestors(const flc_ovl_layer_t *ly, const char *guest_path,
                                  char *tmp_a, char *tmp_b) {
    if (ly->kind == FLC_OVL_LAYER_BASE || guest_path[1] == '\0') return 0;
    char *dir = flc_scratch_alloc(FLC_PATH_MAX);
    if (!dir) return 0;
    int blocked = 0;
    size_t gl = strlen(guest_path);
    for (size_t i = 1u; i < gl; i++) {
        if (guest_path[i] != '/') continue;
        /* 祖先目录为 guest_path[0..i) */
        if (i >= FLC_PATH_MAX) break;
        memcpy(dir, guest_path, i);
        dir[i] = '\0';
        /* 检查该祖先目录自身是否被白化 */
        if (flc_ovl_make_wh_path(dir, tmp_a, FLC_PATH_MAX) == 0 &&
            flc_ovl_join_host(ly->host_root, ly->root_len, tmp_a, tmp_b, FLC_PATH_MAX) == 0 &&
            host_exists(tmp_b)) {
            blocked = 1;
            break;
        }
        /* 检查该祖先目录是否标记为 opaque（阻断下层穿透） */
        if (flc_ovl_make_opq_path(dir, tmp_a, FLC_PATH_MAX) == 0 &&
            flc_ovl_join_host(ly->host_root, ly->root_len, tmp_a, tmp_b, FLC_PATH_MAX) == 0 &&
            host_exists(tmp_b)) {
            blocked = 1;
            break;
        }
    }
    flc_scratch_free(dir, FLC_PATH_MAX);
    return blocked;
}

/* 按可见优先级栈查找 Guest 路径所在的真实宿主路径 */
int flc_overlay_resolve_host(const char *guest_path, char *host_out, size_t cap, int *out_layer) {
    flc_overlay_reload();
    if (!g_ovl.enabled) return -ENOENT;
    char *eff = flc_scratch_alloc(FLC_PATH_MAX);
    char *tmp_a = flc_scratch_alloc(FLC_PATH_MAX);
    char *tmp_b = flc_scratch_alloc(FLC_PATH_MAX);
    if (!eff || !tmp_a || !tmp_b) {
        if (eff) flc_scratch_free(eff, FLC_PATH_MAX);
        if (tmp_a) flc_scratch_free(tmp_a, FLC_PATH_MAX);
        if (tmp_b) flc_scratch_free(tmp_b, FLC_PATH_MAX);
        return -ENOMEM;
    }
    uint32_t vuid = g_flc.euid;
    const char *lookup = guest_path;
    if (flc_ovl_rewrite_bind(&g_ovl, vuid, guest_path, eff, FLC_PATH_MAX)) {
        lookup = eff;
    }
    int rc = -ENOENT;
    for (uint32_t i = 0; i < g_ovl.n_layers; i++) {
        if (!flc_ovl_layer_visible(&g_ovl, i, vuid)) continue;
        const flc_ovl_layer_t *ly = &g_ovl.layers[i];
        if (ly->kind != FLC_OVL_LAYER_BASE &&
            flc_ovl_make_wh_path(lookup, tmp_a, FLC_PATH_MAX) == 0 &&
            flc_ovl_join_host(ly->host_root, ly->root_len, tmp_a, tmp_b, FLC_PATH_MAX) == 0 &&
            host_exists(tmp_b)) {
            rc = -ENOENT;
            break;
        }
        if (flc_ovl_join_host(ly->host_root, ly->root_len, lookup, tmp_b, FLC_PATH_MAX) == 0) {
            struct stat st;
            if (host_lstat(tmp_b, &st) == 0) {
                if (S_ISCHR(st.st_mode) && st.st_rdev == 0u) {
                    rc = -ENOENT;
                    break;
                }
                flc_strlcpy(host_out, tmp_b, cap);
                if (out_layer) *out_layer = (int)i;
                rc = 0;
                break;
            }
        }
        if (layer_blocks_ancestors(ly, lookup, tmp_a, tmp_b)) {
            rc = -ENOENT;
            break;
        }
    }
    flc_scratch_free(eff, FLC_PATH_MAX);
    flc_scratch_free(tmp_a, FLC_PATH_MAX);
    flc_scratch_free(tmp_b, FLC_PATH_MAX);
    return rc;
}

/* 逐级创建 upper 层缺失的父目录 */
static void ensure_upper_parents(const char *guest_path) {
    if (!g_ovl.has_upper) return;
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    char *gdir = flc_scratch_alloc(FLC_PATH_MAX);
    char *hdir = flc_scratch_alloc(FLC_PATH_MAX);
    if (!gdir || !hdir) {
        if (gdir) flc_scratch_free(gdir, FLC_PATH_MAX);
        if (hdir) flc_scratch_free(hdir, FLC_PATH_MAX);
        return;
    }
    (void)flc_sys3(__NR_mkdirat, FLC_OVL_AT_FDCWD, up->host_root, 0755);
    size_t gl = strlen(guest_path);
    for (size_t i = 1u; i < gl; i++) {
        if (guest_path[i] != '/') continue;
        memcpy(gdir, guest_path, i);
        gdir[i] = '\0';
        if (flc_ovl_join_host(up->host_root, up->root_len, gdir, hdir, FLC_PATH_MAX) == 0) {
            (void)flc_sys3(__NR_mkdirat, FLC_OVL_AT_FDCWD, hdir, 0755);
        }
    }
    flc_scratch_free(gdir, FLC_PATH_MAX);
    flc_scratch_free(hdir, FLC_PATH_MAX);
}

/* 清除 upper 层针对 guest_path 的同级 .wh. 标记 */
static void clear_upper_whiteout(const char *guest_path) {
    if (!g_ovl.has_upper) return;
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    char *wh_g = flc_scratch_alloc(FLC_PATH_MAX);
    char *wh_h = flc_scratch_alloc(FLC_PATH_MAX);
    if (!wh_g || !wh_h) {
        if (wh_g) flc_scratch_free(wh_g, FLC_PATH_MAX);
        if (wh_h) flc_scratch_free(wh_h, FLC_PATH_MAX);
        return;
    }
    if (flc_ovl_make_wh_path(guest_path, wh_g, FLC_PATH_MAX) == 0 &&
        flc_ovl_join_host(up->host_root, up->root_len, wh_g, wh_h, FLC_PATH_MAX) == 0) {
        (void)flc_sys3(__NR_unlinkat, FLC_OVL_AT_FDCWD, wh_h, 0);
    }
    flc_scratch_free(wh_g, FLC_PATH_MAX);
    flc_scratch_free(wh_h, FLC_PATH_MAX);
}

/* 在 upper 层为底层已有路径创建 .wh. 标记 */
static int create_upper_whiteout(const char *guest_path) {
    if (!g_ovl.has_upper) return -EROFS;
    ensure_upper_parents(guest_path);
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    char *wh_g = flc_scratch_alloc(FLC_PATH_MAX);
    char *wh_h = flc_scratch_alloc(FLC_PATH_MAX);
    int rc = -ENAMETOOLONG;
    if (!wh_g || !wh_h) {
        if (wh_g) flc_scratch_free(wh_g, FLC_PATH_MAX);
        if (wh_h) flc_scratch_free(wh_h, FLC_PATH_MAX);
        return -ENOMEM;
    }
    if (flc_ovl_make_wh_path(guest_path, wh_g, FLC_PATH_MAX) == 0 &&
        flc_ovl_join_host(up->host_root, up->root_len, wh_g, wh_h, FLC_PATH_MAX) == 0) {
        long fd = flc_sys4(__NR_openat, FLC_OVL_AT_FDCWD, wh_h,
                          O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
        if (fd >= 0) {
            flc_sys1(__NR_close, fd);
            rc = 0;
        } else {
            rc = (int)fd;
        }
    }
    flc_scratch_free(wh_g, FLC_PATH_MAX);
    flc_scratch_free(wh_h, FLC_PATH_MAX);
    return rc;
}

/* 判断在 index > upper_idx 的可见下层中是否仍存在 guest_path */
static int exists_below_upper(const char *guest_path) {
    if (!g_ovl.has_upper) return 0;
    char *tmp = flc_scratch_alloc(FLC_PATH_MAX);
    if (!tmp) return 0;
    int found = 0;
    uint32_t vuid = g_flc.euid;
    for (uint32_t i = g_ovl.upper_idx + 1u; i < g_ovl.n_layers; i++) {
        if (!flc_ovl_layer_visible(&g_ovl, i, vuid)) continue;
        if (flc_ovl_join_host(g_ovl.layers[i].host_root, g_ovl.layers[i].root_len,
                             guest_path, tmp, FLC_PATH_MAX) == 0 && host_exists(tmp)) {
            found = 1;
            break;
        }
    }
    flc_scratch_free(tmp, FLC_PATH_MAX);
    return found;
}

/* 常规文件写时拷贝到 upper 层 */
static int copy_up_file(const char *src_host, const char *dst_host, uint32_t mode) {
    long sfd = flc_sys4(__NR_openat, FLC_OVL_AT_FDCWD, src_host, O_RDONLY | O_CLOEXEC, 0);
    if (sfd < 0) return (int)sfd;
    long dfd = flc_sys4(__NR_openat, FLC_OVL_AT_FDCWD, dst_host,
                       O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, mode & 0777u);
    if (dfd < 0) {
        flc_sys1(__NR_close, sfd);
        return (int)dfd;
    }
    char *buf = flc_scratch_alloc(FLC_OVL_COPY_BUF_CAP);
    if (!buf) {
        flc_sys1(__NR_close, sfd);
        flc_sys1(__NR_close, dfd);
        return -ENOMEM;
    }
    int rc = 0;
    for (;;) {
        long r = flc_sys3(__NR_read, sfd, buf, FLC_OVL_COPY_BUF_CAP);
        if (r == 0) break;
        if (r < 0) { rc = (int)r; break; }
        size_t off = 0u;
        while (off < (size_t)r) {
            long w = flc_sys3(__NR_write, dfd, buf + off, (size_t)r - off);
            if (w <= 0) { rc = (w < 0) ? (int)w : -EIO; break; }
            off += (size_t)w;
        }
        if (rc != 0) break;
    }
    flc_scratch_free(buf, FLC_OVL_COPY_BUF_CAP);
    flc_sys1(__NR_close, sfd);
    flc_sys1(__NR_close, dfd);
    return rc;
}

int flc_overlay_prepare_open_write(const char *guest_path, long flags, char *host_out, size_t cap) {
    flc_overlay_reload();
    char *eff = flc_scratch_alloc(FLC_PATH_MAX);
    if (!eff) return -ENOMEM;
    const char *target = guest_path;
    if (flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, guest_path, eff, FLC_PATH_MAX)) {
        target = eff;
    }
    if (!g_ovl.has_upper) {
        int jr = flc_ovl_join_host(g_flc.root, g_flc.root_len, target, host_out, cap);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return jr;
    }
    char *src = flc_scratch_alloc(FLC_PATH_MAX);
    if (!src) {
        flc_scratch_free(eff, FLC_PATH_MAX);
        return -ENOMEM;
    }
    int src_layer = -1;
    int rres = flc_overlay_resolve_host(target, src, FLC_PATH_MAX, &src_layer);
    if (rres != 0 && !(flags & O_CREAT)) {
        flc_scratch_free(src, FLC_PATH_MAX);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return rres;
    }
    ensure_upper_parents(target);
    if (flags & O_CREAT) clear_upper_whiteout(target);
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    int jr = flc_ovl_join_host(up->host_root, up->root_len, target, host_out, cap);
    if (jr != 0) {
        flc_scratch_free(src, FLC_PATH_MAX);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return -ENAMETOOLONG;
    }
    if (rres == 0 && src_layer != (int)g_ovl.upper_idx) {
        struct stat st;
        if (host_lstat(src, &st) == 0 && S_ISREG(st.st_mode)) {
            if (!(flags & O_TRUNC) && !host_exists(host_out)) {
                int cr = copy_up_file(src, host_out, (uint32_t)st.st_mode);
                if (cr != 0) {
                    flc_scratch_free(src, FLC_PATH_MAX);
                    flc_scratch_free(eff, FLC_PATH_MAX);
                    return cr;
                }
            }
        }
    }
    flc_scratch_free(src, FLC_PATH_MAX);
    flc_scratch_free(eff, FLC_PATH_MAX);
    return 0;
}

int flc_overlay_prepare_create(const char *guest_path, char *host_out, size_t cap) {
    flc_overlay_reload();
    char *eff = flc_scratch_alloc(FLC_PATH_MAX);
    if (!eff) return -ENOMEM;
    const char *target = guest_path;
    if (flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, guest_path, eff, FLC_PATH_MAX)) {
        target = eff;
    }
    if (!g_ovl.has_upper) {
        int jr = flc_ovl_join_host(g_flc.root, g_flc.root_len, target, host_out, cap);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return jr;
    }
    ensure_upper_parents(target);
    clear_upper_whiteout(target);
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    int rc = flc_ovl_join_host(up->host_root, up->root_len, target, host_out, cap) == 0
        ? 0 : -ENAMETOOLONG;
    flc_scratch_free(eff, FLC_PATH_MAX);
    return rc;
}

long flc_overlay_unlinkat(const char *guest_path, long flags) {
    flc_overlay_reload();
    char *eff = flc_scratch_alloc(FLC_PATH_MAX);
    char *tmp = flc_scratch_alloc(FLC_PATH_MAX);
    if (!eff || !tmp) {
        if (eff) flc_scratch_free(eff, FLC_PATH_MAX);
        if (tmp) flc_scratch_free(tmp, FLC_PATH_MAX);
        return -ENOMEM;
    }
    const char *target = guest_path;
    if (g_ovl.enabled && flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, guest_path, eff, FLC_PATH_MAX) == 1) {
        target = eff;
    }
    int src_layer = -1;
    int rres = flc_overlay_resolve_host(target, tmp, FLC_PATH_MAX, &src_layer);
    if (rres != 0) {
        flc_scratch_free(tmp, FLC_PATH_MAX);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return rres;
    }
    if (!g_ovl.has_upper) {
        long r = flc_sys3(__NR_unlinkat, FLC_OVL_AT_FDCWD, tmp, flags);
        flc_scratch_free(tmp, FLC_PATH_MAX);
        flc_scratch_free(eff, FLC_PATH_MAX);
        return r;
    }
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    long r = 0;
    if (flc_ovl_join_host(up->host_root, up->root_len, target, tmp, FLC_PATH_MAX) == 0 &&
        host_exists(tmp)) {
        r = flc_sys3(__NR_unlinkat, FLC_OVL_AT_FDCWD, tmp, flags);
    }
    flc_scratch_free(tmp, FLC_PATH_MAX);
    if (r == 0 && exists_below_upper(target)) {
        r = create_upper_whiteout(target);
    }
    flc_scratch_free(eff, FLC_PATH_MAX);
    return r;
}

long flc_overlay_rename(const char *old_guest, const char *new_guest, long flags) {
    flc_overlay_reload();
    char *eff_old = flc_scratch_alloc(FLC_PATH_MAX);
    char *eff_new = flc_scratch_alloc(FLC_PATH_MAX);
    char *src = flc_scratch_alloc(FLC_PATH_MAX);
    char *old_u = flc_scratch_alloc(FLC_PATH_MAX);
    char *new_u = flc_scratch_alloc(FLC_PATH_MAX);
    if (!eff_old || !eff_new || !src || !old_u || !new_u) {
        if (eff_old) flc_scratch_free(eff_old, FLC_PATH_MAX);
        if (eff_new) flc_scratch_free(eff_new, FLC_PATH_MAX);
        if (src) flc_scratch_free(src, FLC_PATH_MAX);
        if (old_u) flc_scratch_free(old_u, FLC_PATH_MAX);
        if (new_u) flc_scratch_free(new_u, FLC_PATH_MAX);
        return -ENOMEM;
    }
    const char *t_old = old_guest;
    const char *t_new = new_guest;
    if (g_ovl.enabled && flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, old_guest, eff_old, FLC_PATH_MAX) == 1) {
        t_old = eff_old;
    }
    if (g_ovl.enabled && flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, new_guest, eff_new, FLC_PATH_MAX) == 1) {
        t_new = eff_new;
    }
    int src_layer = -1;
    int rres = flc_overlay_resolve_host(t_old, src, FLC_PATH_MAX, &src_layer);
    if (rres != 0) {
        flc_scratch_free(src, FLC_PATH_MAX);
        flc_scratch_free(old_u, FLC_PATH_MAX);
        flc_scratch_free(new_u, FLC_PATH_MAX);
        flc_scratch_free(eff_old, FLC_PATH_MAX);
        flc_scratch_free(eff_new, FLC_PATH_MAX);
        return rres;
    }
    if (!g_ovl.has_upper) {
        int jr = flc_ovl_join_host(g_flc.root, g_flc.root_len, t_new, new_u, FLC_PATH_MAX);
        long r = (jr == 0) ? flc_sys5(__NR_renameat2, FLC_OVL_AT_FDCWD, src,
                                     FLC_OVL_AT_FDCWD, new_u, flags) : -ENAMETOOLONG;
        flc_scratch_free(src, FLC_PATH_MAX);
        flc_scratch_free(old_u, FLC_PATH_MAX);
        flc_scratch_free(new_u, FLC_PATH_MAX);
        flc_scratch_free(eff_old, FLC_PATH_MAX);
        flc_scratch_free(eff_new, FLC_PATH_MAX);
        return r;
    }
    ensure_upper_parents(t_old);
    ensure_upper_parents(t_new);
    clear_upper_whiteout(t_new);
    const flc_ovl_layer_t *up = &g_ovl.layers[g_ovl.upper_idx];
    if (flc_ovl_join_host(up->host_root, up->root_len, t_old, old_u, FLC_PATH_MAX) != 0 ||
        flc_ovl_join_host(up->host_root, up->root_len, t_new, new_u, FLC_PATH_MAX) != 0) {
        flc_scratch_free(src, FLC_PATH_MAX);
        flc_scratch_free(old_u, FLC_PATH_MAX);
        flc_scratch_free(new_u, FLC_PATH_MAX);
        flc_scratch_free(eff_old, FLC_PATH_MAX);
        flc_scratch_free(eff_new, FLC_PATH_MAX);
        return -ENAMETOOLONG;
    }
    if (src_layer != (int)g_ovl.upper_idx) {
        struct stat st;
        if (host_lstat(src, &st) == 0) {
            if (S_ISREG(st.st_mode)) {
                int cr = copy_up_file(src, old_u, (uint32_t)st.st_mode);
                if (cr != 0) {
                    flc_scratch_free(src, FLC_PATH_MAX);
                    flc_scratch_free(old_u, FLC_PATH_MAX);
                    flc_scratch_free(new_u, FLC_PATH_MAX);
                    flc_scratch_free(eff_old, FLC_PATH_MAX);
                    flc_scratch_free(eff_new, FLC_PATH_MAX);
                    return cr;
                }
            } else if (S_ISLNK(st.st_mode)) {
                char *linkbuf = flc_scratch_alloc(FLC_PATH_MAX);
                if (!linkbuf) {
                    flc_scratch_free(src, FLC_PATH_MAX);
                    flc_scratch_free(old_u, FLC_PATH_MAX);
                    flc_scratch_free(new_u, FLC_PATH_MAX);
                    flc_scratch_free(eff_old, FLC_PATH_MAX);
                    flc_scratch_free(eff_new, FLC_PATH_MAX);
                    return -ENOMEM;
                }
                long ln = flc_sys4(__NR_readlinkat, FLC_OVL_AT_FDCWD, src, linkbuf, FLC_PATH_MAX - 1);
                if (ln < 0) {
                    flc_scratch_free(linkbuf, FLC_PATH_MAX);
                    flc_scratch_free(src, FLC_PATH_MAX);
                    flc_scratch_free(old_u, FLC_PATH_MAX);
                    flc_scratch_free(new_u, FLC_PATH_MAX);
                    flc_scratch_free(eff_old, FLC_PATH_MAX);
                    flc_scratch_free(eff_new, FLC_PATH_MAX);
                    return (int)ln;
                }
                linkbuf[ln] = '\0';
                (void)flc_sys3(__NR_unlinkat, FLC_OVL_AT_FDCWD, old_u, 0);
                long sr = flc_sys3(__NR_symlinkat, linkbuf, FLC_OVL_AT_FDCWD, old_u);
                flc_scratch_free(linkbuf, FLC_PATH_MAX);
                if (sr < 0) {
                    flc_scratch_free(src, FLC_PATH_MAX);
                    flc_scratch_free(old_u, FLC_PATH_MAX);
                    flc_scratch_free(new_u, FLC_PATH_MAX);
                    flc_scratch_free(eff_old, FLC_PATH_MAX);
                    flc_scratch_free(eff_new, FLC_PATH_MAX);
                    return (int)sr;
                }
            } else if (S_ISDIR(st.st_mode)) {
                /* 遵循 redirect_dir=off 语义：下层目录重命名显式返回 -EXDEV */
                flc_scratch_free(src, FLC_PATH_MAX);
                flc_scratch_free(old_u, FLC_PATH_MAX);
                flc_scratch_free(new_u, FLC_PATH_MAX);
                flc_scratch_free(eff_old, FLC_PATH_MAX);
                flc_scratch_free(eff_new, FLC_PATH_MAX);
                return -EXDEV;
            } else {
                flc_scratch_free(src, FLC_PATH_MAX);
                flc_scratch_free(old_u, FLC_PATH_MAX);
                flc_scratch_free(new_u, FLC_PATH_MAX);
                flc_scratch_free(eff_old, FLC_PATH_MAX);
                flc_scratch_free(eff_new, FLC_PATH_MAX);
                return -EXDEV;
            }
        }
    }
    long r = flc_sys5(__NR_renameat2, FLC_OVL_AT_FDCWD, old_u, FLC_OVL_AT_FDCWD, new_u, flags);
    flc_scratch_free(src, FLC_PATH_MAX);
    flc_scratch_free(old_u, FLC_PATH_MAX);
    flc_scratch_free(new_u, FLC_PATH_MAX);
    if (r == 0 && exists_below_upper(t_old)) {
        r = create_upper_whiteout(t_old);
    }
    flc_scratch_free(eff_old, FLC_PATH_MAX);
    flc_scratch_free(eff_new, FLC_PATH_MAX);
    return r;
}

/* ---------------- dirfd 规范化路径缓存 ---------------- */

static void drop_dir_sess_for_fd_locked(int fd) {
    for (int i = 0; i < FLC_OVL_SESS_SLOTS; i++) {
        if (g_ovl_dirs[i].used && g_ovl_dirs[i].fd == fd) {
            if (g_ovl_dirs[i].snap_cloaked_fd >= 0) {
                flc_uncloak_close(g_ovl_dirs[i].snap_cloaked_fd);
            }
            g_ovl_dirs[i].used = 0;
            g_ovl_dirs[i].snap_cloaked_fd = -1;
        }
    }
}

void flc_overlay_on_fd_open(long fd, const char *guest_path) {
    if (!g_ovl.enabled || fd < 0 || !guest_path || guest_path[0] != '/') return;
    int ifd = (int)fd;
    struct stat st;
    if (flc_sys4(__NR_newfstatat, ifd, "", &st, 0x1000 /* FLC_ALLOW:Linux AT_EMPTY_PATH */) != 0) {
        return;
    }
    ovl_lock();
    drop_dir_sess_for_fd_locked(ifd);
    if (ifd >= 0 && ifd < FLC_OVL_DIRFD_SLOTS) {
        flc_ovl_dirfd_ent_t *e = &g_dirfd_tab[ifd];
        e->used = 1;
        e->fd = ifd;
        e->dev = (uint64_t)st.st_dev;
        e->ino = (uint64_t)st.st_ino;
        flc_strlcpy(e->guest_path, guest_path, sizeof(e->guest_path));
    }
    ovl_unlock();
}

int flc_overlay_dirfd_guest_path(long fd, char *out, size_t cap) {
    if (!g_ovl.enabled || !out || cap < 2u) return -1;
    int ifd = (int)fd;
    if (ifd < 0 || ifd >= FLC_OVL_DIRFD_SLOTS) return -1;
    struct stat st;
    if (flc_sys4(__NR_newfstatat, ifd, "", &st, 0x1000 /* FLC_ALLOW:Linux AT_EMPTY_PATH */) != 0) {
        return -1;
    }
    int found = -1;
    ovl_lock();
    flc_ovl_dirfd_ent_t *e = &g_dirfd_tab[ifd];
    if (e->used && e->fd == ifd && e->dev == (uint64_t)st.st_dev && e->ino == (uint64_t)st.st_ino) {
        flc_strlcpy(out, e->guest_path, cap);
        found = 0;
    }
    ovl_unlock();
    return found;
}

/* ---------------- getdents64 多层合并与稳定游标 ---------------- */

static int nset_has(const char *buf, size_t len, const char *name) {
    size_t nl = strlen(name);
    size_t i = 0u;
    while (i < len) {
        size_t sl = strlen(buf + i);
        if (sl == nl && memcmp(buf + i, name, nl) == 0) return 1;
        i += sl + 1u;
    }
    return 0;
}

static void nset_add(char *buf, size_t *len, size_t cap, const char *name) {
    if (nset_has(buf, *len, name)) return;
    size_t nl = strlen(name);
    if (*len + nl + 1u > cap) return;
    memcpy(buf + *len, name, nl + 1u);
    *len += nl + 1u;
}

static void snap_append(flc_ovl_merge_ws_t *ws, uint64_t ino, unsigned char type, const char *name) {
    size_t nl = strlen(name);
    unsigned short rl = (unsigned short)((offsetof(struct flc_ovl_dirent64, d_name) + nl + 1u + 7u) & ~7u);
    if (ws->snap_len + rl > FLC_OVL_SNAP_CAP) return;
    struct flc_ovl_dirent64 *d = (struct flc_ovl_dirent64 *)(ws->snap + ws->snap_len);
    memset(d, 0, rl);
    d->d_ino = ino;
    d->d_off = ++ws->next_off;
    d->d_reclen = rl;
    d->d_type = type;
    memcpy(d->d_name, name, nl + 1u);
    ws->snap_len += rl;
}

static int build_merged_snapshot(const char *guest_dir, flc_ovl_merge_ws_t *ws) {
    memset(ws, 0, offsetof(flc_ovl_merge_ws_t, raw));
    snap_append(ws, 1u, 4u /* DT_DIR */, ".");
    nset_add(ws->seen, &ws->seen_len, sizeof(ws->seen), ".");
    snap_append(ws, 1u, 4u /* DT_DIR */, "..");
    nset_add(ws->seen, &ws->seen_len, sizeof(ws->seen), "..");

    uint32_t vuid = g_flc.euid;
    for (uint32_t i = 0; i < g_ovl.n_layers; i++) {
        if (!flc_ovl_layer_visible(&g_ovl, i, vuid)) continue;
        const flc_ovl_layer_t *ly = &g_ovl.layers[i];
        if (ly->kind != FLC_OVL_LAYER_BASE && layer_blocks_ancestors(ly, guest_dir, ws->path_a, ws->path_b)) {
            break;
        }
        if (flc_ovl_join_host(ly->host_root, ly->root_len, guest_dir, ws->path_a, sizeof(ws->path_a)) != 0) {
            continue;
        }
        long dfd = flc_sys4(__NR_openat, FLC_OVL_AT_FDCWD, ws->path_a, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0);
        if (dfd < 0) continue;

        int opaque_here = 0;
        for (;;) {
            long r = flc_sys3(__NR_getdents64, dfd, ws->raw, sizeof(ws->raw));
            if (r <= 0) break;
            size_t off = 0u;
            while (off < (size_t)r) {
                struct flc_ovl_dirent64 *d = (struct flc_ovl_dirent64 *)(ws->raw + off);
                if (d->d_reclen == 0u) break;
                off += d->d_reclen;
                const char *nm = d->d_name;
                if (flc_ovl_is_opaque_name(nm)) {
                    if (ly->kind != FLC_OVL_LAYER_BASE) opaque_here = 1;
                    continue;
                }
                if (flc_ovl_is_whiteout_name(nm)) {
                    if (ly->kind != FLC_OVL_LAYER_BASE && nm[FLC_OVL_WH_PREFIX_LEN] != '\0') {
                        nset_add(ws->wh, &ws->wh_len, sizeof(ws->wh), nm + FLC_OVL_WH_PREFIX_LEN);
                    }
                    continue;
                }
                if (nset_has(ws->wh, ws->wh_len, nm) || nset_has(ws->seen, ws->seen_len, nm)) {
                    continue;
                }
                if (d->d_type == 2u /* DT_CHR */ &&
                    flc_ovl_join_host(ws->path_a, strlen(ws->path_a), nm, ws->path_b, sizeof(ws->path_b)) == 0) {
                    struct stat cst;
                    if (host_lstat(ws->path_b, &cst) == 0 && S_ISCHR(cst.st_mode) && cst.st_rdev == 0u) {
                        nset_add(ws->wh, &ws->wh_len, sizeof(ws->wh), nm);
                        continue;
                    }
                }
                nset_add(ws->seen, &ws->seen_len, sizeof(ws->seen), nm);
                snap_append(ws, d->d_ino, d->d_type, nm);
            }
        }
        flc_sys1(__NR_close, dfd);
        if (opaque_here) break;
    }
    return 0;
}

/* 读取当前 fd 的 Guest 目录路径 */
static int resolve_dir_guest_for_getdents(long fd, char *out, size_t cap) {
    if (flc_overlay_dirfd_guest_path(fd, out, cap) == 0) return 0;
    char *hp = flc_scratch_alloc(FLC_PATH_MAX);
    if (!hp) return -1;
    char link[64];
    flc_sb_t sb;
    flc_sb_init(&sb, link, sizeof(link));
    flc_sb_str(&sb, "/proc/self/fd/");
    flc_sb_i64(&sb, (int32_t)fd);
    long n = flc_sys4(__NR_readlinkat, FLC_OVL_AT_FDCWD, link, hp, FLC_PATH_MAX - 1);
    if (n <= 0) {
        flc_scratch_free(hp, FLC_PATH_MAX);
        return -1;
    }
    hp[n] = '\0';
    int ok = flc_ovl_strip_host_prefix(&g_ovl, hp, out, cap) ? 0 : -1;
    flc_scratch_free(hp, FLC_PATH_MAX);
    return ok;
}

long flc_overlay_getdents64(long fd, void *ubuf, size_t count) {
    flc_overlay_reload();
    if (!g_ovl.enabled || !ubuf || count == 0u) return FLC_PASS_DEFAULT;
    int ifd = (int)fd;
    char *gdir = flc_scratch_alloc(FLC_PATH_MAX);
    if (!gdir) return -ENOMEM;
    if (resolve_dir_guest_for_getdents(ifd, gdir, FLC_PATH_MAX) != 0) {
        flc_scratch_free(gdir, FLC_PATH_MAX);
        return FLC_PASS_DEFAULT;
    }
    char *mapped = flc_scratch_alloc(FLC_PATH_MAX);
    if (mapped) {
        if (flc_ovl_rewrite_bind(&g_ovl, g_flc.euid, gdir, mapped, FLC_PATH_MAX)) {
            flc_strlcpy(gdir, mapped, FLC_PATH_MAX);
        }
        flc_scratch_free(mapped, FLC_PATH_MAX);
    }
    if (flc_has_prefix_dir(gdir, "/proc") ||
        flc_has_prefix_dir(gdir, "/sys/fs/selinux") ||
        flc_has_prefix_dir(gdir, "/dev/socket") ||
        flc_has_prefix_dir(gdir, "/dev/__properties__")) {
        flc_scratch_free(gdir, FLC_PATH_MAX);
        return FLC_PASS_DEFAULT;
    }

    struct stat st;
    if (flc_sys4(__NR_newfstatat, ifd, "", &st, 0x1000 /* FLC_ALLOW:Linux AT_EMPTY_PATH */) != 0) {
        flc_scratch_free(gdir, FLC_PATH_MAX);
        return FLC_PASS_DEFAULT;
    }
    uint64_t dev = (uint64_t)st.st_dev;
    uint64_t ino = (uint64_t)st.st_ino;
    uint32_t vuid = g_flc.euid;
    long koff = flc_sys3(__NR_lseek, ifd, 0, 1 /* SEEK_CUR */);

    ovl_lock();
    int sidx = -1;
    for (int i = 0; i < FLC_OVL_SESS_SLOTS; i++) {
        flc_ovl_dir_sess_t *s = &g_ovl_dirs[i];
        if (s->used && s->fd == ifd && s->dev == dev && s->ino == ino &&
            s->vuid == vuid && strcmp(s->guest_dir, gdir) == 0) {
            sidx = i;
            break;
        }
    }
    if (sidx >= 0 && koff == 0 && g_ovl_dirs[sidx].cursor > 0u) {
        /* 调用方执行了 lseek(0) / rewinddir()：重置快照游标并推进底层偏移 */
        g_ovl_dirs[sidx].cursor = 0u;
        char tiny[128];
        (void)flc_sys3(__NR_getdents64, ifd, tiny, sizeof(tiny));
    }
    if (sidx < 0) {
        ovl_unlock();
        flc_ovl_merge_ws_t *ws = flc_scratch_alloc(sizeof(*ws));
        if (!ws) {
            flc_scratch_free(gdir, FLC_PATH_MAX);
            return -ENOMEM;
        }
        (void)build_merged_snapshot(gdir, ws);
        long mfd = flc_memfd_from(ws->snap, ws->snap_len, O_CLOEXEC);
        size_t slen = ws->snap_len;
        flc_scratch_free(ws, sizeof(*ws));
        if (mfd < 0) {
            flc_scratch_free(gdir, FLC_PATH_MAX);
            return mfd;
        }
        long cfd = flc_cloak_fd(mfd);
        if (cfd < 0) {
            flc_uncloak_close(mfd);
            flc_scratch_free(gdir, FLC_PATH_MAX);
            return cfd;
        }
        (void)flc_sys3(__NR_fcntl, cfd, F_SETFD, FD_CLOEXEC);
        char tiny[128];
        (void)flc_sys3(__NR_getdents64, ifd, tiny, sizeof(tiny));

        ovl_lock();
        int victim = 0;
        uint64_t oldest = 0xFFFFFFFFFFFFFFFFull;
        for (int i = 0; i < FLC_OVL_SESS_SLOTS; i++) {
            if (!g_ovl_dirs[i].used) { victim = i; break; }
            if (g_ovl_dirs[i].last_use < oldest) { oldest = g_ovl_dirs[i].last_use; victim = i; }
        }
        if (g_ovl_dirs[victim].used && g_ovl_dirs[victim].snap_cloaked_fd >= 0) {
            flc_uncloak_close(g_ovl_dirs[victim].snap_cloaked_fd);
        }
        flc_ovl_dir_sess_t *ns = &g_ovl_dirs[victim];
        ns->used = 1;
        ns->fd = ifd;
        ns->dev = dev;
        ns->ino = ino;
        ns->vuid = vuid;
        ns->snap_cloaked_fd = (int)cfd;
        ns->snap_len = slen;
        ns->cursor = 0u;
        ns->last_use = ++g_ovl_tick;
        flc_strlcpy(ns->guest_dir, gdir, sizeof(ns->guest_dir));
        sidx = victim;
    }

    flc_ovl_dir_sess_t *sess = &g_ovl_dirs[sidx];
    sess->last_use = ++g_ovl_tick;
    long out_bytes = 0;
    if (sess->cursor < sess->snap_len) {
        size_t avail = sess->snap_len - sess->cursor;
        size_t want = (count < avail) ? count : avail;
        long r = flc_sys4(__NR_pread64, sess->snap_cloaked_fd, ubuf, want, (long)sess->cursor);
        if (r > 0) {
            size_t fit = 0u;
            const char *cb = (const char *)ubuf;
            while (fit + offsetof(struct flc_ovl_dirent64, d_name) <= (size_t)r) {
                const struct flc_ovl_dirent64 *d = (const struct flc_ovl_dirent64 *)(cb + fit);
                if (d->d_reclen == 0u || fit + d->d_reclen > (size_t)r) break;
                fit += d->d_reclen;
            }
            if (fit == 0u && count > 0u) {
                out_bytes = -EINVAL;
            } else {
                sess->cursor += fit;
                out_bytes = (long)fit;
            }
        } else {
            out_bytes = r;
        }
    }
    ovl_unlock();
    flc_scratch_free(gdir, FLC_PATH_MAX);
    return out_bytes;
}
