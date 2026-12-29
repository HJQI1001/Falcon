/* Falcon M4: BINDER_FREEZE / BINDER_GET_FROZEN_INFO。
 * BC_REQUEST_FREEZE_NOTIFICATION 在 android14-release libbinder 中不存在，按架构备注不实现。 */
#include <string.h>
#include <errno.h>
#include <linux/android/binder.h>
#include "binderd_priv.h"

flc_binder_proc_t *bd_proc_iter(int i);

/* binder_freeze_info: pid, enable, timeout_ms；仅特权调用者（root/AID_SYSTEM）可操作本域进程 */
int bd_freeze(flc_binder_proc_t *caller, const void *arg, size_t len) {
    if (!caller || !caller->used) return -EINVAL;
    if (caller->vuid != 0u && caller->vuid != 1000u) return -EPERM;
    if (!arg || len < 12) return -EINVAL;
    uint32_t pid = 0, enable = 0;
    memcpy(&pid, arg, 4);
    memcpy(&enable, (const char *)arg + 4, 4);
    if (pid == 0u) return -EINVAL;
    int found = 0;
    for (int i = 0; i < BD_MAX_PROCS; i++) {
        flc_binder_proc_t *p = bd_proc_iter(i);
        if (p && p->used && p->domain == caller->domain && (uint32_t)p->vpid == pid) {
            p->frozen = enable ? 1 : 0;
            found = 1;
        }
    }
    return found ? 0 : -EINVAL; /* 找不到本域目标进程 */
}

/* binder_frozen_status_info: pid, sync_recv, async_recv */
int bd_frozen_info(flc_binder_proc_t *caller, void *arg) {
    if (!caller || !caller->used) return -EINVAL;
    if (caller->vuid != 0u && caller->vuid != 1000u) return -EPERM;
    if (!arg) return -EINVAL;
    uint32_t pid = 0;
    memcpy(&pid, arg, 4);
    uint32_t zero = 0;
    memcpy((char *)arg + 4, &zero, 4);
    memcpy((char *)arg + 8, &zero, 4);
    (void)pid;
    return 0;
}
