/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): 虚拟 Gralloc5 Mapper（libmapper_falcon.so -> /vendor/lib64/hw/mapper.falcon.so）。
 * 仅导出 AIMapper_loadIMapper，通过 memfd 零拷贝共享缓冲，实现全部基础 StandardMetadata。 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include "falcon/flc_gralloc_abi.h"

#define FLC_MAPPER_MAX_BUFS 2048u

typedef struct mapper_slot {
    int used;
    flc_gralloc_handle_t *handle;
    void *addr;
    size_t map_size;
    int lock_count;
    int32_t dataspace;
    int32_t blend_mode;
    char name[128];
} mapper_slot_t;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static mapper_slot_t g_slots[FLC_MAPPER_MAX_BUFS];

static mapper_slot_t *find_slot_locked(const flc_native_handle_t *buf) {
    if (!buf) return NULL;
    for (size_t i = 0; i < FLC_MAPPER_MAX_BUFS; i++) {
        if (g_slots[i].used && (const flc_native_handle_t *)g_slots[i].handle == buf) {
            return &g_slots[i];
        }
    }
    return NULL;
}

static void handle_to_layout(const flc_gralloc_handle_t *h, flc_gralloc_layout_t *ly) {
    memset(ly, 0, sizeof *ly);
    uint32_t w = (uint32_t)h->ints[FLC_GI_WIDTH];
    uint32_t ht = (uint32_t)h->ints[FLC_GI_HEIGHT];
    uint32_t lc = (uint32_t)h->ints[FLC_GI_LAYER_COUNT];
    int32_t fmt = (int32_t)h->ints[FLC_GI_FORMAT];
    if (flc_gralloc_calc_layout(w, ht, lc, fmt, ly) != 0) {
        ly->width = w;
        ly->height = ht;
        ly->layer_count = lc;
        ly->format = fmt;
        ly->stride_px = (uint32_t)h->ints[FLC_GI_STRIDE_PX];
        ly->bpp = 4u;
        ly->stride_bytes = ly->stride_px * 4u;
        ly->alloc_size = flc_gralloc_join_u64(h->ints[FLC_GI_SIZE_LO], h->ints[FLC_GI_SIZE_HI]);
    }
}

static int32_t map_import_buffer(const flc_native_handle_t *handle,
                                 const flc_native_handle_t **out_handle) {
    if (!out_handle) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    if (!flc_gralloc_validate_handle(handle)) return FLC_AIMAPPER_ERROR_BAD_BUFFER;

    int src_fd = handle->data[0];
    const int *src_ints = handle->data + handle->numFds;
    uint64_t alloc_size = flc_gralloc_join_u64(src_ints[FLC_GI_SIZE_LO], src_ints[FLC_GI_SIZE_HI]);
    if (alloc_size == 0ull || alloc_size > FLC_GRALLOC_MAX_BYTES) {
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    struct stat st;
    if (fstat(src_fd, &st) != 0 || st.st_size < (off_t)alloc_size) {
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }

    int dup_fd = fcntl(src_fd, F_DUPFD_CLOEXEC, 0);
    if (dup_fd < 0) return FLC_AIMAPPER_ERROR_NO_RESOURCES;

    flc_gralloc_handle_t *copy = (flc_gralloc_handle_t *)calloc(1, sizeof(*copy));
    if (!copy) {
        close(dup_fd);
        return FLC_AIMAPPER_ERROR_NO_RESOURCES;
    }
    copy->version = (int)sizeof(flc_native_handle_t);
    copy->numFds = FLC_GRALLOC_NUM_FDS;
    copy->numInts = FLC_GRALLOC_NUM_INTS;
    copy->fd = dup_fd;
    memcpy(copy->ints, src_ints, sizeof(copy->ints));

    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = NULL;
    for (size_t i = 0; i < FLC_MAPPER_MAX_BUFS; i++) {
        if (!g_slots[i].used) {
            slot = &g_slots[i];
            break;
        }
    }
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        close(dup_fd);
        free(copy);
        return FLC_AIMAPPER_ERROR_NO_RESOURCES;
    }
    memset(slot, 0, sizeof(*slot));
    slot->used = 1;
    slot->handle = copy;
    slot->map_size = (size_t)alloc_size;
    slot->dataspace = (int32_t)copy->ints[FLC_GI_DATASPACE];
    slot->blend_mode = (int32_t)copy->ints[FLC_GI_BLEND_MODE];
    strncpy(slot->name, "flc-gralloc", sizeof(slot->name) - 1);
    pthread_mutex_unlock(&g_lock);

    *out_handle = (const flc_native_handle_t *)copy;
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_free_buffer(const flc_native_handle_t *buffer) {
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    void *addr = slot->addr;
    size_t sz = slot->map_size;
    flc_gralloc_handle_t *h = slot->handle;
    memset(slot, 0, sizeof(*slot));
    pthread_mutex_unlock(&g_lock);

    if (addr && sz > 0u) munmap(addr, sz);
    if (h) {
        if (h->fd >= 0) close(h->fd);
        free(h);
    }
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_get_transport_size(const flc_native_handle_t *buffer,
                                      uint32_t *out_fds, uint32_t *out_ints) {
    if (!out_fds || !out_ints) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    pthread_mutex_unlock(&g_lock);
    if (!slot) return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    *out_fds = FLC_GRALLOC_NUM_FDS;
    *out_ints = FLC_GRALLOC_NUM_INTS;
    return FLC_AIMAPPER_ERROR_NONE;
}

static void wait_and_close_fence(int fd) {
    if (fd < 0) return;
    struct pollfd p = { fd, POLLIN, 0 };
    (void)poll(&p, 1, 2000);
    close(fd);
}

static int32_t map_lock(const flc_native_handle_t *buffer, uint64_t cpu_usage,
                        flc_aimapper_rect_t region, int acquire_fence, void **out_data) {
    (void)cpu_usage;
    wait_and_close_fence(acquire_fence);
    if (!out_data) return FLC_AIMAPPER_ERROR_BAD_VALUE;

    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    int32_t w = slot->handle->ints[FLC_GI_WIDTH];
    int32_t h = slot->handle->ints[FLC_GI_HEIGHT];
    if (region.left < 0 || region.top < 0 || region.right < region.left ||
        region.bottom < region.top || region.right > w || region.bottom > h) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_VALUE;
    }
    if (!slot->addr) {
        void *m = mmap(NULL, slot->map_size, PROT_READ | PROT_WRITE, MAP_SHARED, slot->handle->fd, 0);
        if (m == MAP_FAILED) {
            pthread_mutex_unlock(&g_lock);
            return FLC_AIMAPPER_ERROR_NO_RESOURCES;
        }
        slot->addr = m;
    }
    slot->lock_count++;
    *out_data = slot->addr;
    pthread_mutex_unlock(&g_lock);
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_unlock(const flc_native_handle_t *buffer, int *release_fence) {
    if (release_fence) *release_fence = -1;
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    if (slot->lock_count > 0) slot->lock_count--;
    pthread_mutex_unlock(&g_lock);
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_flush(const flc_native_handle_t *buffer) {
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    pthread_mutex_unlock(&g_lock);
    return slot ? FLC_AIMAPPER_ERROR_NONE : FLC_AIMAPPER_ERROR_BAD_BUFFER;
}

static int32_t map_get_std_metadata(const flc_native_handle_t *buffer, int64_t std_type,
                                    void *out_data, size_t out_size) {
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return -FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    flc_gralloc_handle_t h = *slot->handle;
    int32_t ds = slot->dataspace;
    int32_t bm = slot->blend_mode;
    char name[sizeof(slot->name)];
    memcpy(name, slot->name, sizeof(name));
    pthread_mutex_unlock(&g_lock);

    flc_gralloc_layout_t ly;
    handle_to_layout(&h, &ly);

    switch (std_type) {
    case FLC_SM_BUFFER_ID:
        return flc_gralloc_encode_std_u64(std_type, flc_gralloc_join_u64(h.ints[FLC_GI_BUFID_LO], h.ints[FLC_GI_BUFID_HI]), out_data, out_size);
    case FLC_SM_NAME:
        return flc_gralloc_encode_std_str(std_type, name, out_data, out_size);
    case FLC_SM_WIDTH:
        return flc_gralloc_encode_std_u64(std_type, (uint64_t)ly.width, out_data, out_size);
    case FLC_SM_HEIGHT:
        return flc_gralloc_encode_std_u64(std_type, (uint64_t)ly.height, out_data, out_size);
    case FLC_SM_LAYER_COUNT:
        return flc_gralloc_encode_std_u64(std_type, (uint64_t)ly.layer_count, out_data, out_size);
    case FLC_SM_PIXEL_FORMAT_REQUESTED:
        return flc_gralloc_encode_std_i32(std_type, ly.format, out_data, out_size);
    case FLC_SM_PIXEL_FORMAT_FOURCC:
        return flc_gralloc_encode_std_u32(std_type, ly.fourcc, out_data, out_size);
    case FLC_SM_PIXEL_FORMAT_MODIFIER:
        return flc_gralloc_encode_std_u64(std_type, 0ull, out_data, out_size); /* DRM_FORMAT_MOD_LINEAR */
    case FLC_SM_USAGE:
        return flc_gralloc_encode_std_u64(std_type, flc_gralloc_join_u64(h.ints[FLC_GI_USAGE_LO], h.ints[FLC_GI_USAGE_HI]), out_data, out_size);
    case FLC_SM_ALLOCATION_SIZE:
        return flc_gralloc_encode_std_u64(std_type, ly.alloc_size, out_data, out_size);
    case FLC_SM_PROTECTED_CONTENT:
        return flc_gralloc_encode_std_u64(std_type, 0ull, out_data, out_size);
    case FLC_SM_COMPRESSION:
        return flc_gralloc_encode_std_ext(std_type, FLC_COMP_TYPE_NAME, 0, out_data, out_size);
    case FLC_SM_INTERLACED:
        return flc_gralloc_encode_std_ext(std_type, FLC_INT_TYPE_NAME, 0, out_data, out_size);
    case FLC_SM_CHROMA_SITING:
        return flc_gralloc_encode_std_ext(std_type, FLC_CHROMA_TYPE_NAME, 0, out_data, out_size);
    case FLC_SM_PLANE_LAYOUTS:
        return flc_gralloc_encode_std_plane_layouts(&ly, out_data, out_size);
    case FLC_SM_CROP:
        return flc_gralloc_encode_std_crop(ly.width, ly.height, out_data, out_size);
    case FLC_SM_DATASPACE:
        return flc_gralloc_encode_std_i32(std_type, ds, out_data, out_size);
    case FLC_SM_BLEND_MODE:
        return flc_gralloc_encode_std_i32(std_type, bm, out_data, out_size);
    case FLC_SM_STRIDE:
        return flc_gralloc_encode_std_u32(std_type, ly.stride_px, out_data, out_size);
    default:
        return -FLC_AIMAPPER_ERROR_UNSUPPORTED;
    }
}

static int32_t map_get_metadata(const flc_native_handle_t *buffer, flc_aimapper_metadata_type_t mtype,
                                void *out_data, size_t out_size) {
    if (!mtype.name || strcmp(mtype.name, FLC_SM_TYPE_NAME) != 0) {
        return -FLC_AIMAPPER_ERROR_UNSUPPORTED;
    }
    return map_get_std_metadata(buffer, mtype.value, out_data, out_size);
}

/* 解析带或不带 StandardMetadata 头的入参负载 */
static const uint8_t *strip_std_hdr(const void *data, size_t size, int64_t want_type, size_t *out_len) {
    const uint8_t *p = (const uint8_t *)data;
    if (size >= 8u + FLC_SM_TYPE_LEN + 8u) {
        int64_t nlen = 0, mval = 0;
        memcpy(&nlen, p, 8);
        if (nlen == (int64_t)FLC_SM_TYPE_LEN &&
            memcmp(p + 8u, FLC_SM_TYPE_NAME, FLC_SM_TYPE_LEN) == 0) {
            memcpy(&mval, p + 8u + FLC_SM_TYPE_LEN, 8);
            if (mval != want_type) return NULL;
            *out_len = size - (8u + FLC_SM_TYPE_LEN + 8u);
            return p + (8u + FLC_SM_TYPE_LEN + 8u);
        }
    }
    *out_len = size;
    return p;
}

static int32_t map_set_std_metadata(const flc_native_handle_t *buffer, int64_t std_type,
                                    const void *metadata, size_t metadata_size) {
    if (!metadata && metadata_size > 0u) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    size_t plen = 0u;
    const uint8_t *payload = strip_std_hdr(metadata, metadata_size, std_type, &plen);
    if (!payload) return FLC_AIMAPPER_ERROR_BAD_VALUE;

    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    int32_t rc = FLC_AIMAPPER_ERROR_UNSUPPORTED;
    if (std_type == FLC_SM_DATASPACE && plen >= 4u) {
        memcpy(&slot->dataspace, payload, 4);
        slot->handle->ints[FLC_GI_DATASPACE] = slot->dataspace;
        rc = FLC_AIMAPPER_ERROR_NONE;
    } else if (std_type == FLC_SM_BLEND_MODE && plen >= 4u) {
        memcpy(&slot->blend_mode, payload, 4);
        slot->handle->ints[FLC_GI_BLEND_MODE] = slot->blend_mode;
        rc = FLC_AIMAPPER_ERROR_NONE;
    } else if (std_type == FLC_SM_NAME && plen >= 8u) {
        int64_t slen = 0;
        memcpy(&slen, payload, 8);
        if (slen >= 0 && (size_t)slen <= plen - 8u) {
            size_t cp = (size_t)slen;
            if (cp >= sizeof(slot->name)) cp = sizeof(slot->name) - 1u;
            memcpy(slot->name, payload + 8u, cp);
            slot->name[cp] = '\0';
            rc = FLC_AIMAPPER_ERROR_NONE;
        } else {
            rc = FLC_AIMAPPER_ERROR_BAD_VALUE;
        }
    }
    pthread_mutex_unlock(&g_lock);
    return rc;
}

static int32_t map_set_metadata(const flc_native_handle_t *buffer, flc_aimapper_metadata_type_t mtype,
                                const void *metadata, size_t metadata_size) {
    if (!mtype.name || strcmp(mtype.name, FLC_SM_TYPE_NAME) != 0) {
        return FLC_AIMAPPER_ERROR_UNSUPPORTED;
    }
    return map_set_std_metadata(buffer, mtype.value, metadata, metadata_size);
}

static const flc_aimapper_metadata_desc_t g_meta_list[] = {
    { { FLC_SM_TYPE_NAME, FLC_SM_BUFFER_ID }, "buffer id", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_NAME }, "name", 1, 1, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_WIDTH }, "width", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_HEIGHT }, "height", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_LAYER_COUNT }, "layer count", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_PIXEL_FORMAT_REQUESTED }, "format requested", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_PIXEL_FORMAT_FOURCC }, "format fourcc", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_PIXEL_FORMAT_MODIFIER }, "format modifier", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_USAGE }, "usage", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_ALLOCATION_SIZE }, "allocation size", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_PROTECTED_CONTENT }, "protected content", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_COMPRESSION }, "compression", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_INTERLACED }, "interlaced", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_CHROMA_SITING }, "chroma siting", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_PLANE_LAYOUTS }, "plane layouts", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_CROP }, "crop", 1, 0, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_DATASPACE }, "dataspace", 1, 1, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_BLEND_MODE }, "blend mode", 1, 1, {0} },
    { { FLC_SM_TYPE_NAME, FLC_SM_STRIDE }, "stride", 1, 0, {0} },
};

static int32_t map_list_metadata(const flc_aimapper_metadata_desc_t **out_list, size_t *out_count) {
    if (!out_list || !out_count) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    *out_list = g_meta_list;
    *out_count = sizeof(g_meta_list) / sizeof(g_meta_list[0]);
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_dump_buffer(const flc_native_handle_t *buffer, flc_dump_cb_t cb, void *ctx) {
    if (!cb) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    if (!slot) {
        pthread_mutex_unlock(&g_lock);
        return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    }
    flc_gralloc_handle_t h = *slot->handle;
    char name[sizeof(slot->name)];
    memcpy(name, slot->name, sizeof(name));
    pthread_mutex_unlock(&g_lock);

    cb(ctx, "name", name, strlen(name));
    cb(ctx, "width", &h.ints[FLC_GI_WIDTH], 4);
    cb(ctx, "height", &h.ints[FLC_GI_HEIGHT], 4);
    cb(ctx, "stride", &h.ints[FLC_GI_STRIDE_PX], 4);
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_dump_all_buffers(flc_dump_begin_cb_t begin_cb, flc_dump_cb_t cb, void *ctx) {
    if (!begin_cb || !cb) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    for (size_t i = 0; i < FLC_MAPPER_MAX_BUFS; i++) {
        pthread_mutex_lock(&g_lock);
        const flc_native_handle_t *h = g_slots[i].used ? (const flc_native_handle_t *)g_slots[i].handle : NULL;
        pthread_mutex_unlock(&g_lock);
        if (h) {
            begin_cb(ctx);
            (void)map_dump_buffer(h, cb, ctx);
        }
    }
    return FLC_AIMAPPER_ERROR_NONE;
}

static int32_t map_get_reserved_region(const flc_native_handle_t *buffer, void **out_region, uint64_t *out_size) {
    if (!out_region || !out_size) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    pthread_mutex_lock(&g_lock);
    mapper_slot_t *slot = find_slot_locked(buffer);
    pthread_mutex_unlock(&g_lock);
    if (!slot) return FLC_AIMAPPER_ERROR_BAD_BUFFER;
    *out_region = NULL;
    *out_size = 0ull;
    return FLC_AIMAPPER_ERROR_NONE;
}

static flc_aimapper_t g_mapper = {
    .version = FLC_AIMAPPER_VERSION_5,
    .v5 = {
        .importBuffer = map_import_buffer,
        .freeBuffer = map_free_buffer,
        .getTransportSize = map_get_transport_size,
        .lock = map_lock,
        .unlock = map_unlock,
        .flushLockedBuffer = map_flush,
        .rereadLockedBuffer = map_flush,
        .getMetadata = map_get_metadata,
        .getStandardMetadata = map_get_std_metadata,
        .setMetadata = map_set_metadata,
        .setStandardMetadata = map_set_std_metadata,
        .listSupportedMetadataTypes = map_list_metadata,
        .dumpBuffer = map_dump_buffer,
        .dumpAllBuffers = map_dump_all_buffers,
        .getReservedRegion = map_get_reserved_region,
    }
};

/* Android libui.so Gralloc5Mapper 唯一动态入口 */
__attribute__((visibility("default")))
int32_t AIMapper_loadIMapper(flc_aimapper_t **out_mapper) {
    if (!out_mapper) return FLC_AIMAPPER_ERROR_BAD_VALUE;
    *out_mapper = &g_mapper;
    return FLC_AIMAPPER_ERROR_NONE;
}
