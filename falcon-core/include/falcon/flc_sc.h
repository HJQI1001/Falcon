/* Falcon: ARM64 系统调用号与过滤器接口（架构 3.1 节原文） */
#ifndef FLC_SC_H
#define FLC_SC_H
#include <stddef.h>
#include <stdint.h>
#include <linux/filter.h>

/* ARM64 (asm-generic) 系统调用号 */
#define FLC_NR_setxattr_first 5   /* 5..16 *xattr 路径/fd 族 */
#define FLC_NR_xattr_last 16
#define FLC_NR_getcwd 17
#define FLC_NR_dup 23
#define FLC_NR_dup3 24
#define FLC_NR_fcntl 25
#define FLC_NR_inotify_add_watch 27
#define FLC_NR_ioctl 29
#define FLC_NR_mknodat 33
#define FLC_NR_mkdirat 34
#define FLC_NR_unlinkat 35
#define FLC_NR_symlinkat 36
#define FLC_NR_linkat 37
#define FLC_NR_renameat 38
#define FLC_NR_statfs 43
#define FLC_NR_truncate 45
#define FLC_NR_faccessat 48
#define FLC_NR_chdir 49
#define FLC_NR_fchmod 52
#define FLC_NR_fchmodat 53
#define FLC_NR_fchownat 54
#define FLC_NR_fchown 55
#define FLC_NR_openat 56
#define FLC_NR_close 57
#define FLC_NR_getdents64 61
#define FLC_NR_readlinkat 78
#define FLC_NR_newfstatat 79
#define FLC_NR_fstat 80
#define FLC_NR_utimensat 88
#define FLC_NR_waitid 95
#define FLC_NR_kill 129
#define FLC_NR_tkill 130
#define FLC_NR_tgkill 131
#define FLC_NR_rt_sigaction 134
#define FLC_NR_rt_sigprocmask 135
#define FLC_NR_rt_sigqueueinfo 138
#define FLC_NR_reboot 142
#define FLC_NR_setregid 143        /* 143..152 set*id/get*resid/setfs*id */
#define FLC_NR_setfsgid 152
#define FLC_NR_setpgid 154         /* 154..159 pgrp/sid/groups */
#define FLC_NR_setgroups 159
#define FLC_NR_uname 160
#define FLC_NR_prctl 167
#define FLC_NR_getpid 172          /* 172..178 getpid..gettid */
#define FLC_NR_gettid 178
#define FLC_NR_socket 198
#define FLC_NR_bind 200
#define FLC_NR_connect 203
#define FLC_NR_recvfrom 207
#define FLC_NR_getsockopt 209
#define FLC_NR_recvmsg 212
#define FLC_NR_clone 220
#define FLC_NR_execve 221
#define FLC_NR_mmap 222
#define FLC_NR_rt_tgsigqueueinfo 240
#define FLC_NR_wait4 260
#define FLC_NR_renameat2 276
#define FLC_NR_execveat 281
#define FLC_NR_statx 291
#define FLC_NR_clone3 435
#define FLC_NR_close_range 436
#define FLC_NR_openat2 437
#define FLC_NR_faccessat2 439

#define FLC_SECCOMP_COOKIE 0x5043u  /* SECCOMP_RET_DATA，区分宿主 zygote 过滤器的 SIGSYS */
#define FLC_BPF_MAX 512u

/* 返回指令条数。tramp 区间不得跨 4GiB 边界。 */
size_t flc_build_filter(struct sock_filter *f, uintptr_t tramp_lo, uintptr_t tramp_hi, uint32_t cloak_base);
#endif
