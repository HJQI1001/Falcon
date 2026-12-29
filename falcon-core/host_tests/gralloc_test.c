/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): 虚拟 Gralloc5 / hwvulkan ABI、布局对齐、句柄校验与元数据编码宿主单测。 */
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "falcon/flc_gralloc_abi.h"

static int g_pass;
static int g_fail;

#define CHECK(cond, msg) do { \
    if (cond) { g_pass++; printf("  ok   %s\n", msg); } \
    else { g_fail++; printf("  FAIL %s\n", msg); } \
} while (0)

static int64_t read_i64(const uint8_t *p) {
    int64_t v = 0;
    memcpy(&v, p, 8);
    return v;
}

static uint64_t read_u64(const uint8_t *p) {
    uint64_t v = 0;
    memcpy(&v, p, 8);
    return v;
}

static int32_t read_i32(const uint8_t *p) {
    int32_t v = 0;
    memcpy(&v, p, 4);
    return v;
}

static uint32_t read_u32(const uint8_t *p) {
    uint32_t v = 0;
    memcpy(&v, p, 4);
    return v;
}

static int check_std_hdr(const uint8_t *buf, int32_t len, int64_t want_type, size_t *out_off) {
    const size_t hdr_len = 8u + FLC_SM_TYPE_LEN + 8u;
    if (len < (int32_t)hdr_len) return 0;
    if (read_i64(buf) != (int64_t)FLC_SM_TYPE_LEN) return 0;
    if (memcmp(buf + 8u, FLC_SM_TYPE_NAME, FLC_SM_TYPE_LEN) != 0) return 0;
    if (read_i64(buf + 8u + FLC_SM_TYPE_LEN) != want_type) return 0;
    *out_off = hdr_len;
    return 1;
}

static void test_abi_offsets(void) {
    CHECK(sizeof(flc_native_handle_t) == 12u, "flc_native_handle_t size == 12");
    CHECK(sizeof(flc_gralloc_handle_t) == 80u, "flc_gralloc_handle_t size == 80");
    CHECK(offsetof(flc_aimapper_t, v5.importBuffer) == 0x08u, "AIMapper importBuffer == 0x08");
    CHECK(offsetof(flc_aimapper_t, v5.freeBuffer) == 0x10u, "AIMapper freeBuffer == 0x10");
    CHECK(offsetof(flc_aimapper_t, v5.getTransportSize) == 0x18u, "AIMapper getTransportSize == 0x18");
    CHECK(offsetof(flc_aimapper_t, v5.lock) == 0x20u, "AIMapper lock == 0x20");
    CHECK(offsetof(flc_aimapper_t, v5.unlock) == 0x28u, "AIMapper unlock == 0x28");
    CHECK(offsetof(flc_aimapper_t, v5.getMetadata) == 0x40u, "AIMapper getMetadata == 0x40");
    CHECK(offsetof(flc_aimapper_t, v5.getStandardMetadata) == 0x48u, "AIMapper getStandardMetadata == 0x48");
    CHECK(offsetof(flc_aimapper_t, v5.setMetadata) == 0x50u, "AIMapper setMetadata == 0x50");
    CHECK(offsetof(flc_aimapper_t, v5.setStandardMetadata) == 0x58u, "AIMapper setStandardMetadata == 0x58");
    CHECK(offsetof(flc_aimapper_t, v5.listSupportedMetadataTypes) == 0x60u, "AIMapper list == 0x60");
    CHECK(offsetof(flc_aimapper_t, v5.dumpBuffer) == 0x68u, "AIMapper dumpBuffer == 0x68");
    CHECK(offsetof(flc_aimapper_t, v5.dumpAllBuffers) == 0x70u, "AIMapper dumpAllBuffers == 0x70");
    CHECK(offsetof(flc_aimapper_t, v5.getReservedRegion) == 0x78u, "AIMapper getReservedRegion == 0x78");
    CHECK(offsetof(flc_hw_module_t, methods) == 32u, "hw_module_t methods == 32");
    CHECK(offsetof(flc_hw_device_t, close) == 112u, "hw_device_t close == 112");
    CHECK(offsetof(flc_hwvulkan_device_t, EnumerateInstanceExtensionProperties) == 120u,
          "hwvulkan_device_t EnumerateInstanceExtensionProperties == 120");
}

static void test_layouts(void) {
    struct fmt_case {
        int32_t fmt;
        uint32_t w, h, lc;
        uint32_t want_fourcc, want_planes, want_bpp;
        const char *name;
    } cases[] = {
        { FLC_PF_RGBA_8888,          1080u, 1920u, 1u, FLC_FOURCC_AB24, 1u, 4u, "RGBA_8888" },
        { FLC_PF_RGBX_8888,          100u,  100u,  1u, FLC_FOURCC_XB24, 1u, 4u, "RGBX_8888" },
        { FLC_PF_RGB_888,            101u,  64u,   1u, FLC_FOURCC_BG24, 1u, 3u, "RGB_888" },
        { FLC_PF_RGB_565,            101u,  64u,   1u, FLC_FOURCC_RG16, 1u, 2u, "RGB_565" },
        { FLC_PF_BGRA_8888,          65u,   33u,   2u, FLC_FOURCC_AR24, 1u, 4u, "BGRA_8888" },
        { FLC_PF_RGBA_FP16,          17u,   17u,   1u, FLC_FOURCC_AB4H, 1u, 8u, "RGBA_FP16" },
        { FLC_PF_BLOB,               257u,  1u,    1u, 0u,              1u, 1u, "BLOB" },
        { FLC_PF_IMPLEMENTATION_DEF, 64u,   64u,   1u, FLC_FOURCC_AB24, 1u, 4u, "IMPL_DEF" },
        { FLC_PF_YCBCR_420_888,      1920u, 1081u, 1u, FLC_FOURCC_NV12, 2u, 1u, "YCBCR_420_888" },
        { FLC_PF_RGBA_1010102,       130u,  130u,  1u, FLC_FOURCC_AB30, 1u, 4u, "RGBA_1010102" },
        { FLC_PF_YV12,               641u,  480u,  1u, FLC_FOURCC_NV12, 2u, 1u, "YV12" },
    };

    for (size_t i = 0; i < sizeof(cases) / sizeof(cases[0]); i++) {
        flc_gralloc_layout_t ly;
        int rc = flc_gralloc_calc_layout(cases[i].w, cases[i].h, cases[i].lc, cases[i].fmt, &ly);
        int ok = (rc == 0 &&
                  ly.fourcc == cases[i].want_fourcc &&
                  ly.num_planes == cases[i].want_planes &&
                  ly.bpp == cases[i].want_bpp &&
                  ly.stride_px >= cases[i].w &&
                  (ly.alloc_size % FLC_GRALLOC_ALIGN_B) == 0ull &&
                  ly.alloc_size > 0ull);
        if (cases[i].fmt != FLC_PF_BLOB) {
            ok = ok && ((ly.stride_bytes % 64u) == 0u);
        } else {
            ok = ok && (ly.stride_bytes == cases[i].w);
        }
        CHECK(ok, cases[i].name);
    }

    flc_gralloc_layout_t ly;
    CHECK(flc_gralloc_calc_layout(100u, 100u, 1u, FLC_PF_RGBA_8888, NULL) != 0, "layout null out");
    CHECK(flc_gralloc_calc_layout(0u, 100u, 1u, FLC_PF_RGBA_8888, &ly) != 0, "layout zero width");
    CHECK(flc_gralloc_calc_layout(100u, 0u, 1u, FLC_PF_RGBA_8888, &ly) != 0, "layout zero height");
    CHECK(flc_gralloc_calc_layout(FLC_GRALLOC_MAX_DIM + 1u, 16u, 1u, FLC_PF_RGBA_8888, &ly) != 0,
          "layout oversize width");
    CHECK(flc_gralloc_calc_layout(16u, FLC_GRALLOC_MAX_DIM + 1u, 1u, FLC_PF_RGBA_8888, &ly) != 0,
          "layout oversize height");
    CHECK(flc_gralloc_calc_layout(16u, 16u, 0u, FLC_PF_RGBA_8888, &ly) != 0, "layout zero layer");
    CHECK(flc_gralloc_calc_layout(16u, 16u, FLC_GRALLOC_MAX_LAYER + 1u, FLC_PF_RGBA_8888, &ly) != 0,
          "layout oversize layer");
    CHECK(flc_gralloc_calc_layout(8192u, 8192u, 2u, FLC_PF_RGBA_FP16, &ly) != 0,
          "layout overflow >256MB");
    CHECK(flc_gralloc_calc_layout(256u, 2u, 1u, FLC_PF_BLOB, &ly) != 0, "layout BLOB height!=1");
    CHECK(flc_gralloc_calc_layout(64u, 64u, 1u, 999, &ly) != 0, "layout unknown format");
}

static void test_handle_validation(void) {
    flc_gralloc_handle_t h;
    memset(&h, 0, sizeof(h));
    h.version = (int)sizeof(flc_native_handle_t);
    h.numFds = FLC_GRALLOC_NUM_FDS;
    h.numInts = FLC_GRALLOC_NUM_INTS;
    h.fd = 3;
    h.ints[FLC_GI_MAGIC] = (int)FLC_GRALLOC_MAGIC;
    h.ints[FLC_GI_ABI_VER] = (int)FLC_GRALLOC_ABI_VER;

    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&h) == 1, "handle valid");
    CHECK(flc_gralloc_validate_handle(NULL) == 0, "handle null");

    flc_gralloc_handle_t bad = h;
    bad.version = 8;
    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&bad) == 0, "handle bad version");

    bad = h;
    bad.numFds = 2;
    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&bad) == 0, "handle bad numFds");

    bad = h;
    bad.numInts = 8;
    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&bad) == 0, "handle bad numInts");

    bad = h;
    bad.ints[FLC_GI_MAGIC] = 0x1234;
    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&bad) == 0, "handle bad magic");

    bad = h;
    bad.ints[FLC_GI_ABI_VER] = 99;
    CHECK(flc_gralloc_validate_handle((const flc_native_handle_t *)&bad) == 0, "handle bad abi ver");

    uint64_t joined = flc_gralloc_join_u64((int)0x89abcdefu, (int)0x01234567u);
    CHECK(joined == 0x0123456789abcdefull, "join_u64 sign-safe");
}

static void test_metadata_encoders(void) {
    uint8_t buf[1024];
    size_t off = 0;

    int32_t need = flc_gralloc_encode_std_u64(FLC_SM_WIDTH, 1080ull, NULL, 0);
    int32_t wrote = flc_gralloc_encode_std_u64(FLC_SM_WIDTH, 1080ull, buf, sizeof(buf));
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_WIDTH, &off) &&
          wrote == (int32_t)(off + 8u) && read_u64(buf + off) == 1080ull,
          "encode_std_u64 size-query & payload");

    need = flc_gralloc_encode_std_i32(FLC_SM_DATASPACE, -42, NULL, 0);
    wrote = flc_gralloc_encode_std_i32(FLC_SM_DATASPACE, -42, buf, sizeof(buf));
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_DATASPACE, &off) &&
          wrote == (int32_t)(off + 4u) && read_i32(buf + off) == -42,
          "encode_std_i32 size-query & payload");

    need = flc_gralloc_encode_std_u32(FLC_SM_PIXEL_FORMAT_FOURCC, FLC_FOURCC_AB24, NULL, 0);
    wrote = flc_gralloc_encode_std_u32(FLC_SM_PIXEL_FORMAT_FOURCC, FLC_FOURCC_AB24, buf, sizeof(buf));
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_PIXEL_FORMAT_FOURCC, &off) &&
          wrote == (int32_t)(off + 4u) && read_u32(buf + off) == FLC_FOURCC_AB24,
          "encode_std_u32 size-query & payload");

    const char *nm = "flc-test";
    need = flc_gralloc_encode_std_str(FLC_SM_NAME, nm, NULL, 0);
    wrote = flc_gralloc_encode_std_str(FLC_SM_NAME, nm, buf, sizeof(buf));
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_NAME, &off) &&
          read_i64(buf + off) == 8 && memcmp(buf + off + 8u, nm, 8u) == 0 &&
          wrote == (int32_t)(off + 8u + 8u),
          "encode_std_str size-query & payload");

    need = flc_gralloc_encode_std_ext(FLC_SM_COMPRESSION, FLC_COMP_TYPE_NAME, 0, NULL, 0);
    wrote = flc_gralloc_encode_std_ext(FLC_SM_COMPRESSION, FLC_COMP_TYPE_NAME, 0, buf, sizeof(buf));
    size_t clen = strlen(FLC_COMP_TYPE_NAME);
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_COMPRESSION, &off) &&
          read_i64(buf + off) == (int64_t)clen &&
          memcmp(buf + off + 8u, FLC_COMP_TYPE_NAME, clen) == 0 &&
          read_i64(buf + off + 8u + clen) == 0,
          "encode_std_ext size-query & payload");

    need = flc_gralloc_encode_std_crop(1080u, 1920u, NULL, 0);
    wrote = flc_gralloc_encode_std_crop(1080u, 1920u, buf, sizeof(buf));
    CHECK(need == wrote && check_std_hdr(buf, wrote, FLC_SM_CROP, &off) &&
          read_i64(buf + off) == 1 &&
          read_i32(buf + off + 8u) == 0 && read_i32(buf + off + 12u) == 0 &&
          read_i32(buf + off + 16u) == 1080 && read_i32(buf + off + 20u) == 1920 &&
          wrote == (int32_t)(off + 24u),
          "encode_std_crop size-query & payload");

    CHECK(flc_gralloc_encode_std_plane_layouts(NULL, buf, sizeof(buf)) == -FLC_AIMAPPER_ERROR_BAD_VALUE,
          "encode_std_plane_layouts null negative");

    int32_t pl_fmts[] = {
        FLC_PF_RGBA_8888, FLC_PF_RGBX_8888, FLC_PF_BGRA_8888, FLC_PF_RGB_888,
        FLC_PF_RGB_565, FLC_PF_RGBA_FP16, FLC_PF_RGBA_1010102, FLC_PF_YCBCR_420_888, FLC_PF_BLOB
    };
    for (size_t i = 0; i < sizeof(pl_fmts) / sizeof(pl_fmts[0]); i++) {
        flc_gralloc_layout_t ly;
        uint32_t h = (pl_fmts[i] == FLC_PF_BLOB) ? 1u : 64u;
        int rc = flc_gralloc_calc_layout(64u, h, 1u, pl_fmts[i], &ly);
        need = flc_gralloc_encode_std_plane_layouts(&ly, NULL, 0);
        wrote = flc_gralloc_encode_std_plane_layouts(&ly, buf, sizeof(buf));
        int64_t want_planes = (pl_fmts[i] == FLC_PF_YCBCR_420_888) ? 2 : 1;
        CHECK(rc == 0 && need > 0 && need == wrote && wrote <= (int32_t)sizeof(buf) &&
              check_std_hdr(buf, wrote, FLC_SM_PLANE_LAYOUTS, &off) &&
              read_i64(buf + off) == want_planes,
              "encode_std_plane_layouts format");
    }

    /* 验证缓冲不足时只计数不越界 */
    uint8_t small[16];
    memset(small, 0xaa, sizeof(small));
    int32_t trunc_need = flc_gralloc_encode_std_u64(FLC_SM_BUFFER_ID, 7ull, small, sizeof(small));
    CHECK(trunc_need == (int32_t)(8u + FLC_SM_TYPE_LEN + 8u + 8u),
          "encode trunc returns full required length");
}

int main(void) {
    printf("gralloc_test: start\n");
    test_abi_offsets();
    test_layouts();
    test_handle_validation();
    test_metadata_encoders();
    printf("gralloc_test: pass=%d fail=%d result=%s\n",
           g_pass, g_fail, g_fail == 0 ? "PASS" : "FAIL");
    return g_fail == 0 ? 0 : 1;
}
