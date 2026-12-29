/* Falcon M5: 虚拟 PID 分配/翻译/释放（无锁，多进程共享 memfd） */
#include <stddef.h>
#include "falcon/flc_vpid_ops.h"

void flc_vpid_table_init(flc_vpid_table_t *t) {
    t->magic = FLC_VPID_MAGIC;
    t->version = 1;
    atomic_store(&t->next_vpid, 1);          /* flc_guest_init = 1 */
    atomic_store(&t->live_count, 0);
    atomic_store(&t->total_alloc, 0);
    atomic_store(&t->total_release, 0);
    for (uint32_t i = 0; i < FLC_VPID_SLOTS; i++) atomic_store(&t->e[i].state, FLC_VP_FREE);
}

int flc_vpid_reserve(flc_vpid_table_t *t, int32_t vppid, uint32_t vuid, uint32_t vgid,
                    int32_t vpgid, int32_t vsid) {
    for (uint32_t i = 0; i < FLC_VPID_SLOTS; i++) {
        uint32_t expect = FLC_VP_FREE;
        if (!atomic_compare_exchange_strong(&t->e[i].state, &expect, FLC_VP_RESERVED)) continue;
        flc_vpid_entry_t *e = &t->e[i];
        int32_t v = atomic_fetch_add(&t->next_vpid, 1); /* 单调递增，不复用 */
        e->vpid = v;
        e->host_pid = 0;
        e->vppid = vppid;
        e->vpgid = vpgid > 0 ? vpgid : v;
        e->vsid = vsid > 0 ? vsid : v;
        e->vuid = vuid;
        e->vgid = vgid;
        e->host_starttime = 0;
        e->exit_status = 0;
        e->reserved = 0;
        e->guest_exe[0] = 0;
        e->guest_exe[1] = 0;
        atomic_fetch_add(&t->total_alloc, 1);
        atomic_fetch_add(&t->live_count, 1);
        return (int)i;
    }
    return -1;
}

void flc_vpid_publish(flc_vpid_table_t *t, int slot, int32_t vpid, int32_t host_pid,
                     uint64_t starttime) {
    if (slot < 0 || (uint32_t)slot >= FLC_VPID_SLOTS) return;
    flc_vpid_entry_t *e = &t->e[slot];
    if (atomic_load(&e->state) != FLC_VP_RESERVED || e->vpid != vpid) return;
    e->host_pid = host_pid;
    e->host_starttime = starttime;
    uint32_t expect = FLC_VP_RESERVED;       /* 父子进程都会发布，写入值相同 */
    atomic_compare_exchange_strong(&e->state, &expect, FLC_VP_LIVE);
}

int flc_vpid_find_vpid(flc_vpid_table_t *t, int32_t vpid) {
    if (vpid <= 0) return -1;
    for (uint32_t i = 0; i < FLC_VPID_SLOTS; i++) {
        uint32_t s = atomic_load(&t->e[i].state);
        if (s != FLC_VP_FREE && t->e[i].vpid == vpid) return (int)i;
    }
    return -1;
}

int flc_vpid_find_host(flc_vpid_table_t *t, int32_t host_pid) {
    if (host_pid <= 0) return -1;
    for (uint32_t i = 0; i < FLC_VPID_SLOTS; i++) {
        uint32_t s = atomic_load(&t->e[i].state);
        if ((s == FLC_VP_LIVE || s == FLC_VP_ZOMBIE) && t->e[i].host_pid == host_pid) return (int)i;
    }
    return -1;
}

int flc_vpid_release(flc_vpid_table_t *t, int slot, int32_t vpid) {
    if (slot < 0 || (uint32_t)slot >= FLC_VPID_SLOTS) return 0;
    flc_vpid_entry_t *e = &t->e[slot];
    uint32_t s = atomic_load(&e->state);
    if (s == FLC_VP_FREE || e->vpid != vpid) return 0;
    /* 先抢到 RESERVED，避免两个回收者重复释放 */
    if (s == FLC_VP_RESERVED || !atomic_compare_exchange_strong(&e->state, &s, FLC_VP_RESERVED))
        return 0;
    e->vpid = 0;
    e->host_pid = 0;
    atomic_store(&e->state, FLC_VP_FREE);
    atomic_fetch_add(&t->total_release, 1);
    atomic_fetch_sub(&t->live_count, 1);
    return 1;
}
