/* Falcon: 用户态 ELF 加载器接口（架构 3.1 节原文） */
#ifndef FLC_ULX_H
#define FLC_ULX_H
#include <elf.h>
#include <stdint.h>
#include "flc_base.h"

typedef struct flc_ulx_image {
    uintptr_t load_bias, map_lo, map_hi;
    uintptr_t entry, phdr;
    uint16_t  phnum, phent, e_type;
    uint64_t  max_align;            /* max(p_align, 页)；GSI Android 14 实测 0x10000 */
    uint32_t  gnu_features;         /* PT_GNU_PROPERTY 解析出的 AArch64 特性位：BTI=1, PAC=2 */
    char      interp[256];          /* PT_INTERP，空串 = 静态 */
} flc_ulx_image_t;

typedef struct flc_ulx_req {
    const char *guest_root, *guest_path;
    const char *const *argv, *const *envp;
    uint32_t shebang_depth;         /* 上限 4，超出 -ELOOP */
    int vpid_fd, cloak_base;
    uint32_t flags;                 /* bit0: seccomp 过滤器已继承，禁止重复安装 */
} flc_ulx_req_t;

flc_err_t flc_ulx_map(int fd, flc_ulx_image_t *out);          /* 匿名映射 + 拷贝 + mprotect */
void *flc_ulx_build_stack(const flc_ulx_req_t *, const flc_ulx_image_t *exe,
                         const flc_ulx_image_t *interp);    /* 返回 16B 对齐 sp */
_Noreturn void flc_ulx_enter(void *sp, uintptr_t entry);    /* asm: mov sp; 清 x0..x7; br */
#endif
