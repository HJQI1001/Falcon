/* Falcon: 共享三缓冲帧协议（架构 3.1 节原文） */
#ifndef FLC_GFX_H
#define FLC_GFX_H
#include <stdatomic.h>
#include <stdint.h>
#include "flc_poly.h"

#define FLC_FB_MAGIC FLC_POLY_FB_MAGIC /* 运行时多态共享帧缓冲魔数 */
#define FLC_FB_SLOTS 3u
#define FLC_FB_NONE  0xFFFFFFFFu

typedef struct flc_fb_slot { uint64_t frame_seq; uint64_t mono_ns; uint32_t crc32; uint32_t pad; } flc_fb_slot_t;
typedef struct flc_fb_header {         /* memfd 首页；像素区从 data_off 起 */
    uint32_t magic, version;
    uint32_t width, height;           /* 默认 720x1280 */
    uint32_t stride_bytes;            /* width*4, RGBA8888 */
    uint32_t data_off;                /* = FLC_PAGE_ALIGN_UP(sizeof(hdr)) */
    uint32_t slot_bytes;              /* = FLC_PAGE_ALIGN_UP(stride*height) */
    _Atomic uint32_t latest;          /* 最新完整帧槽位，初始 FLC_FB_NONE */
    _Atomic uint32_t reading;         /* 宿主正在读的槽位 */
    _Atomic uint64_t produced, consumed, dropped;
    flc_fb_slot_t slot[FLC_FB_SLOTS];
} flc_fb_header_t;

/* 生产者：选一个既非 latest 也非 reading 的槽 */
static inline uint32_t flc_fb_acquire_write(flc_fb_header_t *h) {
    uint32_t l = atomic_load(&h->latest), r = atomic_load(&h->reading);
    for (uint32_t i = 0; i < FLC_FB_SLOTS; i++) if (i != l && i != r) return i;
    return 0; /* 3 槽下不可达 */
}
static inline void flc_fb_publish(flc_fb_header_t *h, uint32_t i) {
    atomic_store(&h->latest, i); atomic_fetch_add(&h->produced, 1);
}
/* 消费者：占位后复查，保证生产者不会覆写正在上传的槽 */
static inline uint32_t flc_fb_acquire_read(flc_fb_header_t *h) {
    uint32_t l;
    do { l = atomic_load(&h->latest); if (l == FLC_FB_NONE) return l; atomic_store(&h->reading, l); }
    while (atomic_load(&h->latest) != l);
    return l;
}
static inline void flc_fb_release_read(flc_fb_header_t *h) { atomic_store(&h->reading, FLC_FB_NONE); }
#include <stddef.h>
/* 帧校验 CRC32（多项式 0xedb88320）：生产者与消费者共用 256 项查表实现 */
static inline void flc_crc32_init(uint32_t table[256]) {
    for (uint32_t i = 0; i < 256; i++) {
        uint32_t c = i;
        for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xedb88320u & (0u - (c & 1u)));
        table[i] = c;
    }
}
static inline uint32_t flc_crc32(const uint32_t table[256], const uint8_t *p, size_t n) {
    uint32_t c = 0xffffffffu;
    for (size_t i = 0; i < n; i++) c = table[(c ^ p[i]) & 0xffu] ^ (c >> 8);
    return ~c;
}
#endif
