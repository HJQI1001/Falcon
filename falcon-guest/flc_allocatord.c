/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): 虚拟 AIDL Gralloc5 IAllocator-V2 服务（flc_allocatord）。
 * 注册 "android.hardware.graphics.allocator.IAllocator/default"，使用 memfd 分配 64KB 对齐图形缓冲。 */
#define _GNU_SOURCE
#include <android/binder_ibinder.h>
#include <android/binder_parcel.h>
#include <android/binder_status.h>
#include <dlfcn.h>
#include <errno.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include "falcon/flc_gralloc_abi.h"

#define FLC_ALLOC_DESC      "android.hardware.graphics.allocator.IAllocator"
#define FLC_ALLOC_INSTANCE  "android.hardware.graphics.allocator.IAllocator/default"
#define FLC_ALLOC_VERSION   2
#define FLC_ALLOC_HASH      "9499fec09c544e9de5be3c87125721600f8ade66"
#define FLC_MAPPER_SUFFIX   "falcon"
#define FLC_ALLOC_MAX_COUNT 64

enum {
    TX_ALLOCATE     = 1,
    TX_ALLOCATE2    = 2,
    TX_IS_SUPPORTED = 3,
    TX_MAPPER_SFX   = 4,
    TX_IFACE_VER    = 0x00ffffffu,
    TX_IFACE_HASH   = 0x00fffffeu
};

typedef struct alloc_desc_info {
    uint32_t width;
    uint32_t height;
    uint32_t layer_count;
    int32_t  format;
    uint64_t usage;
} alloc_desc_info_t;

typedef struct alloc_ndk {
    void *lib;
    AIBinder_Class *(*Class_define)(const char *, AIBinder_Class_onCreate, AIBinder_Class_onDestroy, AIBinder_Class_onTransact);
    AIBinder *(*new_)(const AIBinder_Class *, void *);
    binder_status_t (*addService)(AIBinder *, const char *);
    void (*setMaxThreads)(uint32_t);
    void (*startThreadPool)(void);
    void (*joinThreadPool)(void);
    int32_t (*getDataPosition)(const AParcel *);
    binder_status_t (*setDataPosition)(const AParcel *, int32_t);
    binder_status_t (*readInt32)(const AParcel *, int32_t *);
    binder_status_t (*readInt64)(const AParcel *, int64_t *);
    binder_status_t (*readByteArray)(const AParcel *, void *, AParcel_byteArrayAllocator);
    binder_status_t (*writeInt32)(AParcel *, int32_t);
    binder_status_t (*writeBool)(AParcel *, bool);
    binder_status_t (*writeString)(AParcel *, const char *, int32_t);
    binder_status_t (*writeInt32Array)(AParcel *, const int32_t *, int32_t);
    binder_status_t (*writeFd)(AParcel *, int);
    binder_status_t (*writeStatusHeader)(AParcel *, const AStatus *);
    AStatus *(*statusNewOk)(void);
    AStatus *(*statusFromService)(int32_t);
    void (*statusDelete)(AStatus *);
} alloc_ndk_t;

static alloc_ndk_t g_a;
static _Atomic uint64_t g_next_buf_id = 1ull;

#define LOAD_SYM(f, name) do { *(void **)(&g_a.f) = dlsym(g_a.lib, name); \
    if (!g_a.f) { fprintf(stderr, "flc_allocatord: missing %s\n", name); return -1; } } while (0)

static int load_ndk(void) {
    g_a.lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    if (!g_a.lib) {
        fprintf(stderr, "flc_allocatord: dlopen libbinder_ndk.so failed: %s\n", dlerror());
        return -1;
    }
    LOAD_SYM(Class_define, "AIBinder_Class_define");
    LOAD_SYM(new_, "AIBinder_new");
    LOAD_SYM(addService, "AServiceManager_addService");
    LOAD_SYM(setMaxThreads, "ABinderProcess_setThreadPoolMaxThreadCount");
    LOAD_SYM(startThreadPool, "ABinderProcess_startThreadPool");
    LOAD_SYM(joinThreadPool, "ABinderProcess_joinThreadPool");
    LOAD_SYM(getDataPosition, "AParcel_getDataPosition");
    LOAD_SYM(setDataPosition, "AParcel_setDataPosition");
    LOAD_SYM(readInt32, "AParcel_readInt32");
    LOAD_SYM(readInt64, "AParcel_readInt64");
    LOAD_SYM(readByteArray, "AParcel_readByteArray");
    LOAD_SYM(writeInt32, "AParcel_writeInt32");
    LOAD_SYM(writeBool, "AParcel_writeBool");
    LOAD_SYM(writeString, "AParcel_writeString");
    LOAD_SYM(writeInt32Array, "AParcel_writeInt32Array");
    LOAD_SYM(writeFd, "AParcel_writeParcelFileDescriptor");
    LOAD_SYM(writeStatusHeader, "AParcel_writeStatusHeader");
    LOAD_SYM(statusNewOk, "AStatus_newOk");
    LOAD_SYM(statusFromService, "AStatus_fromServiceSpecificError");
    LOAD_SYM(statusDelete, "AStatus_delete");
    return 0;
}

typedef struct byte_vec {
    uint8_t *ptr;
    int32_t len;
} byte_vec_t;

static bool alloc_byte_buf(void *data, int32_t len, int8_t **out_buf) {
    byte_vec_t *v = (byte_vec_t *)data;
    if (len < 0) return false;
    v->len = len;
    if (len == 0) {
        v->ptr = NULL;
        *out_buf = NULL;
        return true;
    }
    v->ptr = (uint8_t *)malloc((size_t)len);
    if (!v->ptr) return false;
    *out_buf = (int8_t *)v->ptr;
    return true;
}

static binder_status_t write_ok_status(AParcel *out) {
    AStatus *ok = g_a.statusNewOk();
    binder_status_t st = g_a.writeStatusHeader(out, ok);
    g_a.statusDelete(ok);
    return st;
}

static binder_status_t write_err_status(AParcel *out, int32_t err) {
    AStatus *es = g_a.statusFromService(err);
    binder_status_t st = g_a.writeStatusHeader(out, es);
    g_a.statusDelete(es);
    return st;
}

/* 读取 AIDL BufferDescriptorInfo parcelable（与 android.hardware.graphics.allocator-V2-ndk.so 对齐） */
static int read_desc_info_parcel(const AParcel *in, alloc_desc_info_t *info) {
    memset(info, 0, sizeof(*info));
    int32_t non_null = 0;
    if (g_a.readInt32(in, &non_null) != STATUS_OK || non_null == 0) return -1;
    int32_t start = g_a.getDataPosition(in);
    int32_t psize = 0;
    if (g_a.readInt32(in, &psize) != STATUS_OK || psize < 4) return -1;

    byte_vec_t name = { NULL, 0 };
    int32_t w = 0, h = 0, lc = 0, fmt = 0;
    int64_t usage = 0, reserved = 0;
    int ok = (g_a.readByteArray(in, &name, alloc_byte_buf) == STATUS_OK &&
              g_a.readInt32(in, &w) == STATUS_OK &&
              g_a.readInt32(in, &h) == STATUS_OK &&
              g_a.readInt32(in, &lc) == STATUS_OK &&
              g_a.readInt32(in, &fmt) == STATUS_OK &&
              g_a.readInt64(in, &usage) == STATUS_OK &&
              g_a.readInt64(in, &reserved) == STATUS_OK);
    free(name.ptr);
    (void)reserved;
    (void)g_a.setDataPosition(in, start + psize);
    if (!ok || w <= 0 || h <= 0 || lc <= 0) return -1;

    info->width = (uint32_t)w;
    info->height = (uint32_t)h;
    info->layer_count = (uint32_t)lc;
    info->format = fmt;
    info->usage = (uint64_t)usage;
    return 0;
}

/* 兼容旧 allocate(byte[] descriptor, int32 count) 字节流解析 */
static int parse_raw_desc(const uint8_t *d, size_t len, alloc_desc_info_t *info) {
    memset(info, 0, sizeof(*info));
    if (len == 24u) {
        memcpy(&info->width, d + 0, 4);
        memcpy(&info->height, d + 4, 4);
        memcpy(&info->layer_count, d + 8, 4);
        memcpy(&info->format, d + 12, 4);
        memcpy(&info->usage, d + 16, 8);
        return 0;
    }
    if (len >= 28u) {
        uint32_t nlen = 0u;
        memcpy(&nlen, d, 4);
        if (nlen < 128u && (size_t)4u + nlen + 24u <= len) {
            uint32_t pos = (4u + nlen + 3u) & ~3u;
            if (pos + 24u <= len) {
                memcpy(&info->width, d + pos + 0, 4);
                memcpy(&info->height, d + pos + 4, 4);
                memcpy(&info->layer_count, d + pos + 8, 4);
                memcpy(&info->format, d + pos + 12, 4);
                memcpy(&info->usage, d + pos + 16, 8);
                return 0;
            }
        }
    }
    return -1;
}

static int write_alloc_result(AParcel *out, const alloc_desc_info_t *info, int32_t count) {
    if (count <= 0 || count > FLC_ALLOC_MAX_COUNT) {
        (void)write_err_status(out, FLC_AIMAPPER_ERROR_BAD_VALUE);
        return 0;
    }
    flc_gralloc_layout_t ly;
    if (flc_gralloc_calc_layout(info->width, info->height, info->layer_count, info->format, &ly) != 0) {
        (void)write_err_status(out, FLC_AIMAPPER_ERROR_BAD_DESCRIPTOR);
        return 0;
    }

    int fds[FLC_ALLOC_MAX_COUNT];
    for (int i = 0; i < count; i++) fds[i] = -1;
    for (int i = 0; i < count; i++) {
        int fd = (int)memfd_create("flc-gralloc", MFD_CLOEXEC);
        if (fd < 0 || ftruncate(fd, (off_t)ly.alloc_size) != 0) {
            if (fd >= 0) close(fd);
            for (int j = 0; j < i; j++) close(fds[j]);
            (void)write_err_status(out, FLC_AIMAPPER_ERROR_NO_RESOURCES);
            return 0;
        }
        fds[i] = fd;
    }

    binder_status_t st = write_ok_status(out);
    if (st == STATUS_OK) st = g_a.writeInt32(out, 1); /* AllocationResult non-null */
    int32_t res_start = g_a.getDataPosition(out);
    if (st == STATUS_OK) st = g_a.writeInt32(out, 0); /* 预留总长度字段 */
    if (st == STATUS_OK) st = g_a.writeInt32(out, (int32_t)ly.stride_px);
    if (st == STATUS_OK) st = g_a.writeInt32(out, count); /* buffers.length */

    for (int i = 0; i < count && st == STATUS_OK; i++) {
        uint64_t bid = atomic_fetch_add_explicit(&g_next_buf_id, 1ull, memory_order_relaxed);
        int32_t ints[FLC_GRALLOC_NUM_INTS];
        memset(ints, 0, sizeof(ints));
        ints[FLC_GI_MAGIC] = (int32_t)FLC_GRALLOC_MAGIC;
        ints[FLC_GI_ABI_VER] = (int32_t)FLC_GRALLOC_ABI_VER;
        ints[FLC_GI_WIDTH] = (int32_t)ly.width;
        ints[FLC_GI_HEIGHT] = (int32_t)ly.height;
        ints[FLC_GI_STRIDE_PX] = (int32_t)ly.stride_px;
        ints[FLC_GI_FORMAT] = ly.format;
        ints[FLC_GI_LAYER_COUNT] = (int32_t)ly.layer_count;
        ints[FLC_GI_USAGE_LO] = (int32_t)(info->usage & 0xffffffffull);
        ints[FLC_GI_USAGE_HI] = (int32_t)(info->usage >> 32);
        ints[FLC_GI_SIZE_LO] = (int32_t)(ly.alloc_size & 0xffffffffull);
        ints[FLC_GI_SIZE_HI] = (int32_t)(ly.alloc_size >> 32);
        ints[FLC_GI_BUFID_LO] = (int32_t)(bid & 0xffffffffull);
        ints[FLC_GI_BUFID_HI] = (int32_t)(bid >> 32);

        st = g_a.writeInt32(out, 1); /* NativeHandle non-null */
        int32_t nh_start = g_a.getDataPosition(out);
        if (st == STATUS_OK) st = g_a.writeInt32(out, 0); /* 预留 NativeHandle 长度字段 */
        if (st == STATUS_OK) st = g_a.writeInt32(out, 1); /* fds.length = 1 */
        if (st == STATUS_OK) st = g_a.writeFd(out, fds[i]);
        if (st == STATUS_OK) st = g_a.writeInt32Array(out, ints, FLC_GRALLOC_NUM_INTS);
        int32_t nh_end = g_a.getDataPosition(out);
        if (st == STATUS_OK) {
            (void)g_a.setDataPosition(out, nh_start);
            (void)g_a.writeInt32(out, nh_end - nh_start);
            (void)g_a.setDataPosition(out, nh_end);
        }
    }
    int32_t res_end = g_a.getDataPosition(out);
    if (st == STATUS_OK) {
        (void)g_a.setDataPosition(out, res_start);
        (void)g_a.writeInt32(out, res_end - res_start);
        (void)g_a.setDataPosition(out, res_end);
    }

    for (int i = 0; i < count; i++) close(fds[i]);
    return st == STATUS_OK ? 0 : -1;
}

static void *on_create(void *args) { return args; }
static void on_destroy(void *ud) { (void)ud; }

static binder_status_t on_transact(AIBinder *b, transaction_code_t code,
                                   const AParcel *in, AParcel *out) {
    (void)b;
    switch (code) {
    case TX_ALLOCATE: {
        byte_vec_t desc = { NULL, 0 };
        int32_t count = 0;
        if (g_a.readByteArray(in, &desc, alloc_byte_buf) != STATUS_OK ||
            g_a.readInt32(in, &count) != STATUS_OK) {
            free(desc.ptr);
            return STATUS_BAD_VALUE;
        }
        alloc_desc_info_t info;
        int ok = (desc.ptr && parse_raw_desc(desc.ptr, (size_t)desc.len, &info) == 0);
        free(desc.ptr);
        if (!ok) {
            (void)write_err_status(out, FLC_AIMAPPER_ERROR_BAD_DESCRIPTOR);
            return STATUS_OK;
        }
        return write_alloc_result(out, &info, count) == 0 ? STATUS_OK : STATUS_FAILED_TRANSACTION;
    }
    case TX_ALLOCATE2: {
        alloc_desc_info_t info;
        int32_t count = 0;
        if (read_desc_info_parcel(in, &info) != 0 ||
            g_a.readInt32(in, &count) != STATUS_OK) {
            (void)write_err_status(out, FLC_AIMAPPER_ERROR_BAD_DESCRIPTOR);
            return STATUS_OK;
        }
        return write_alloc_result(out, &info, count) == 0 ? STATUS_OK : STATUS_FAILED_TRANSACTION;
    }
    case TX_IS_SUPPORTED: {
        alloc_desc_info_t info;
        flc_gralloc_layout_t ly;
        bool sup = false;
        if (read_desc_info_parcel(in, &info) == 0 &&
            flc_gralloc_calc_layout(info.width, info.height, info.layer_count, info.format, &ly) == 0) {
            sup = true;
        }
        if (write_ok_status(out) != STATUS_OK) return STATUS_FAILED_TRANSACTION;
        return g_a.writeBool(out, sup);
    }
    case TX_MAPPER_SFX:
        if (write_ok_status(out) != STATUS_OK) return STATUS_FAILED_TRANSACTION;
        return g_a.writeString(out, FLC_MAPPER_SUFFIX, (int32_t)strlen(FLC_MAPPER_SUFFIX));
    case TX_IFACE_VER:
        if (write_ok_status(out) != STATUS_OK) return STATUS_FAILED_TRANSACTION;
        return g_a.writeInt32(out, FLC_ALLOC_VERSION);
    case TX_IFACE_HASH:
        if (write_ok_status(out) != STATUS_OK) return STATUS_FAILED_TRANSACTION;
        return g_a.writeString(out, FLC_ALLOC_HASH, (int32_t)strlen(FLC_ALLOC_HASH));
    default:
        return STATUS_UNKNOWN_TRANSACTION;
    }
}

int main(void) {
    if (load_ndk() != 0) return 1;
    AIBinder_Class *cls = g_a.Class_define(FLC_ALLOC_DESC, on_create, on_destroy, on_transact);
    if (!cls) {
        fprintf(stderr, "flc_allocatord: AIBinder_Class_define failed\n");
        return 1;
    }
    AIBinder *svc = g_a.new_(cls, NULL);
    if (!svc) {
        fprintf(stderr, "flc_allocatord: AIBinder_new failed\n");
        return 1;
    }
    g_a.setMaxThreads(4);
    g_a.startThreadPool();

    binder_status_t st = STATUS_UNKNOWN_ERROR;
    for (int i = 0; i < 50; i++) {
        st = g_a.addService(svc, FLC_ALLOC_INSTANCE);
        if (st == STATUS_OK) break;
        usleep(100 * 1000);
    }
    printf("flc_allocatord: addService %s status=%d\n", FLC_ALLOC_INSTANCE, st);
    fflush(stdout);
    if (st != STATUS_OK) return 1;
    g_a.joinThreadPool();
    return 0;
}
