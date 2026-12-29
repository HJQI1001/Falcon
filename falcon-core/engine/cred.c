/* Falcon M3: 虚拟 uid/gid。只改引擎记账，从不调用宿主的 set*id。
 * 语义仿 Linux：euid==0 可任意设置，否则只能在 real/effective/saved 之间切换。 */
#include <asm/unistd.h>
#include "raw.h"

#define FLC_KEEP 0xffffffffu

static void sync_slot(void) {
    if (g_flc.vpid && g_flc.self_slot >= 0) {
        flc_vpid_entry_t *e = &g_flc.vpid->e[g_flc.self_slot];
        e->vuid = g_flc.euid;
        e->vgid = g_flc.egid;
    }
}

void flc_cred_from_slot(void) {
    uint32_t u = 2000, gid = 2000; /* 默认 shell */
    if (g_flc.vpid && g_flc.self_slot >= 0) {
        u = g_flc.vpid->e[g_flc.self_slot].vuid;
        gid = g_flc.vpid->e[g_flc.self_slot].vgid;
    }
    g_flc.ruid = g_flc.euid = g_flc.suid = g_flc.fsuid = u;
    g_flc.rgid = g_flc.egid = g_flc.sgid = g_flc.fsgid = gid;
    g_flc.ngroups = 0;
}

/* M3-1b: KSU GRANT_ROOT 原地更新虚拟凭据（不触碰宿主真实 Uid/Gid） */
void flc_cred_grant_ksu(uint32_t target_uid, uint32_t target_gid) {
    g_flc.ruid = g_flc.euid = g_flc.suid = g_flc.fsuid = target_uid;
    g_flc.rgid = g_flc.egid = g_flc.sgid = g_flc.fsgid = target_gid;
    sync_slot();
}

static int uid_ok(uint32_t v) { return v == g_flc.ruid || v == g_flc.euid || v == g_flc.suid; }
static int gid_ok(uint32_t v) { return v == g_flc.rgid || v == g_flc.egid || v == g_flc.sgid; }

static long set_res(int is_gid, uint32_t r, uint32_t e, uint32_t s) {
    uint32_t v[3] = { r, e, s };
    if (g_flc.euid != 0) {
        for (int i = 0; i < 3; i++)
            if (v[i] != FLC_KEEP && !(is_gid ? gid_ok(v[i]) : uid_ok(v[i]))) return -EPERM;
    }
    uint32_t *pr = is_gid ? &g_flc.rgid : &g_flc.ruid;
    uint32_t *pe = is_gid ? &g_flc.egid : &g_flc.euid;
    uint32_t *ps = is_gid ? &g_flc.sgid : &g_flc.suid;
    uint32_t *pf = is_gid ? &g_flc.fsgid : &g_flc.fsuid;
    if (r != FLC_KEEP) *pr = r;
    if (e != FLC_KEEP) *pe = *pf = e;
    if (s != FLC_KEEP) *ps = s;
    sync_slot();
    return 0;
}

long flc_cred_syscall(long nr, const uint64_t a[6]) {
    switch (nr) {
    case __NR_getuid: return g_flc.ruid;
    case __NR_geteuid: return g_flc.euid;
    case __NR_getgid: return g_flc.rgid;
    case __NR_getegid: return g_flc.egid;
    case __NR_setuid:
    case __NR_setgid: {
        int is_gid = nr == __NR_setgid;
        uint32_t v = (uint32_t)a[0];
        if (g_flc.euid == 0) return set_res(is_gid, v, v, v);
        return set_res(is_gid, FLC_KEEP, v, FLC_KEEP);
    }
    case __NR_setreuid:
    case __NR_setregid: {
        int is_gid = nr == __NR_setregid;
        uint32_t r = (uint32_t)a[0], e = (uint32_t)a[1];
        return set_res(is_gid, r, e, (r != FLC_KEEP || e != FLC_KEEP) ? e : FLC_KEEP);
    }
    case __NR_setresuid: return set_res(0, (uint32_t)a[0], (uint32_t)a[1], (uint32_t)a[2]);
    case __NR_setresgid: return set_res(1, (uint32_t)a[0], (uint32_t)a[1], (uint32_t)a[2]);
    case __NR_getresuid:
    case __NR_getresgid: {
        uint32_t *r = (uint32_t *)a[0], *e = (uint32_t *)a[1], *s = (uint32_t *)a[2];
        if (!r || !e || !s) return -EFAULT;
        int is_gid = nr == __NR_getresgid;
        *r = is_gid ? g_flc.rgid : g_flc.ruid;
        *e = is_gid ? g_flc.egid : g_flc.euid;
        *s = is_gid ? g_flc.sgid : g_flc.suid;
        return 0;
    }
    case __NR_setfsuid: {
        uint32_t old = g_flc.fsuid, v = (uint32_t)a[0];
        if (g_flc.euid == 0 || uid_ok(v)) g_flc.fsuid = v;
        return old;
    }
    case __NR_setfsgid: {
        uint32_t old = g_flc.fsgid, v = (uint32_t)a[0];
        if (g_flc.euid == 0 || gid_ok(v)) g_flc.fsgid = v;
        return old;
    }
    case __NR_getgroups: {
        int size = (int)a[0];
        uint32_t *list = (uint32_t *)a[1];
        /* 没有附加组时报告一个组：有效 gid（shell 即 2000） */
        uint32_t n = g_flc.ngroups ? g_flc.ngroups : 1;
        if (size < 0) return -EINVAL;
        if (size == 0) return n;
        if ((uint32_t)size < n) return -EINVAL;
        if (!list) return -EFAULT;
        if (!g_flc.ngroups) list[0] = g_flc.egid;
        else for (uint32_t i = 0; i < n; i++) list[i] = g_flc.groups[i];
        return n;
    }
    case __NR_setgroups: {
        if (g_flc.euid != 0) return -EPERM;
        uint32_t n = (uint32_t)a[0];
        const uint32_t *list = (const uint32_t *)a[1];
        if (n > FLC_NGROUPS) n = FLC_NGROUPS;
        for (uint32_t i = 0; i < n; i++) g_flc.groups[i] = list[i];
        g_flc.ngroups = n;
        return 0;
    }
    default: return -ENOSYS;
    }
}
