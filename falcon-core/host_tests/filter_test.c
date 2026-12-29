/* Falcon 宿主单测：filter_test —— 用最小 cBPF 解释器验证 flc_build_filter（来自架构参考实现，29 个用例） */
/* 宿主机单测：用最小 cBPF 解释器跑 flc_build_filter 生成的过滤器 */
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <linux/audit.h>
#include <linux/seccomp.h>
#include <linux/sched.h>
#include <sys/mman.h>
#include "falcon/flc_sc.h"
static uint32_t run(const struct sock_filter *f, size_t n, const struct seccomp_data *d) {
    uint32_t A = 0;
    for (size_t pc = 0; pc < n; pc++) {
        const struct sock_filter *i = &f[pc];
        switch (i->code) {
        case BPF_LD|BPF_W|BPF_ABS: memcpy(&A, (const char *)d + i->k, 4); break;
        case BPF_ALU|BPF_AND|BPF_K: A &= i->k; break;
        case BPF_JMP|BPF_JEQ|BPF_K:  pc += A == i->k ? i->jt : i->jf; break;
        case BPF_JMP|BPF_JGE|BPF_K:  pc += A >= i->k ? i->jt : i->jf; break;
        case BPF_JMP|BPF_JGT|BPF_K:  pc += A >  i->k ? i->jt : i->jf; break;
        case BPF_JMP|BPF_JSET|BPF_K: pc += (A & i->k) ? i->jt : i->jf; break;
        case BPF_RET|BPF_K: return i->k;
        default: return 0xdeadbeef;
        }
    }
    return 0xdeadbeef;
}
#define LO 0x2000010000ull
#define HI 0x2000010100ull
#define CLOAK 32704u
int main(void) {
    static struct sock_filter f[FLC_BPF_MAX];
    size_t n = flc_build_filter(f, LO, HI, CLOAK);
    const uint32_t T = SECCOMP_RET_TRAP | FLC_SECCOMP_COOKIE, A = SECCOMP_RET_ALLOW, N = SECCOMP_RET_ERRNO | ENOSYS;
    struct { const char *name; int nr; uint64_t ip, a0, a1, a3; uint32_t want; } c[] = {
        {"openat outside", FLC_NR_openat, 1, 0,0,0, T}, {"openat in tramp", FLC_NR_openat, LO+32, 0,0,0, A},
        {"openat ip==hi", FLC_NR_openat, HI, 0,0,0, T},       {"openat ip other 4G", FLC_NR_openat, (LO&0xffffffffu), 0,0,0, T},
        {"read", 63, 1, 3,0,0, A},                      {"futex", 98, 1, 0,0,0, A},
        {"ioctl binder WRITE_READ", FLC_NR_ioctl, 1, 3, 0xc0306201u,0, T}, {"ioctl TCGETS", FLC_NR_ioctl, 1, 0, 0x5401u,0, A},
        {"ioctl ashmem SET_NAME", FLC_NR_ioctl, 1, 3, 0x41007701u,0, T},
        {"ioctl ashmem SET_SIZE", FLC_NR_ioctl, 1, 3, 0x40087703u,0, T},
        {"ioctl ashmem GET_SIZE", FLC_NR_ioctl, 1, 3, 0x00007704u,0, T},
        {"ioctl ashmem in tramp", FLC_NR_ioctl, LO+32, 3, 0x41007701u,0, A},
        {"fchmod trap", FLC_NR_fchmod, 1, 3, 0644u,0, T},
        {"fchown trap", FLC_NR_fchown, 1, 3, 0u,0, T},
        {"fchown in tramp", FLC_NR_fchown, LO+32, 3, 0u,0, A},
        {"ioctl ksu GET_INFO", FLC_NR_ioctl, 1, 3, 0x80104b01u,0, T},
        {"ioctl ksu GRANT_ROOT", FLC_NR_ioctl, 1, 3, 0x00004b02u,0, T},
        {"ioctl ksu SET_PROFILE", FLC_NR_ioctl, 1, 3, 0x40d84b04u,0, T},
        {"reboot magic", FLC_NR_reboot, 1, 0xfee1deadu, 0x28121969u,0, T},
        {"prctl ksu legacy", FLC_NR_prctl, 1, 0xdeadbeefu, 2,0, T},
        {"prctl ksu signext", FLC_NR_prctl, 1, 0xffffffffdeadbeefull, 2,0, T},
        {"prctl normal PR_SET_NAME", FLC_NR_prctl, 1, 15, 0,0, A},
        {"prctl ksu in tramp", FLC_NR_prctl, LO+32, 0xdeadbeefu, 2,0, A},
        {"mmap libbinder", FLC_NR_mmap, 1, 0,0, MAP_PRIVATE|MAP_NORESERVE, T}, {"mmap anon", FLC_NR_mmap, 1, 0,0, MAP_PRIVATE|MAP_ANONYMOUS, A},
        {"clone thread", FLC_NR_clone, 1, CLONE_THREAD|CLONE_VM,0,0, A}, {"clone fork", FLC_NR_clone, 1, 17,0,0, T},
        {"clone vfork", FLC_NR_clone, 1, CLONE_VM|CLONE_VFORK|17,0,0, T}, {"clone3", FLC_NR_clone3, 1, 0,0,0, N},
        {"close low", FLC_NR_close, 1, 5,0,0, A},             {"close cloaked", FLC_NR_close, 1, CLOAK+1,0,0, T},
        {"dup3 onto cloaked", FLC_NR_dup3, 1, 5, CLOAK,0, T}, {"dup3 from cloaked", FLC_NR_dup3, 1, CLOAK+8, 5,0, T},
        {"dup3 low", FLC_NR_dup3, 1, 5, 6,0, A},
        {"dup low", FLC_NR_dup, 1, 5,0,0, A},                 {"dup cloaked", FLC_NR_dup, 1, CLOAK,0,0, T},
        {"fcntl low", FLC_NR_fcntl, 1, 5,1,0, A},             {"fcntl cloaked", FLC_NR_fcntl, 1, CLOAK+8,0,0, T},
        /* fcntl 用例的 a3 字段用作 arg2（F_DUPFD 的最小目标 fd） */
        {"fcntl dupfd low target", FLC_NR_fcntl, 1, 5, 0, 6, A},
        {"fcntl dupfd cloaked target", FLC_NR_fcntl, 1, 5, 0, CLOAK, T},
        {"fcntl dupfd_cloexec cloaked target", FLC_NR_fcntl, 1, 5, 1030, CLOAK+3, T},
        {"fcntl dupfd_cloexec low target", FLC_NR_fcntl, 1, 5, 1030, 7, A},
        {"fcntl getfd arg high", FLC_NR_fcntl, 1, 5, 1, CLOAK, A},
        {"fcntl dupfd cloaked target in tramp", FLC_NR_fcntl, LO+32, 5, 0, CLOAK, A},
        {"dup cloaked in tramp", FLC_NR_dup, LO+32, CLOAK,0,0, A}, {"execve", FLC_NR_execve, 1, 0,0,0, T},
        {"getpid", 172, 1, 0,0,0, T}, {"getegid", 177, 1, 0,0,0, T}, {"gettid", 178, 1, 0,0,0, T}, {"sysinfo 179", 179, 1, 0,0,0, A},
        {"xattr 5", 5, 1,0,0,0, T}, {"xattr 16", 16, 1,0,0,0, T}, {"nr 4", 4, 1,0,0,0, A},
        {"setuid", 146, 1,0,0,0, T}, {"times 153", 153, 1,0,0,0, A}, {"rt_sigreturn", 139, 1,0,0,0, A}, {"rt_sigaction", 134, 1,0,0,0, T},
        {"uname", FLC_NR_uname, 1, 0,0,0, T}, {"uname in tramp", FLC_NR_uname, LO+32, 0,0,0, A},
        {"socket netlink route", FLC_NR_socket, 1, 16, 2, 0, T},
        {"socket tcp allow", FLC_NR_socket, 1, 2, 1, 0, A},
        {"socket netlink uevent allow", FLC_NR_socket, 1, 16, 2, 15, A},
        {"socket netlink in tramp", FLC_NR_socket, LO+32, 16, 2, 0, A},
        {"getsockopt peercred", FLC_NR_getsockopt, 1, 3, 1, 17, T},
        {"getsockopt so_error allow", FLC_NR_getsockopt, 1, 3, 1, 4, A},
        {"getsockopt in tramp", FLC_NR_getsockopt, LO+32, 3, 1, 17, A},
        {"recvfrom", FLC_NR_recvfrom, 1, 3, 0, 0, T},
        {"recvmsg", FLC_NR_recvmsg, 1, 3, 0, 0, T},
        {"recvmsg in tramp", FLC_NR_recvmsg, LO+32, 3, 0, 0, A},
    };
    int fail = 0, total = (int)(sizeof c / sizeof c[0]);
    for (int i = 0; i < total; i++) {
        struct seccomp_data d; memset(&d, 0, sizeof d);
        d.nr = c[i].nr; d.arch = AUDIT_ARCH_AARCH64; d.instruction_pointer = c[i].ip;
        d.args[0] = c[i].a0; d.args[1] = c[i].a1; d.args[3] = c[i].a3;
        if (c[i].nr == FLC_NR_fcntl) d.args[2] = c[i].a3;
        if (c[i].nr == FLC_NR_socket || c[i].nr == FLC_NR_getsockopt) d.args[2] = c[i].a3;
        uint32_t got = run(f, n, &d);
        if (got != c[i].want) { printf("FAIL %s got=%08x want=%08x\n", c[i].name, got, c[i].want); fail++; }
    }
    printf("insns=%zu cases=%d fail=%d\n", n, total, fail);
    return fail != 0;
}
