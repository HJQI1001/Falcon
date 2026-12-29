/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): 虚拟 Gralloc5（IAllocator-V2 / AIMapper_V5）与 hwvulkan HAL 公共 ABI 头文件。
 * 本文件为原创 C17 实现，可同时被宿主机单测与 Android NDK Guest 组件引用。 */
#ifndef FLC_GRALLOC_ABI_H
#define FLC_GRALLOC_ABI_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>

/* 兼容 Android native_handle_t 的布局 */
typedef struct flc_native_handle {
    int version; /* sizeof(flc_native_handle_t) = 12 */
    int numFds;  /* 固定为 1（backing memfd） */
    int numInts; /* 固定为 FLC_GRALLOC_NUM_INTS (16) */
    int data[0];
} flc_native_handle_t;

#define FLC_GRALLOC_MAGIC     0x464C4735u /* "FLG5" */
#define FLC_GRALLOC_ABI_VER   1u
#define FLC_GRALLOC_NUM_FDS   1
#define FLC_GRALLOC_NUM_INTS  16
#define FLC_GRALLOC_MAX_DIM   8192u
#define FLC_GRALLOC_MAX_LAYER 64u
#define FLC_GRALLOC_MAX_BYTES (256ull << 20)
#define FLC_GRALLOC_ALIGN_B   65536ull /* 同时满足 4KB/16KB/64KB 页对齐 */

/* 句柄内 16 个整型槽位索引 */
enum flc_gralloc_int_idx {
    FLC_GI_MAGIC       = 0,
    FLC_GI_ABI_VER     = 1,
    FLC_GI_WIDTH       = 2,
    FLC_GI_HEIGHT      = 3,
    FLC_GI_STRIDE_PX   = 4,
    FLC_GI_FORMAT      = 5,
    FLC_GI_LAYER_COUNT = 6,
    FLC_GI_USAGE_LO    = 7,
    FLC_GI_USAGE_HI    = 8,
    FLC_GI_SIZE_LO     = 9,
    FLC_GI_SIZE_HI     = 10,
    FLC_GI_BUFID_LO    = 11,
    FLC_GI_BUFID_HI    = 12,
    FLC_GI_DATASPACE   = 13,
    FLC_GI_BLEND_MODE  = 14,
    FLC_GI_FLAGS       = 15
};

/* 完整定长 Gralloc 句柄（含 1 个 fd 与 16 个 int） */
typedef struct flc_gralloc_handle {
    int version;
    int numFds;
    int numInts;
    int fd;
    int ints[FLC_GRALLOC_NUM_INTS];
} flc_gralloc_handle_t;

_Static_assert(sizeof(flc_native_handle_t) == 12, "flc_native_handle_t header size");
_Static_assert(sizeof(flc_gralloc_handle_t) == 12 + (FLC_GRALLOC_NUM_FDS + FLC_GRALLOC_NUM_INTS) * 4,
               "flc_gralloc_handle_t size");

/* Android 像素格式常量（与 AOSP HAL_PIXEL_FORMAT_* 一致） */
enum flc_hal_pixel_format {
    FLC_PF_RGBA_8888            = 1,
    FLC_PF_RGBX_8888            = 2,
    FLC_PF_RGB_888              = 3,
    FLC_PF_RGB_565              = 4,
    FLC_PF_BGRA_8888            = 5,
    FLC_PF_RGBA_FP16            = 22,
    FLC_PF_BLOB                 = 33,
    FLC_PF_IMPLEMENTATION_DEF   = 34,
    FLC_PF_YCBCR_420_888        = 35,
    FLC_PF_RGBA_1010102         = 43,
    FLC_PF_YV12                 = 0x32315659
};

/* DRM FourCC 常量 */
#define FLC_FOURCC_AB24 0x34324241u /* 'AB24' */
#define FLC_FOURCC_XB24 0x34324258u /* 'XB24' */
#define FLC_FOURCC_BG24 0x34324742u /* 'BG24' */
#define FLC_FOURCC_RG16 0x36314752u /* 'RG16' */
#define FLC_FOURCC_AR24 0x34325241u /* 'AR24' */
#define FLC_FOURCC_AB4H 0x48344241u /* 'AB4H' */
#define FLC_FOURCC_NV12 0x3231564eu /* 'NV12' */
#define FLC_FOURCC_AB30 0x30334241u /* 'AB30' */

/* 布局计算结果 */
typedef struct flc_gralloc_layout {
    uint32_t width;
    uint32_t height;
    uint32_t layer_count;
    int32_t  format;
    uint32_t bpp;
    uint32_t stride_px;
    uint32_t stride_bytes;
    uint32_t fourcc;
    uint32_t num_planes;
    uint64_t alloc_size;
} flc_gralloc_layout_t;

/* 校验宽高/层数/格式并计算 64 字节行对齐与 64KB 尺寸对齐（零溢出） */
static inline int flc_gralloc_calc_layout(uint32_t width, uint32_t height, uint32_t layer_count,
                                          int32_t format, flc_gralloc_layout_t *out) {
    if (!out) return -1;
    if (width == 0u || height == 0u || width > FLC_GRALLOC_MAX_DIM || height > FLC_GRALLOC_MAX_DIM) {
        return -1;
    }
    if (layer_count == 0u || layer_count > FLC_GRALLOC_MAX_LAYER) return -1;

    uint32_t bpp = 0u;
    uint32_t fourcc = 0u;
    uint32_t num_planes = 1u;
    uint32_t stride_px = 0u;
    uint64_t stride_bytes = 0ull;
    uint64_t layer_bytes = 0ull;

    switch (format) {
    case FLC_PF_RGBA_8888:
    case FLC_PF_IMPLEMENTATION_DEF:
        bpp = 4u; fourcc = FLC_FOURCC_AB24; break;
    case FLC_PF_RGBX_8888:
        bpp = 4u; fourcc = FLC_FOURCC_XB24; break;
    case FLC_PF_RGB_888:
        bpp = 3u; fourcc = FLC_FOURCC_BG24; break;
    case FLC_PF_RGB_565:
        bpp = 2u; fourcc = FLC_FOURCC_RG16; break;
    case FLC_PF_BGRA_8888:
        bpp = 4u; fourcc = FLC_FOURCC_AR24; break;
    case FLC_PF_RGBA_FP16:
        bpp = 8u; fourcc = FLC_FOURCC_AB4H; break;
    case FLC_PF_RGBA_1010102:
        bpp = 4u; fourcc = FLC_FOURCC_AB30; break;
    case FLC_PF_BLOB:
        if (height != 1u) return -1;
        bpp = 1u;
        fourcc = 0u;
        stride_px = width;
        stride_bytes = width;
        layer_bytes = width;
        break;
    case FLC_PF_YCBCR_420_888:
    case FLC_PF_YV12:
        bpp = 1u;
        fourcc = FLC_FOURCC_NV12;
        num_planes = 2u;
        stride_px = (width + 63u) & ~63u;
        stride_bytes = stride_px;
        layer_bytes = stride_bytes * (uint64_t)height;
        layer_bytes += (stride_bytes * (uint64_t)((height + 1u) / 2u));
        break;
    default:
        return -1;
    }

    if (format != FLC_PF_BLOB && format != FLC_PF_YCBCR_420_888 && format != FLC_PF_YV12) {
        /* 像素步长按 64 字节行对齐向上取整：RGB_888 对齐到 64 像素确保 bytes % 64 == 0 */
        uint32_t align_px = 64u / bpp;
        if (bpp == 3u) align_px = 64u;
        if (align_px == 0u) align_px = 1u;
        stride_px = ((width + align_px - 1u) / align_px) * align_px;
        if (stride_px < width) return -1;
        stride_bytes = (uint64_t)stride_px * (uint64_t)bpp;
        layer_bytes = stride_bytes * (uint64_t)height;
    }

    if (layer_bytes == 0ull || layer_bytes > FLC_GRALLOC_MAX_BYTES / (uint64_t)layer_count) {
        return -1;
    }
    uint64_t total = layer_bytes * (uint64_t)layer_count;
    if (total > FLC_GRALLOC_MAX_BYTES - (FLC_GRALLOC_ALIGN_B - 1ull)) return -1;
    uint64_t aligned = (total + (FLC_GRALLOC_ALIGN_B - 1ull)) & ~(FLC_GRALLOC_ALIGN_B - 1ull);
    if (aligned == 0ull || aligned > FLC_GRALLOC_MAX_BYTES) return -1;

    out->width = width;
    out->height = height;
    out->layer_count = layer_count;
    out->format = format;
    out->bpp = bpp;
    out->stride_px = stride_px;
    out->stride_bytes = (uint32_t)stride_bytes;
    out->fourcc = fourcc;
    out->num_planes = num_planes;
    out->alloc_size = aligned;
    return 0;
}

static inline int flc_gralloc_validate_handle(const flc_native_handle_t *nh) {
    if (!nh) return 0;
    if (nh->version != (int)sizeof(flc_native_handle_t)) return 0;
    if (nh->numFds != FLC_GRALLOC_NUM_FDS || nh->numInts != FLC_GRALLOC_NUM_INTS) return 0;
    const int *ints = nh->data + nh->numFds;
    if ((uint32_t)ints[FLC_GI_MAGIC] != FLC_GRALLOC_MAGIC) return 0;
    if ((uint32_t)ints[FLC_GI_ABI_VER] != FLC_GRALLOC_ABI_VER) return 0;
    return 1;
}

static inline uint64_t flc_gralloc_join_u64(int lo, int hi) {
    return ((uint64_t)(uint32_t)hi << 32) | (uint64_t)(uint32_t)lo;
}

/* ==== AIMapper_V5 Stable-C ABI（与 Android 17 libui.so 偏移实测 1:1 对齐） ==== */
#define FLC_AIMAPPER_VERSION_5 5u

enum flc_aimapper_error {
    FLC_AIMAPPER_ERROR_NONE           = 0,
    FLC_AIMAPPER_ERROR_BAD_DESCRIPTOR = 1,
    FLC_AIMAPPER_ERROR_BAD_BUFFER     = 2,
    FLC_AIMAPPER_ERROR_BAD_VALUE      = 3,
    FLC_AIMAPPER_ERROR_NO_RESOURCES   = 5,
    FLC_AIMAPPER_ERROR_UNSUPPORTED    = 7
};

enum flc_std_metadata_type {
    FLC_SM_BUFFER_ID              = 1,
    FLC_SM_NAME                   = 2,
    FLC_SM_WIDTH                  = 3,
    FLC_SM_HEIGHT                 = 4,
    FLC_SM_LAYER_COUNT            = 5,
    FLC_SM_PIXEL_FORMAT_REQUESTED = 6,
    FLC_SM_PIXEL_FORMAT_FOURCC    = 7,
    FLC_SM_PIXEL_FORMAT_MODIFIER  = 8,
    FLC_SM_USAGE                  = 9,
    FLC_SM_ALLOCATION_SIZE        = 10,
    FLC_SM_PROTECTED_CONTENT      = 11,
    FLC_SM_COMPRESSION            = 12,
    FLC_SM_INTERLACED             = 13,
    FLC_SM_CHROMA_SITING          = 14,
    FLC_SM_PLANE_LAYOUTS          = 15,
    FLC_SM_CROP                   = 16,
    FLC_SM_DATASPACE              = 17,
    FLC_SM_BLEND_MODE             = 18,
    FLC_SM_STRIDE                 = 23
};

typedef struct flc_aimapper_rect {
    int32_t left;
    int32_t top;
    int32_t right;
    int32_t bottom;
} flc_aimapper_rect_t;

typedef struct flc_aimapper_metadata_type {
    const char *name;
    int64_t value;
} flc_aimapper_metadata_type_t;

typedef struct flc_aimapper_metadata_desc {
    flc_aimapper_metadata_type_t metadataType;
    const char *description;
    int isGettable;
    int isSettable;
    uint8_t reserved[32];
} flc_aimapper_metadata_desc_t;

typedef void (*flc_dump_cb_t)(void *context, const char *key, const void *value, size_t valueSize);
typedef void (*flc_dump_begin_cb_t)(void *context);

typedef struct flc_aimapper_v5 {
    int32_t (*importBuffer)(const flc_native_handle_t *handle, const flc_native_handle_t **outHandle);
    int32_t (*freeBuffer)(const flc_native_handle_t *buffer);
    int32_t (*getTransportSize)(const flc_native_handle_t *buffer, uint32_t *outNumFds, uint32_t *outNumInts);
    int32_t (*lock)(const flc_native_handle_t *buffer, uint64_t cpuUsage, flc_aimapper_rect_t accessRegion,
                    int acquireFence, void **outData);
    int32_t (*unlock)(const flc_native_handle_t *buffer, int *releaseFence);
    int32_t (*flushLockedBuffer)(const flc_native_handle_t *buffer);
    int32_t (*rereadLockedBuffer)(const flc_native_handle_t *buffer);
    int32_t (*getMetadata)(const flc_native_handle_t *buffer, flc_aimapper_metadata_type_t metadataType,
                           void *outData, size_t outDataSize);
    int32_t (*getStandardMetadata)(const flc_native_handle_t *buffer, int64_t standardMetadataType,
                                   void *outData, size_t outDataSize);
    int32_t (*setMetadata)(const flc_native_handle_t *buffer, flc_aimapper_metadata_type_t metadataType,
                           const void *metadata, size_t metadataSize);
    int32_t (*setStandardMetadata)(const flc_native_handle_t *buffer, int64_t standardMetadataType,
                                   const void *metadata, size_t metadataSize);
    int32_t (*listSupportedMetadataTypes)(const flc_aimapper_metadata_desc_t **outList,
                                          size_t *outNumberOfMetadataTypes);
    int32_t (*dumpBuffer)(const flc_native_handle_t *buffer, flc_dump_cb_t callback, void *context);
    int32_t (*dumpAllBuffers)(flc_dump_begin_cb_t beginCb, flc_dump_cb_t cb, void *context);
    int32_t (*getReservedRegion)(const flc_native_handle_t *buffer, void **outReservedRegion,
                                 uint64_t *outReservedSize);
} flc_aimapper_v5_t;

typedef struct flc_aimapper {
    uint32_t version;
    flc_aimapper_v5_t v5;
} flc_aimapper_t;

_Static_assert(offsetof(flc_aimapper_t, v5.importBuffer) == 0x08, "AIMapper importBuffer offset");
_Static_assert(offsetof(flc_aimapper_t, v5.freeBuffer) == 0x10, "AIMapper freeBuffer offset");
_Static_assert(offsetof(flc_aimapper_t, v5.getTransportSize) == 0x18, "AIMapper getTransportSize offset");
_Static_assert(offsetof(flc_aimapper_t, v5.lock) == 0x20, "AIMapper lock offset");
_Static_assert(offsetof(flc_aimapper_t, v5.unlock) == 0x28, "AIMapper unlock offset");
_Static_assert(offsetof(flc_aimapper_t, v5.getMetadata) == 0x40, "AIMapper getMetadata offset");
_Static_assert(offsetof(flc_aimapper_t, v5.getStandardMetadata) == 0x48, "AIMapper getStandardMetadata offset");
_Static_assert(offsetof(flc_aimapper_t, v5.setMetadata) == 0x50, "AIMapper setMetadata offset");
_Static_assert(offsetof(flc_aimapper_t, v5.setStandardMetadata) == 0x58, "AIMapper setStandardMetadata offset");
_Static_assert(offsetof(flc_aimapper_t, v5.listSupportedMetadataTypes) == 0x60, "AIMapper list offset");
_Static_assert(offsetof(flc_aimapper_t, v5.dumpBuffer) == 0x68, "AIMapper dumpBuffer offset");
_Static_assert(offsetof(flc_aimapper_t, v5.dumpAllBuffers) == 0x70, "AIMapper dumpAllBuffers offset");
_Static_assert(offsetof(flc_aimapper_t, v5.getReservedRegion) == 0x78, "AIMapper getReservedRegion offset");

/* ==== StandardMetadata 字节流编码器（对齐 Android 17 libui.so Gralloc5Mapper） ==== */
#define FLC_SM_TYPE_NAME "android.hardware.graphics.common.StandardMetadataType"
#define FLC_SM_TYPE_LEN  53u
#define FLC_COMP_TYPE_NAME "android.hardware.graphics.common.Compression"
#define FLC_INT_TYPE_NAME  "android.hardware.graphics.common.Interlaced"
#define FLC_CHROMA_TYPE_NAME "android.hardware.graphics.common.ChromaSiting"
#define FLC_PL_COMP_TYPE_NAME "android.hardware.graphics.common.PlaneLayoutComponentType"

typedef struct flc_enc {
    uint8_t *buf;
    size_t cap;
    size_t pos;
} flc_enc_t;

static inline void flc_enc_put(flc_enc_t *e, const void *src, size_t n) {
    if (e->buf && e->pos + n <= e->cap) memcpy(e->buf + e->pos, src, n);
    e->pos += n;
}

static inline void flc_enc_i64(flc_enc_t *e, int64_t v) { flc_enc_put(e, &v, 8); }
static inline void flc_enc_u64(flc_enc_t *e, uint64_t v) { flc_enc_put(e, &v, 8); }
static inline void flc_enc_i32(flc_enc_t *e, int32_t v) { flc_enc_put(e, &v, 4); }
static inline void flc_enc_u32(flc_enc_t *e, uint32_t v) { flc_enc_put(e, &v, 4); }

static inline void flc_enc_str(flc_enc_t *e, const char *s, size_t len) {
    flc_enc_i64(e, (int64_t)len);
    if (len) flc_enc_put(e, s, len);
}

static inline void flc_enc_std_hdr(flc_enc_t *e, int64_t std_type) {
    flc_enc_str(e, FLC_SM_TYPE_NAME, FLC_SM_TYPE_LEN);
    flc_enc_i64(e, std_type);
}

static inline void flc_enc_ext_type(flc_enc_t *e, const char *name, int64_t val) {
    flc_enc_str(e, name, strlen(name));
    flc_enc_i64(e, val);
}

static inline int32_t flc_enc_finish(const flc_enc_t *e) {
    return (int32_t)e->pos;
}

static inline int32_t flc_gralloc_encode_std_u64(int64_t std_type, uint64_t val, void *out, size_t cap) {
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, std_type);
    flc_enc_u64(&e, val);
    return flc_enc_finish(&e);
}

static inline int32_t flc_gralloc_encode_std_i32(int64_t std_type, int32_t val, void *out, size_t cap) {
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, std_type);
    flc_enc_i32(&e, val);
    return flc_enc_finish(&e);
}

static inline int32_t flc_gralloc_encode_std_u32(int64_t std_type, uint32_t val, void *out, size_t cap) {
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, std_type);
    flc_enc_u32(&e, val);
    return flc_enc_finish(&e);
}

static inline int32_t flc_gralloc_encode_std_str(int64_t std_type, const char *s, void *out, size_t cap) {
    size_t slen = s ? strlen(s) : 0u;
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, std_type);
    flc_enc_str(&e, s ? s : "", slen);
    return flc_enc_finish(&e);
}

static inline int32_t flc_gralloc_encode_std_ext(int64_t std_type, const char *name, int64_t val,
                                                 void *out, size_t cap) {
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, std_type);
    flc_enc_ext_type(&e, name, val);
    return flc_enc_finish(&e);
}

static inline int32_t flc_gralloc_encode_std_crop(uint32_t width, uint32_t height, void *out, size_t cap) {
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, FLC_SM_CROP);
    flc_enc_i64(&e, 1); /* 1 个 Rect */
    flc_enc_i32(&e, 0);
    flc_enc_i32(&e, 0);
    flc_enc_i32(&e, (int32_t)width);
    flc_enc_i32(&e, (int32_t)height);
    return flc_enc_finish(&e);
}

static inline void flc_enc_pl_comp(flc_enc_t *e, int64_t comp_bit, int64_t off_bits, int64_t size_bits) {
    flc_enc_ext_type(e, FLC_PL_COMP_TYPE_NAME, comp_bit);
    flc_enc_i64(e, off_bits);
    flc_enc_i64(e, size_bits);
}

static inline int32_t flc_gralloc_encode_std_plane_layouts(const flc_gralloc_layout_t *ly,
                                                           void *out, size_t cap) {
    if (!ly) return -FLC_AIMAPPER_ERROR_BAD_VALUE;
    flc_enc_t e = { (uint8_t *)out, cap, 0 };
    flc_enc_std_hdr(&e, FLC_SM_PLANE_LAYOUTS);

    if (ly->format == FLC_PF_YCBCR_420_888 || ly->format == FLC_PF_YV12) {
        int64_t y_size = (int64_t)ly->stride_bytes * (int64_t)ly->height;
        int64_t uv_h = (int64_t)((ly->height + 1u) / 2u);
        int64_t uv_size = (int64_t)ly->stride_bytes * uv_h;
        flc_enc_i64(&e, 2); /* Y + interleaved UV */
        flc_enc_i64(&e, 1);
        flc_enc_pl_comp(&e, 1, 0, 8); /* Y */
        flc_enc_i64(&e, 0);
        flc_enc_i64(&e, 8);
        flc_enc_i64(&e, (int64_t)ly->stride_bytes);
        flc_enc_i64(&e, (int64_t)ly->width);
        flc_enc_i64(&e, (int64_t)ly->height);
        flc_enc_i64(&e, y_size);
        flc_enc_i64(&e, 1);
        flc_enc_i64(&e, 1);
        flc_enc_i64(&e, 2);
        flc_enc_pl_comp(&e, 2, 0, 8); /* CB */
        flc_enc_pl_comp(&e, 4, 8, 8); /* CR */
        flc_enc_i64(&e, y_size);
        flc_enc_i64(&e, 16);
        flc_enc_i64(&e, (int64_t)ly->stride_bytes);
        flc_enc_i64(&e, (int64_t)((ly->width + 1u) / 2u));
        flc_enc_i64(&e, uv_h);
        flc_enc_i64(&e, uv_size);
        flc_enc_i64(&e, 2);
        flc_enc_i64(&e, 2);
        return flc_enc_finish(&e);
    }

    int64_t plane_size = (int64_t)ly->stride_bytes * (int64_t)ly->height;
    flc_enc_i64(&e, 1); /* 单平面 */
    switch (ly->format) {
    case FLC_PF_RGBA_8888:
    case FLC_PF_IMPLEMENTATION_DEF:
        flc_enc_i64(&e, 4);
        flc_enc_pl_comp(&e, 16, 0, 8);  /* R */
        flc_enc_pl_comp(&e, 32, 8, 8);  /* G */
        flc_enc_pl_comp(&e, 64, 16, 8); /* B */
        flc_enc_pl_comp(&e, 128, 24, 8);/* A */
        break;
    case FLC_PF_RGBX_8888:
        flc_enc_i64(&e, 3);
        flc_enc_pl_comp(&e, 16, 0, 8);
        flc_enc_pl_comp(&e, 32, 8, 8);
        flc_enc_pl_comp(&e, 64, 16, 8);
        break;
    case FLC_PF_BGRA_8888:
        flc_enc_i64(&e, 4);
        flc_enc_pl_comp(&e, 64, 0, 8);
        flc_enc_pl_comp(&e, 32, 8, 8);
        flc_enc_pl_comp(&e, 16, 16, 8);
        flc_enc_pl_comp(&e, 128, 24, 8);
        break;
    case FLC_PF_RGB_888:
        flc_enc_i64(&e, 3);
        flc_enc_pl_comp(&e, 16, 0, 8);
        flc_enc_pl_comp(&e, 32, 8, 8);
        flc_enc_pl_comp(&e, 64, 16, 8);
        break;
    case FLC_PF_RGB_565:
        flc_enc_i64(&e, 3);
        flc_enc_pl_comp(&e, 16, 11, 5);
        flc_enc_pl_comp(&e, 32, 5, 6);
        flc_enc_pl_comp(&e, 64, 0, 5);
        break;
    case FLC_PF_RGBA_FP16:
        flc_enc_i64(&e, 4);
        flc_enc_pl_comp(&e, 16, 0, 16);
        flc_enc_pl_comp(&e, 32, 16, 16);
        flc_enc_pl_comp(&e, 64, 32, 16);
        flc_enc_pl_comp(&e, 128, 48, 16);
        break;
    case FLC_PF_RGBA_1010102:
        flc_enc_i64(&e, 4);
        flc_enc_pl_comp(&e, 16, 0, 10);
        flc_enc_pl_comp(&e, 32, 10, 10);
        flc_enc_pl_comp(&e, 64, 20, 10);
        flc_enc_pl_comp(&e, 128, 30, 2);
        break;
    case FLC_PF_BLOB:
    default:
        flc_enc_i64(&e, 1);
        flc_enc_pl_comp(&e, 256, 0, 8); /* RAW */
        break;
    }
    flc_enc_i64(&e, 0);
    flc_enc_i64(&e, (int64_t)(ly->bpp * 8u));
    flc_enc_i64(&e, (int64_t)ly->stride_bytes);
    flc_enc_i64(&e, (int64_t)ly->width);
    flc_enc_i64(&e, (int64_t)ly->height);
    flc_enc_i64(&e, plane_size);
    flc_enc_i64(&e, 1);
    flc_enc_i64(&e, 1);
    return flc_enc_finish(&e);
}

/* ==== hwvulkan_module_t / hwvulkan_device_t ABI（与 AOSP libhardware/hwvulkan.h 对齐） ==== */
#define FLC_HW_MODULE_TAG 0x48574d54u /* 'HWMT' */
#define FLC_HW_DEVICE_TAG 0x48574454u /* 'HWDT' */
#define FLC_HWVULKAN_MODULE_API_VERSION_0_1 0x0001u
#define FLC_HWVULKAN_DEVICE_API_VERSION_0_1 0x0001u
#define FLC_HWVULKAN_HARDWARE_MODULE_ID "vulkan"
#define FLC_HWVULKAN_DEVICE_0 "vk0"
#define FLC_HAL_MODULE_INFO_SYM HMI

struct flc_hw_device;
struct flc_hw_module;

typedef struct flc_hw_module_methods {
    int (*open)(const struct flc_hw_module *module, const char *id, struct flc_hw_device **device);
} flc_hw_module_methods_t;

typedef struct flc_hw_module {
    uint32_t tag;
    uint16_t module_api_version;
    uint16_t hal_api_version;
    const char *id;
    const char *name;
    const char *author;
    flc_hw_module_methods_t *methods;
    void *dso;
    uint64_t reserved[32 - 7];
} flc_hw_module_t;

typedef struct flc_hw_device {
    uint32_t tag;
    uint32_t version;
    flc_hw_module_t *module;
    uint64_t reserved[12];
    int (*close)(struct flc_hw_device *device);
} flc_hw_device_t;

typedef struct flc_hwvulkan_module {
    flc_hw_module_t common;
} flc_hwvulkan_module_t;

typedef struct flc_hwvulkan_device {
    flc_hw_device_t common;
    int (*EnumerateInstanceExtensionProperties)(const char *layer_name, uint32_t *count, void *props);
    int (*CreateInstance)(const void *create_info, const void *allocator, void **instance);
    void *(*GetInstanceProcAddr)(void *instance, const char *name);
} flc_hwvulkan_device_t;

_Static_assert(offsetof(flc_hw_module_t, tag) == 0, "hw_module_t tag offset");
_Static_assert(offsetof(flc_hw_module_t, module_api_version) == 4, "hw_module_t api offset");
_Static_assert(offsetof(flc_hw_module_t, methods) == 32, "hw_module_t methods offset");
_Static_assert(offsetof(flc_hw_device_t, close) == 112, "hw_device_t close offset");
_Static_assert(offsetof(flc_hwvulkan_device_t, EnumerateInstanceExtensionProperties) == 120,
               "hwvulkan_device_t EnumerateInstanceExtensionProperties offset");

#endif
