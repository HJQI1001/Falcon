/* Falcon M4/M6-0: 进程/节点/引用管理（支持多域隔离） */
#include <stdlib.h>
#include <string.h>
#include "binderd_priv.h"

static flc_binder_proc_t g_procs[BD_MAX_PROCS];
static uint32_t g_next_proc_id = 1;
flc_binder_proc_t *bd_ctxmgr[FLC_BINDER_DOM_COUNT];
flc_binder_node_t *bd_ctxmgr_node[FLC_BINDER_DOM_COUNT];
bd_stats_t g_bd_stats;

flc_binder_proc_t *bd_proc_by_id(uint32_t id) {
    for (int i = 0; i < BD_MAX_PROCS; i++)
        if (g_procs[i].used && g_procs[i].id == id) return &g_procs[i];
    return 0;
}

flc_binder_proc_t *bd_proc_iter(int i) { return i < BD_MAX_PROCS ? &g_procs[i] : 0; }

flc_binder_proc_t *bd_proc_create(int ctl_fd, int32_t host_pid, uint32_t vuid, int32_t vpid, uint8_t domain) {
    if (domain >= FLC_BINDER_DOM_COUNT) return 0;
    for (int i = 0; i < BD_MAX_PROCS; i++) {
        if (g_procs[i].used) continue;
        flc_binder_proc_t *p = &g_procs[i];
        memset(p, 0, sizeof *p);
        p->used = 1;
        p->id = g_next_proc_id++;
        p->ctl_fd = ctl_fd;
        p->host_pid = host_pid;
        p->vuid = vuid;
        p->vpid = vpid;
        p->domain = domain;
        p->map_fd = -1;
        p->max_threads = 15;
        g_bd_stats.procs++;
        return p;
    }
    return 0;
}

flc_binder_node_t *bd_node_get(flc_binder_proc_t *p, uint64_t ptr, uint64_t cookie, uint32_t flags, int create) {
    for (flc_binder_node_t *n = p->nodes; n; n = n->next)
        if (n->ptr == ptr) return n;
    if (!create) return 0;
    flc_binder_node_t *n = calloc(1, sizeof *n);
    if (!n) return 0;
    n->owner = p;
    n->ptr = ptr;
    n->cookie = cookie;
    n->flags = flags;
    n->next = p->nodes;
    p->nodes = n;
    g_bd_stats.nodes++;
    return n;
}

/* 在 p 中查找/创建指向 n 的引用；返回引用，desc 即下标 */
flc_binder_ref_t *bd_ref_get(flc_binder_proc_t *p, flc_binder_node_t *n, int create) {
    /* 严禁跨域引用节点，各域拥有独立的 handle 0 与引用命名空间 */
    if (n->owner && n->owner->domain != p->domain) return 0;
    /* handle 0 永远指向当前域的 context manager，只分配给它自己的节点；其他节点从 1 开始分配。
     * 否则进程拿到的第一个引用会是 0，之后发给它的事务全部跑到 context manager。
     * 0 号槽不记 node 指针、不计数，context manager 重启后无悬挂引用。 */
    if (n == bd_ctxmgr_node[p->domain] && p != n->owner) return &p->refs[0];
    flc_binder_ref_t *empty = 0;
    for (uint32_t i = 1; i < FLC_BINDER_REFS_MAX; i++) {
        flc_binder_ref_t *r = &p->refs[i];
        if (r->node == n) return r; /* 计数暂为 0 的槽同样复用，避免重复分配 */
        if (!r->node && !empty) empty = r;
    }
    if (!create || !empty) return 0;
    empty->node = n;
    empty->desc = (uint32_t)(empty - p->refs);
    empty->strong = 0;
    empty->weak = 0;
    n->nrefs++;
    g_bd_stats.refs++;
    return empty;
}

flc_binder_node_t *bd_node_by_ref(flc_binder_proc_t *p, uint32_t desc) {
    if (desc == 0) return bd_ctxmgr_node[p->domain];  /* handle 0 = 当前域 context manager */
    if (desc >= FLC_BINDER_REFS_MAX) return 0;
    return p->refs[desc].node;
}

void bd_ref_inc(flc_binder_proc_t *p, uint32_t desc, int strong) {
    flc_binder_node_t *n = bd_node_by_ref(p, desc);
    if (!n) return;
    if (desc) {
        if (strong) p->refs[desc].strong++; else p->refs[desc].weak++;
    }
    if (strong) n->strong++; else n->weak++;
}

static void node_free(flc_binder_node_t *n) {
    for (flc_binder_death_t *d = n->deaths, *dn; d; d = dn) { dn = d->next; free(d); }
    free(n);
    if (g_bd_stats.nodes) g_bd_stats.nodes--;
}

void bd_node_release(flc_binder_node_t *n) {
    n->owner = 0;
    n->next = 0;
    if (!n->nrefs) node_free(n);
}

void bd_ref_drop(flc_binder_proc_t *p, uint32_t desc) {
    if (desc == 0 || desc >= FLC_BINDER_REFS_MAX || !p->refs[desc].node) return;
    flc_binder_ref_t *r = &p->refs[desc];
    flc_binder_node_t *n = r->node;
    n->strong -= r->strong < n->strong ? r->strong : n->strong;
    n->weak -= r->weak < n->weak ? r->weak : n->weak;
    memset(r, 0, sizeof *r);
    if (g_bd_stats.refs) g_bd_stats.refs--;
    /* 引用消失后，本进程在该节点上登记的死亡通知一并撤销 */
    for (flc_binder_death_t **pp = &n->deaths; *pp;) {
        if ((*pp)->watcher == p) {
            flc_binder_death_t *d = *pp;
            *pp = d->next;
            free(d);
        } else pp = &(*pp)->next;
    }
    if (n->nrefs) n->nrefs--;
    if (!n->nrefs && !n->owner) node_free(n);
}

void bd_ref_dec(flc_binder_proc_t *p, uint32_t desc, int strong) {
    flc_binder_node_t *n = bd_node_by_ref(p, desc);
    if (!n) return;
    if (desc == 0) {
        if (strong && n->strong) n->strong--;
        else if (!strong && n->weak) n->weak--;
        return;
    }
    flc_binder_ref_t *r = &p->refs[desc];
    uint32_t *cnt = strong ? &r->strong : &r->weak;
    if (!*cnt) return; /* 多余的释放忽略，不影响节点计数 */
    (*cnt)--;
    uint32_t *ncnt = strong ? &n->strong : &n->weak;
    if (*ncnt) (*ncnt)--;
    if (!r->strong && !r->weak) bd_ref_drop(p, desc);
}
