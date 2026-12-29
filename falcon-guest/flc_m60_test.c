/* Falcon Phase 6 (M6-0): DEV-A 真机 AC-602 集成验证程序。
 * 覆盖：/dev/{binder,hwbinder,vndbinder} 三域独立打开与收发、/dev/ashmem 全套 ioctl 与跨进程传递、
 * chown/fchown/fchmod 属主虚拟化、/proc/<vpid> dirfd 相对打开与线程 TID 状态读取、Android 17 运行属性。 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/android/binder.h>
#include <linux/ioctl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/system_properties.h>
#include <sys/wait.h>
#include <unistd.h>
#include "falcon/flc_ksu.h"

#define FLC_ASHMEM_IOC_MAGIC  0x77u
#define FLC_ASHMEM_NAME_LEN   256u
struct flc_ashmem_pin { uint32_t offset; uint32_t len; };
#define FLC_ASHMEM_SET_NAME        _IOW(FLC_ASHMEM_IOC_MAGIC, 1, char[FLC_ASHMEM_NAME_LEN])
#define FLC_ASHMEM_GET_NAME        _IOR(FLC_ASHMEM_IOC_MAGIC, 2, char[FLC_ASHMEM_NAME_LEN])
#define FLC_ASHMEM_SET_SIZE        _IOW(FLC_ASHMEM_IOC_MAGIC, 3, size_t)
#define FLC_ASHMEM_GET_SIZE        _IO(FLC_ASHMEM_IOC_MAGIC, 4)
#define FLC_ASHMEM_SET_PROT_MASK   _IOW(FLC_ASHMEM_IOC_MAGIC, 5, unsigned long)
#define FLC_ASHMEM_GET_PROT_MASK   _IO(FLC_ASHMEM_IOC_MAGIC, 6)
#define FLC_ASHMEM_PIN             _IOW(FLC_ASHMEM_IOC_MAGIC, 7, struct flc_ashmem_pin)
#define FLC_ASHMEM_UNPIN           _IOW(FLC_ASHMEM_IOC_MAGIC, 8, struct flc_ashmem_pin)
#define FLC_ASHMEM_GET_PIN_STATUS  _IO(FLC_ASHMEM_IOC_MAGIC, 9)
#define FLC_ASHMEM_PURGE_ALL_CACHE _IO(FLC_ASHMEM_IOC_MAGIC, 10)
#define FLC_ASHMEM_GET_FILE_ID     _IOR(FLC_ASHMEM_IOC_MAGIC, 11, unsigned long)

static int g_pass = 0;
static int g_fail = 0;

static void check(const char *name, int ok, const char *detail) {
    if (ok) {
        g_pass++;
        printf("flc_m60_test: PASS %s%s%s\n", name, detail ? " " : "", detail ? detail : "");
    } else {
        g_fail++;
        printf("flc_m60_test: FAIL %s errno=%d%s%s\n", name, errno, detail ? " " : "", detail ? detail : "");
    }
}

static void put_bc(uint8_t *buf, size_t *pos, uint32_t cmd, const void *arg, size_t sz) {
    memcpy(buf + *pos, &cmd, 4);
    if (sz) memcpy(buf + *pos + 4, arg, sz);
    *pos += 4 + sz;
}

static void test_binder_device(const char *dev) {
    struct stat st;
    int sr = stat(dev, &st);
    int ar = access(dev, R_OK | W_OK);
    int fd = open(dev, O_RDWR | O_CLOEXEC);
    int ver = 0;
    int vr = -1;
    void *mp = MAP_FAILED;
    if (fd >= 0) {
        struct binder_version bv = { 0 };
        vr = ioctl(fd, BINDER_VERSION, &bv);
        ver = bv.protocol_version;
        mp = mmap(0, 65536u, PROT_READ, MAP_PRIVATE | MAP_NORESERVE, fd, 0);
    }
    int ok = sr == 0 && S_ISCHR(st.st_mode) && ar == 0 && fd >= 0 && vr == 0 && ver == 8 && mp != MAP_FAILED;
    check(dev, ok, NULL);
    if (mp != MAP_FAILED) munmap(mp, 65536u);
    if (fd >= 0) close(fd);
}

static int test_domain_roundtrip(const char *dev, uint32_t code, int32_t val) {
    int ready_p[2], done_p[2];
    if (pipe(ready_p) != 0 || pipe(done_p) != 0) return 0;
    pid_t pid = fork();
    if (pid == 0) {
        close(ready_p[0]);
        close(done_p[1]);
        int fd = open(dev, O_RDWR | O_CLOEXEC);
        if (fd < 0) _exit(10);
        void *mp = mmap(0, 65536u, PROT_READ, MAP_PRIVATE | MAP_NORESERVE, fd, 0);
        if (mp == MAP_FAILED) _exit(11);
        if (ioctl(fd, BINDER_SET_CONTEXT_MGR, 0) != 0) _exit(12);
        uint8_t bc[256], br[512];
        size_t pos = 0;
        put_bc(bc, &pos, BC_ENTER_LOOPER, 0, 0);
        struct binder_write_read bwr = { 0 };
        bwr.write_size = (binder_size_t)pos;
        bwr.write_buffer = (binder_uintptr_t)bc;
        bwr.read_size = 0;
        bwr.read_buffer = 0;
        if (ioctl(fd, BINDER_WRITE_READ, &bwr) != 0) _exit(13);
        char sig = 'R';
        (void)!write(ready_p[1], &sig, 1);
        close(ready_p[1]);

        memset(&bwr, 0, sizeof bwr);
        bwr.read_size = sizeof br;
        bwr.read_buffer = (binder_uintptr_t)br;
        if (ioctl(fd, BINDER_WRITE_READ, &bwr) != 0) _exit(14);
        size_t p = 0;
        int got_ok = 0;
        while (p + 4 <= bwr.read_consumed) {
            uint32_t cmd = 0;
            memcpy(&cmd, br + p, 4);
            p += 4;
            uint32_t sz = _IOC_SIZE(cmd);
            if (cmd == BR_TRANSACTION || cmd == BR_TRANSACTION_SEC_CTX) {
                struct binder_transaction_data tr;
                memcpy(&tr, br + p, sizeof tr);
                int32_t got = 0;
                memcpy(&got, (const void *)(uintptr_t)tr.data.ptr.buffer, 4);
                if (tr.code == code && got == val) {
                    int32_t rep = got + 7;
                    struct binder_transaction_data rtr;
                    memset(&rtr, 0, sizeof rtr);
                    rtr.data_size = 4;
                    rtr.data.ptr.buffer = (binder_uintptr_t)&rep;
                    pos = 0;
                    uint64_t bptr = tr.data.ptr.buffer;
                    put_bc(bc, &pos, BC_FREE_BUFFER, &bptr, 8);
                    put_bc(bc, &pos, BC_REPLY, &rtr, sizeof rtr);
                    memset(&bwr, 0, sizeof bwr);
                    bwr.write_size = (binder_size_t)pos;
                    bwr.write_buffer = (binder_uintptr_t)bc;
                    if (ioctl(fd, BINDER_WRITE_READ, &bwr) == 0) got_ok = 1;
                }
            }
            p += sz;
        }
        char fin = 0;
        (void)!read(done_p[0], &fin, 1);
        close(done_p[0]);
        munmap(mp, 65536u);
        close(fd);
        _exit(got_ok ? 0 : 15);
    }
    close(ready_p[1]);
    close(done_p[0]);
    char sig = 0;
    int r = (int)read(ready_p[0], &sig, 1);
    close(ready_p[0]);
    int ok = 0;
    if (r == 1 && sig == 'R') {
        int fd = open(dev, O_RDWR | O_CLOEXEC);
        void *mp = fd >= 0 ? mmap(0, 65536u, PROT_READ, MAP_PRIVATE | MAP_NORESERVE, fd, 0) : MAP_FAILED;
        if (fd >= 0 && mp != MAP_FAILED) {
            uint8_t bc[128], br[512];
            struct binder_transaction_data tr;
            memset(&tr, 0, sizeof tr);
            tr.target.handle = 0;
            tr.code = code;
            tr.data_size = 4;
            tr.data.ptr.buffer = (binder_uintptr_t)&val;
            size_t pos = 0;
            put_bc(bc, &pos, BC_TRANSACTION, &tr, sizeof tr);
            struct binder_write_read bwr = { 0 };
            bwr.write_size = (binder_size_t)pos;
            bwr.write_buffer = (binder_uintptr_t)bc;
            bwr.read_size = sizeof br;
            bwr.read_buffer = (binder_uintptr_t)br;
            if (ioctl(fd, BINDER_WRITE_READ, &bwr) == 0) {
                for (int tries = 0; tries < 5 && !ok; tries++) {
                    size_t p = 0;
                    while (p + 4 <= bwr.read_consumed) {
                        uint32_t cmd = 0;
                        memcpy(&cmd, br + p, 4);
                        p += 4;
                        uint32_t sz = _IOC_SIZE(cmd);
                        if (cmd == BR_REPLY) {
                            struct binder_transaction_data rtr;
                            memcpy(&rtr, br + p, sizeof rtr);
                            int32_t rep = 0;
                            memcpy(&rep, (const void *)(uintptr_t)rtr.data.ptr.buffer, 4);
                            ok = (rep == val + 7);
                            uint64_t bptr = rtr.data.ptr.buffer;
                            pos = 0;
                            put_bc(bc, &pos, BC_FREE_BUFFER, &bptr, 8);
                            memset(&bwr, 0, sizeof bwr);
                            bwr.write_size = (binder_size_t)pos;
                            bwr.write_buffer = (binder_uintptr_t)bc;
                            (void)ioctl(fd, BINDER_WRITE_READ, &bwr);
                        }
                        p += sz;
                    }
                    if (!ok) {
                        memset(&bwr, 0, sizeof bwr);
                        bwr.read_size = sizeof br;
                        bwr.read_buffer = (binder_uintptr_t)br;
                        if (ioctl(fd, BINDER_WRITE_READ, &bwr) != 0) break;
                    }
                }
            }
            munmap(mp, 65536u);
        }
        if (fd >= 0) close(fd);
    }
    char fin = 'D';
    (void)!write(done_p[1], &fin, 1);
    close(done_p[1]);
    int st = 0;
    waitpid(pid, &st, 0);
    return ok && WIFEXITED(st) && WEXITSTATUS(st) == 0;
}

static void test_ashmem(void) {
    struct stat st;
    int fd = open("/dev/ashmem", O_RDWR | O_CLOEXEC);
    check("ashmem_open", stat("/dev/ashmem", &st) == 0 && S_ISCHR(st.st_mode) && fd >= 0, NULL);
    if (fd < 0) return;

    char setn[FLC_ASHMEM_NAME_LEN] = "flc-m60-region";
    char getn[FLC_ASHMEM_NAME_LEN] = { 0 };
    check("ashmem_name", ioctl(fd, FLC_ASHMEM_SET_NAME, setn) == 0 &&
          ioctl(fd, FLC_ASHMEM_GET_NAME, getn) == 0 && strcmp(getn, "flc-m60-region") == 0, NULL);

    const size_t sz = 16384u;
    int s1 = ioctl(fd, FLC_ASHMEM_SET_SIZE, (void *)sz);
    long gsz = ioctl(fd, FLC_ASHMEM_GET_SIZE, 0);
    errno = 0;
    int s2 = ioctl(fd, FLC_ASHMEM_SET_SIZE, (void *)(sz * 2u));
    check("ashmem_size", s1 == 0 && gsz == (long)sz && s2 == -1 && errno == EINVAL, NULL);

    int pm1 = ioctl(fd, FLC_ASHMEM_SET_PROT_MASK, (void *)(unsigned long)(PROT_READ | PROT_WRITE));
    long gpm = ioctl(fd, FLC_ASHMEM_GET_PROT_MASK, 0);
    errno = 0;
    int pm2 = ioctl(fd, FLC_ASHMEM_SET_PROT_MASK, (void *)(unsigned long)(PROT_READ | PROT_WRITE | PROT_EXEC));
    check("ashmem_prot_narrow_only",
          pm1 == 0 && gpm == (PROT_READ | PROT_WRITE) && pm2 == -1 && errno == EINVAL, NULL);

    struct flc_ashmem_pin pin = { 0, 0 };
    unsigned long fid = 0;
    check("ashmem_pin_purge_fid",
          ioctl(fd, FLC_ASHMEM_PIN, &pin) == 0 &&
          ioctl(fd, FLC_ASHMEM_UNPIN, &pin) == 0 &&
          ioctl(fd, FLC_ASHMEM_GET_PIN_STATUS, 0) == 0 &&
          ioctl(fd, FLC_ASHMEM_PURGE_ALL_CACHE, 0) == 0 &&
          ioctl(fd, FLC_ASHMEM_GET_FILE_ID, &fid) == 0 && fid != 0, NULL);

    void *m = mmap(0, sz, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (m != MAP_FAILED) memcpy(m, "M60ASHM", 8);
    int dup_fd = dup(fd);
    long dsz = dup_fd >= 0 ? ioctl(dup_fd, FLC_ASHMEM_GET_SIZE, 0) : -1;
    check("ashmem_mmap_and_dup", m != MAP_FAILED && memcmp(m, "M60ASHM", 8) == 0 && dsz == (long)sz, NULL);
    if (dup_fd >= 0) close(dup_fd);

    /* 经 SCM_RIGHTS 跨进程传递 ashmem fd，验证子进程按 inode 查询到相同尺寸与内容 */
    int sp[2];
    int scm_ok = 0;
    if (socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0, sp) == 0) {
        pid_t pid = fork();
        if (pid == 0) {
            close(sp[0]);
            char buf[1] = { 0 };
            char cb[CMSG_SPACE(sizeof(int))];
            struct iovec iov = { buf, 1 };
            struct msghdr msg = { 0 };
            msg.msg_iov = &iov;
            msg.msg_iovlen = 1;
            msg.msg_control = cb;
            msg.msg_controllen = sizeof cb;
            if (recvmsg(sp[1], &msg, MSG_CMSG_CLOEXEC) <= 0) _exit(1);
            struct cmsghdr *cm = CMSG_FIRSTHDR(&msg);
            if (!cm) _exit(2);
            int rfd = -1;
            memcpy(&rfd, CMSG_DATA(cm), sizeof rfd);
            long rsz = ioctl(rfd, FLC_ASHMEM_GET_SIZE, 0);
            void *rm = mmap(0, sz, PROT_READ, MAP_SHARED, rfd, 0);
            int match = (rsz == (long)sz && rm != MAP_FAILED && memcmp(rm, "M60ASHM", 8) == 0);
            if (rm != MAP_FAILED) munmap(rm, sz);
            close(rfd);
            close(sp[1]);
            _exit(match ? 0 : 3);
        }
        close(sp[1]);
        char buf[1] = { 'A' };
        char cb[CMSG_SPACE(sizeof(int))];
        struct iovec iov = { buf, 1 };
        struct msghdr msg = { 0 };
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        msg.msg_control = cb;
        msg.msg_controllen = sizeof cb;
        struct cmsghdr *cm = CMSG_FIRSTHDR(&msg);
        cm->cmsg_level = SOL_SOCKET;
        cm->cmsg_type = SCM_RIGHTS;
        cm->cmsg_len = CMSG_LEN(sizeof(int));
        memcpy(CMSG_DATA(cm), &fd, sizeof fd);
        (void)!sendmsg(sp[0], &msg, 0);
        close(sp[0]);
        int st2 = 0;
        waitpid(pid, &st2, 0);
        scm_ok = WIFEXITED(st2) && WEXITSTATUS(st2) == 0;
    }
    check("ashmem_scm_rights_cross_proc", scm_ok, NULL);
    if (m != MAP_FAILED) munmap(m, sz);
    close(fd);

    /* 负例：任意普通文件 fd 不得被当成 ashmem 执行 SET_SIZE/GET_SIZE */
    const char *reg_path = "/data/local/tmp/m60_non_ashmem.tmp";
    int rfd = open(reg_path, O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    int rej_ok = 0;
    if (rfd >= 0) {
        errno = 0;
        int sr1 = ioctl(rfd, FLC_ASHMEM_SET_SIZE, (void *)sz);
        int e1 = errno;
        errno = 0;
        long sr2 = ioctl(rfd, FLC_ASHMEM_GET_SIZE, 0);
        int e2 = errno;
        struct stat rst;
        int fst_ok = (fstat(rfd, &rst) == 0 && rst.st_size == 0);
        rej_ok = (sr1 == -1 && e1 == ENOTTY && sr2 == -1 && e2 == ENOTTY && fst_ok);
        close(rfd);
        unlink(reg_path);
    }
    check("ashmem_reject_regular_file", rej_ok, NULL);

    /* 负例：去掉 PROT_WRITE 后，内核写封锁必须拒绝后续 PROT_WRITE mmap */
    int sfd = open("/dev/ashmem", O_RDWR | O_CLOEXEC);
    int seal_ok = 0;
    if (sfd >= 0) {
        int a1 = ioctl(sfd, FLC_ASHMEM_SET_SIZE, (void *)sz);
        int a2 = ioctl(sfd, FLC_ASHMEM_SET_PROT_MASK, (void *)(unsigned long)PROT_READ);
        void *wm = mmap(0, sz, PROT_READ | PROT_WRITE, MAP_SHARED, sfd, 0);
        void *rm = mmap(0, sz, PROT_READ, MAP_SHARED, sfd, 0);
        seal_ok = (a1 == 0 && a2 == 0 && wm == MAP_FAILED && rm != MAP_FAILED);
        if (wm != MAP_FAILED) munmap(wm, sz);
        if (rm != MAP_FAILED) munmap(rm, sz);
        close(sfd);
    }
    check("ashmem_prot_enforced_mmap", seal_ok, NULL);
}

static void *tid_proc_worker(void *arg) {
    int *ok = (int *)arg;
    pid_t tid = (pid_t)syscall(SYS_gettid);
    char path[64], buf[1024];
    snprintf(path, sizeof path, "/proc/%d/status", (int)tid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) { *ok = 0; return 0; }
    ssize_t n = read(fd, buf, sizeof buf - 1);
    close(fd);
    if (n <= 0) { *ok = 0; return 0; }
    buf[n] = '\0';
    char want[32];
    snprintf(want, sizeof want, "Pid:\t%d\n", (int)tid);
    *ok = (strstr(buf, want) != NULL);
    return 0;
}

static void test_proc_dirfd_and_tid(void) {
    int me = (int)getpid();
    char pdir[64], buf[1024], want[32];
    snprintf(pdir, sizeof pdir, "/proc/%d", me);
    int dfd = open(pdir, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    int sfd = dfd >= 0 ? openat(dfd, "status", O_RDONLY | O_CLOEXEC) : -1;
    int cfd = dfd >= 0 ? openat(dfd, "cmdline", O_RDONLY | O_CLOEXEC) : -1;
    ssize_t sn = sfd >= 0 ? read(sfd, buf, sizeof buf - 1) : -1;
    if (sn > 0) buf[sn] = '\0';
    snprintf(want, sizeof want, "Pid:\t%d\n", me);
    check("proc_self_dirfd_status_cmdline", dfd >= 0 && sfd >= 0 && cfd >= 0 && sn > 0 && strstr(buf, want) != NULL, NULL);
    if (cfd >= 0) close(cfd);
    if (sfd >= 0) close(sfd);
    if (dfd >= 0) close(dfd);

    int child_ok = 0;
    int p[2];
    if (pipe(p) == 0) {
        pid_t ch = fork();
        if (ch == 0) {
            close(p[1]);
            char c = 0;
            (void)!read(p[0], &c, 1);
            close(p[0]);
            _exit(0);
        }
        close(p[0]);
        snprintf(pdir, sizeof pdir, "/proc/%d", (int)ch);
        int cdf = open(pdir, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
        int csf = cdf >= 0 ? openat(cdf, "status", O_RDONLY | O_CLOEXEC) : -1;
        ssize_t cn = csf >= 0 ? read(csf, buf, sizeof buf - 1) : -1;
        if (cn > 0) buf[cn] = '\0';
        snprintf(want, sizeof want, "Pid:\t%d\n", (int)ch);
        child_ok = (cdf >= 0 && csf >= 0 && cn > 0 && strstr(buf, want) != NULL);
        if (csf >= 0) close(csf);
        if (cdf >= 0) close(cdf);
        char c = 'q';
        (void)!write(p[1], &c, 1);
        close(p[1]);
        waitpid(ch, 0, 0);
    }
    check("proc_child_dirfd_status", child_ok, NULL);

    int thr_ok = 0;
    pthread_t th;
    if (pthread_create(&th, 0, tid_proc_worker, &thr_ok) == 0) {
        pthread_join(th, 0);
    }
    check("proc_thread_tid_status", thr_ok, NULL);
}

static void test_props(void) {
    char v1[PROP_VALUE_MAX] = { 0 }, v2[PROP_VALUE_MAX] = { 0 }, v3[PROP_VALUE_MAX] = { 0 };
    __system_property_get("ro.dalvik.vm.enable_uffd_gc", v1);
    __system_property_get("dalvik.vm.usejit", v2);
    __system_property_get("ro.dalvik.vm.native.bridge", v3);
    check("props_a17_cc_gc",
          strcmp(v1, "false") == 0 && strcmp(v2, "true") == 0 && strcmp(v3, "0") == 0, NULL);
}

static void test_ownership(int require_root) {
    const char *tf = "/data/local/tmp/flc_m60_own_test";
    unlink(tf);
    int fd = open(tf, O_RDWR | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) { check("ownership_create", 0, tf); return; }
    if (!require_root) {
        errno = 0;
        int cr = fchown(fd, 0, 0);
        check("ownership_unpriv_fchown_eperm", cr == -1 && errno == EPERM, NULL);
        close(fd);
        unlink(tf);
        return;
    }
    if (geteuid() != 0) {
        int kfd = -1;
        long rr = syscall(__NR_reboot, (long)FLC_KSU_SUPER_MAGIC1, (long)FLC_KSU_SUPER_MAGIC2,
                          (long)FLC_KSU_REBOOT_GET_FD, &kfd);
        if (rr == 0 && kfd >= 0) {
            (void)ioctl(kfd, FLC_KSU_IOCTL_GRANT_ROOT, 0);
            close(kfd);
        }
    }
    if (geteuid() != 0) {
        check("ownership_root_acquired", 0, "euid!=0");
        close(fd);
        unlink(tf);
        return;
    }
    int c1 = fchown(fd, 1000, 1007);
    int c2 = fchmod(fd, 0711);
    struct stat st;
    int sr = fstat(fd, &st);
    (void)mkdir("/data/dalvik-cache", 0711);
    (void)mkdir("/data/dalvik-cache/arm64", 0711);
    int c3 = chown("/data/dalvik-cache/arm64", 0, 0);
    struct stat dst;
    int dsr = stat("/data/dalvik-cache/arm64", &dst);
    check("ownership_root_fchown_fchmod_dalvik_cache",
          c1 == 0 && c2 == 0 && sr == 0 && st.st_uid == 1000 && st.st_gid == 1007 &&
          (st.st_mode & 0777u) == 0711u && c3 == 0 && dsr == 0 && dst.st_uid == 0, NULL);
    close(fd);
    unlink(tf);
}

int main(int argc, char **argv) {
    setvbuf(stdout, 0, _IONBF, 0);
    int mode_root = (argc > 1 && strcmp(argv[1], "--mode=root") == 0);
    test_binder_device("/dev/binder");
    test_binder_device("/dev/hwbinder");
    test_binder_device("/dev/vndbinder");
    check("hwbinder_roundtrip", test_domain_roundtrip("/dev/hwbinder", 11, 2026), NULL);
    check("vndbinder_roundtrip", test_domain_roundtrip("/dev/vndbinder", 22, 3037), NULL);
    test_ashmem();
    test_proc_dirfd_and_tid();
    test_props();
    test_ownership(mode_root);
    printf("flc_m60_test: summary mode=%s pass=%d fail=%d result=%s\n",
           mode_root ? "root" : "default", g_pass, g_fail, g_fail == 0 ? "PASS" : "FAIL");
    return g_fail == 0 ? 0 : 1;
}
