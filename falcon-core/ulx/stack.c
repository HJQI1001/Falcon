/* Falcon ULX: 在新的匿名栈上构造 argc/argv/envp/auxv/AT_RANDOM/字符串区。
 * 布局（低 -> 高）：argc, argv[], NULL, envp[], NULL, auxv[], AT_NULL, 随机 16 字节, 字符串区 */
#include <elf.h>
#include <asm/unistd.h>
#include <linux/fcntl.h>
#include <sys/mman.h>
#include "ulx_priv.h"

#ifndef AT_MINSIGSTKSZ
#define AT_MINSIGSTKSZ 51
#endif

#define FLC_STACK_MIN_SIZE (1u << 20)   /* 1 MiB 初始栈下限 */
#define FLC_STACK_DEF_SIZE (8u << 20)   /* 8 MiB 默认栈上限（匹配 ART 隐式栈溢出保护区要求） */
#define FLC_STACK_HEADROOM (128u << 10) /* 保留 128 KiB 给 ulx 自身栈帧，避免覆盖返回前局部变量 */
#define FLC_RLIMIT_STACK   3
#define FLC_AUX_MAX 32

struct flc_rlimit64 {
    uint64_t rlim_cur;
    uint64_t rlim_max;
};

static int parse_hex_u64(const char *s, uintptr_t *out, const char **end) {
    uintptr_t v = 0;
    int any = 0;
    while (*s) {
        char c = *s;
        uintptr_t d;
        if (c >= '0' && c <= '9') d = (uintptr_t)(c - '0');
        else if (c >= 'a' && c <= 'f') d = (uintptr_t)(10 + c - 'a');
        else if (c >= 'A' && c <= 'F') d = (uintptr_t)(10 + c - 'A');
        else break;
        v = (v << 4) | d;
        any = 1;
        s++;
    }
    if (!any) return 0;
    *out = v;
    if (end) *end = s;
    return 1;
}

/* 读取宿主 /proc/self/maps 中真实 [stack] VMA 的 [lo, hi)，供 ART/bionic 主线程栈边界一致 */
static int find_kernel_stack_vma(uintptr_t *lo_out, uintptr_t *hi_out) {
    long fd = flc_sys4(__NR_openat, -100, "/proc/self/maps", O_RDONLY | O_CLOEXEC, 0);
    if (fd < 0) return -1;
    char *buf = flc_scratch_alloc(65536u);
    if (!buf) { flc_sys1(__NR_close, fd); return -1; }
    size_t n = 0;
    while (n + 1u < 65536u) {
        long r = flc_sys3(__NR_read, fd, buf + n, 65535u - n);
        if (r <= 0) break;
        n += (size_t)r;
    }
    flc_sys1(__NR_close, fd);
    buf[n] = '\0';
    int found = -1;
    char *line = buf;
    while (*line) {
        char *nl = strchr(line, '\n');
        if (nl) *nl = '\0';
        if (strstr(line, "[stack]")) {
            uintptr_t lo = 0, hi = 0;
            const char *p = 0;
            if (parse_hex_u64(line, &lo, &p) && *p == '-' && parse_hex_u64(p + 1, &hi, 0) && hi > lo) {
                *lo_out = lo;
                *hi_out = hi;
                found = 0;
                break;
            }
        }
        if (!nl) break;
        line = nl + 1;
    }
    flc_scratch_free(buf, 65536u);
    return found;
}

void *flc_ulx_build_stack(const flc_ulx_req_t *req, const flc_ulx_image_t *exe, const flc_ulx_image_t *interp) {
    size_t ps = g_pc_host_page_size;
    size_t req_sz = FLC_STACK_DEF_SIZE;
    struct flc_rlimit64 rl;
    if (flc_sys4(__NR_prlimit64, 0, FLC_RLIMIT_STACK, 0, &rl) == 0 && rl.rlim_cur > 0) {
        if (rl.rlim_cur < FLC_STACK_MIN_SIZE) req_sz = FLC_STACK_MIN_SIZE;
        else if (rl.rlim_cur > FLC_STACK_DEF_SIZE) req_sz = FLC_STACK_DEF_SIZE;
        else req_sz = (size_t)rl.rlim_cur;
    }
    size_t ssz = (req_sz + ps - 1) & ~(ps - 1);
    uintptr_t top = 0;
    uintptr_t cur_sp = (uintptr_t)__builtin_frame_address(0);
    uintptr_t k_lo = 0, k_hi = 0;
    /* 优先直接落在真实内核 [stack] VMA 上并按页向下触发扩展，避免 bionic 误判主线程栈顶/栈底 */
    if (find_kernel_stack_vma(&k_lo, &k_hi) == 0 && cur_sp >= k_lo && cur_sp <= k_hi && k_hi > ssz + ps) {
        uintptr_t target_lo = k_hi - ssz;
        uintptr_t touch = k_lo;
        while (touch > target_lo) {
            touch -= ps;
            *(volatile char *)touch = 0;
        }
        if (cur_sp > target_lo + FLC_STACK_HEADROOM + (64u << 10)) {
            top = (cur_sp - FLC_STACK_HEADROOM) & ~(uintptr_t)15;
        }
    }
    if (!top) {
        /* 回落：匿名栈并预留底部 PROT_NONE 保护页 */
        long m = flc_sys6(__NR_mmap, 0, ssz + ps, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_STACK, -1, 0);
        if (flc_is_err(m)) return 0;
        (void)flc_sys3(__NR_mprotect, m, ps, PROT_NONE);
        top = ((uintptr_t)m + ssz + ps) & ~(uintptr_t)15;
    }

    int argc = 0, envc = 0;
    while (req->argv && req->argv[argc]) argc++;
    while (req->envp && req->envp[envc]) envc++;

    /* 先把字符串放到栈顶下方 */
    uintptr_t p = top;
    uintptr_t argp[/*argc*/ 512];
    uintptr_t envpp[512];
    if (argc > 511 || envc > 511) return 0;
    const char *execfn = req->guest_path ? req->guest_path : "";
    size_t l = strlen(execfn) + 1;
    p -= l;
    memcpy((void *)p, execfn, l);
    uintptr_t execfn_addr = p;
    for (int i = envc - 1; i >= 0; i--) {
        l = strlen(req->envp[i]) + 1;
        p -= l;
        memcpy((void *)p, req->envp[i], l);
        envpp[i] = p;
    }
    for (int i = argc - 1; i >= 0; i--) {
        l = strlen(req->argv[i]) + 1;
        p -= l;
        memcpy((void *)p, req->argv[i], l);
        argp[i] = p;
    }
    /* AT_RANDOM 16 字节 */
    p -= 16;
    p &= ~(uintptr_t)15;
    uintptr_t random_addr = p;
    if (flc_sys3(__NR_getrandom, (void *)p, 16, 0) != 16) memset((void *)p, 0x5a, 16);
    p -= 16; /* 平台字符串 */
    uintptr_t platform_addr = p;
    memcpy((void *)p, "aarch64", 8);

    /* auxv */
    uint64_t aux[FLC_AUX_MAX][2];
    int na = 0;
#define AUX(t, v) do { aux[na][0] = (t); aux[na][1] = (uint64_t)(v); na++; } while (0)
    AUX(AT_PHDR, exe->phdr);
    AUX(AT_PHENT, exe->phent);
    AUX(AT_PHNUM, exe->phnum);
    AUX(AT_PAGESZ, ps);
    AUX(AT_BASE, interp ? interp->load_bias : 0);
    AUX(AT_FLAGS, 0);
    AUX(AT_ENTRY, exe->entry);
    /* AT_UID/EUID/GID/EGID 填虚拟凭据（架构 PRD M2：auxv 填虚拟值）。
     * 来源：ulx_main 在构造栈之前已调用 flc_cred_from_slot()，它从 vpid 表本进程槽位的
     * vuid/vgid 初始化 g_flc 的凭据（servicemanager 槽位为 1000，flc_guest_init/shell 默认 2000），
     * 之后 Guest 的 set*uid/set*gid 也只更新 g_flc，所以这里取 g_flc 的当前虚拟值。
     * 回退：没有 vpid 表或找不到本进程槽位时，flc_cred_from_slot() 把虚拟凭据置为 2000（shell）。 */
    AUX(AT_UID, g_flc.ruid);
    AUX(AT_EUID, g_flc.euid);
    AUX(AT_GID, g_flc.rgid);
    AUX(AT_EGID, g_flc.egid);
    AUX(AT_HWCAP, g_ulx_hwcap);
    AUX(AT_CLKTCK, 100);
    AUX(AT_SECURE, 0);
    AUX(AT_RANDOM, random_addr);
    AUX(AT_HWCAP2, g_ulx_hwcap2);
    if (g_ulx_minsigstksz) AUX(AT_MINSIGSTKSZ, g_ulx_minsigstksz);
    AUX(AT_EXECFN, execfn_addr);
    AUX(AT_PLATFORM, platform_addr);
    AUX(AT_NULL, 0);
#undef AUX

    size_t words = 1 + (size_t)argc + 1 + (size_t)envc + 1 + (size_t)na * 2;
    uintptr_t sp = p - words * 8;
    sp &= ~(uintptr_t)15;
    uint64_t *w = (uint64_t *)sp;
    *w++ = (uint64_t)argc;
    for (int i = 0; i < argc; i++) *w++ = argp[i];
    *w++ = 0;
    for (int i = 0; i < envc; i++) *w++ = envpp[i];
    *w++ = 0;
    for (int i = 0; i < na; i++) { *w++ = aux[i][0]; *w++ = aux[i][1]; }
    return (void *)sp;
}
