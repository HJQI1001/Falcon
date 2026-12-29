/* Falcon M3-2b: Recovery v3 状态机、保留清理边界与路径校验宿主机单测。 */
#include <stdio.h>
#include "falcon/flc_recovery.h"

static int g_pass = 0;
static int g_fail = 0;

static void check_cond(int ok, const char *name) {
    if (ok) {
        g_pass++;
        printf("recovery_test: PASS %s\n", name);
    } else {
        g_fail++;
        printf("recovery_test: FAIL %s\n", name);
    }
}

int main(void) {
    /* 状态机合法与非法转移 */
    check_cond(flc_rec_transition_ok(FLC_REC_STAGING, FLC_REC_VERIFYING), "tr_staging_verifying");
    check_cond(flc_rec_transition_ok(FLC_REC_VERIFYING, FLC_REC_APPLYING), "tr_verifying_applying");
    check_cond(flc_rec_transition_ok(FLC_REC_APPLYING, FLC_REC_COMMITTED), "tr_applying_committed");
    check_cond(flc_rec_transition_ok(FLC_REC_STAGING, FLC_REC_ROLLED_BACK), "tr_staging_rollback");
    check_cond(flc_rec_transition_ok(FLC_REC_VERIFYING, FLC_REC_ROLLED_BACK), "tr_verifying_rollback");
    check_cond(flc_rec_transition_ok(FLC_REC_APPLYING, FLC_REC_ROLLED_BACK), "tr_applying_rollback");
    check_cond(flc_rec_transition_ok(FLC_REC_ROLLED_BACK, FLC_REC_FAILED), "tr_rollback_failed");
    check_cond(!flc_rec_transition_ok(FLC_REC_STAGING, FLC_REC_COMMITTED), "tr_reject_skip_commit");
    check_cond(!flc_rec_transition_ok(FLC_REC_COMMITTED, FLC_REC_ROLLED_BACK), "tr_reject_committed_rollback");
    check_cond(!flc_rec_transition_ok(FLC_REC_FAILED, FLC_REC_APPLYING), "tr_reject_failed_reapply");

    /* 启动回滚判定 */
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_STAGING) == 1, "boot_rb_staging");
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_VERIFYING) == 1, "boot_rb_verifying");
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_APPLYING) == 1, "boot_rb_applying");
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_COMMITTED) == 0, "boot_rb_committed_no");
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_ROLLED_BACK) == 0, "boot_rb_rolled_back_no");
    check_cond(flc_rec_needs_boot_rollback(FLC_REC_FAILED) == 0, "boot_rb_failed_no");

    /* 回滚保留清理策略边界：age > 7 天 && coldBoots >= 3 && lastBootSucceeded && shutdown && !pinned */
    const uint64_t t0 = 1000000000ULL;
    const uint64_t d7 = FLC_REC_RETENTION_MAX_AGE_MS;
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7 + 1ULL, 0, 3u, 1, 1) == 1, "prune_eligible");
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7 + 1ULL, 1, 10u, 1, 1) == 0, "keep_pinned");
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7 + 1ULL, 0, 3u, 1, 0) == 0, "keep_not_shutdown");
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7 + 1ULL, 0, 2u, 1, 1) == 0, "keep_only_2_boots");
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7 + 1ULL, 0, 5u, 0, 1) == 0, "keep_last_boot_failed");
    check_cond(flc_rec_should_prune_backup(t0, t0 + d7, 0, 3u, 1, 1) == 0, "keep_exact_7d");
    check_cond(flc_rec_should_prune_backup(t0 + 100ULL, t0, 0, 3u, 1, 1) == 0, "keep_clock_skew");

    /* 实例 ID 与补丁目标路径校验 */
    check_cond(flc_rec_instance_id_ok("default") == 1, "id_default_ok");
    check_cond(flc_rec_instance_id_ok("inst_01.a-b") == 1, "id_chars_ok");
    check_cond(flc_rec_instance_id_ok("..escape") == 0, "id_reject_dotdot");
    check_cond(flc_rec_instance_id_ok("a/b") == 0, "id_reject_slash");
    check_cond(flc_rec_instance_id_ok("") == 0, "id_reject_empty");

    check_cond(flc_rec_guest_path_ok("/system/etc/test.conf") == 1, "gpath_ok");
    check_cond(flc_rec_guest_path_ok("system/etc/test.conf") == 0, "gpath_reject_rel");
    check_cond(flc_rec_guest_path_ok("/system/../data/x") == 0, "gpath_reject_traversal");
    check_cond(flc_rec_guest_path_ok("/proc/self/maps") == 0, "gpath_reject_proc");
    check_cond(flc_rec_guest_path_ok("/sys/kernel/debug") == 0, "gpath_reject_sys");
    check_cond(flc_rec_guest_path_ok("/dev/binder") == 0, "gpath_reject_dev");
    check_cond(flc_rec_guest_path_ok("/system/etc/") == 0, "gpath_reject_dir_slash");

    printf("recovery_test: summary pass=%d fail=%d result=%s\n",
           g_pass, g_fail, g_fail == 0 ? "PASS" : "FAIL");
    return g_fail == 0 ? 0 : 1;
}
