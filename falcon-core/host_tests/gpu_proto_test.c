/* Falcon M2-2: flc_gpu.h 协议 ABI、编码转换与指令白名单单测 */
#include <math.h>
#include <stdio.h>
#include <string.h>
#include "falcon/flc_gpu.h"

static int g_pass, g_fail;

static void expect(const char *name, int cond) {
    if (cond) {
        g_pass++;
        printf("PASS %s\n", name);
    } else {
        g_fail++;
        printf("FAIL %s\n", name);
    }
}

int main(void) {
    /* 1. 结构体尺寸 ABI */
    expect("abi_hdr_24", sizeof(flc_gpu_hdr_t) == 24);
    expect("abi_cmd_20", sizeof(flc_gpu_cmd_t) == 20);
    expect("abi_frame_32", sizeof(flc_gpu_frame_t) == 32);
    expect("abi_backend_info_24", sizeof(flc_gpu_backend_info_t) == 24);
    expect("abi_out_frame_48", sizeof(flc_gpu_out_frame_t) == 48);
    expect("abi_out_release_16", sizeof(flc_gpu_out_release_t) == 16);
    expect("abi_pace_16", sizeof(flc_gpu_pace_t) == 16);
    expect("abi_sink_16", sizeof(flc_gpu_sink_t) == 16);
    expect("msg_set_pace_8", FLC_GPU_SET_PACE == 8);
    expect("msg_set_sink_9", FLC_GPU_SET_SINK == 9);
    expect("out_msg_pace_4", FLC_OUT_PACE == 4);
    expect("out_msg_sink_5", FLC_OUT_SINK == 5);

    /* 2. 消息头校验 */
    flc_gpu_hdr_t h = { FLC_GPU_MAGIC, FLC_GPU_VERSION, FLC_GPU_CMDS, 1, 20, 0, 0 };
    expect("hdr_ok", flc_gpu_validate_hdr(&h) == 0);
    h.magic = 0x12345678u;
    expect("hdr_bad_magic", flc_gpu_validate_hdr(&h) != 0);
    h.magic = FLC_GPU_MAGIC;
    h.version = 2;
    expect("hdr_bad_version", flc_gpu_validate_hdr(&h) != 0);
    h.version = FLC_GPU_VERSION;
    h.len = FLC_GPU_MAX_PAYLOAD + 1u;
    expect("hdr_len_overflow", flc_gpu_validate_hdr(&h) != 0);
    h.len = 20;
    h.n_fds = 3;
    expect("hdr_too_many_fds", flc_gpu_validate_hdr(&h) != 0);

    /* 3. 指令白名单与参数边界 */
    flc_gpu_cmd_t c;
    memset(&c, 0, sizeof c);
    c.op = FLC_GL_VIEWPORT; c.argc = 4; c.arg[2] = 720; c.arg[3] = 1280;
    expect("cmd_viewport_ok", flc_gpu_validate_cmd(&c) == 0);
    c.arg[2] = FLC_GPU_MAX_DIM + 1u;
    expect("cmd_viewport_oob", flc_gpu_validate_cmd(&c) != 0);
    c.argc = 3; c.arg[2] = 720;
    expect("cmd_viewport_bad_argc", flc_gpu_validate_cmd(&c) != 0);

    memset(&c, 0, sizeof c);
    c.op = FLC_GL_ENABLE; c.argc = 1; c.arg[0] = FLC_GL_SCISSOR_TEST_VAL;
    expect("cmd_enable_scissor_ok", flc_gpu_validate_cmd(&c) == 0);
    c.arg[0] = 0x0BE2u; /* 未放行的能力 */
    expect("cmd_enable_other_rejected", flc_gpu_validate_cmd(&c) != 0);

    memset(&c, 0, sizeof c);
    c.op = FLC_GL_DISABLE; c.argc = 1; c.arg[0] = FLC_GL_SCISSOR_TEST_VAL;
    expect("cmd_disable_scissor_ok", flc_gpu_validate_cmd(&c) == 0);

    memset(&c, 0, sizeof c);
    c.op = FLC_GL_SCISSOR; c.argc = 4; c.arg[0] = 10; c.arg[1] = 20; c.arg[2] = 100; c.arg[3] = 200;
    expect("cmd_scissor_ok", flc_gpu_validate_cmd(&c) == 0);

    memset(&c, 0, sizeof c);
    c.op = FLC_GL_CLEAR_COLOR; c.argc = 4;
    c.arg[0] = flc_gpu_f2u(0.25f);
    c.arg[1] = flc_gpu_f2u(0.5f);
    c.arg[2] = flc_gpu_f2u(0.75f);
    c.arg[3] = flc_gpu_f2u(1.0f);
    expect("cmd_clear_color_ok", flc_gpu_validate_cmd(&c) == 0);
    expect("cmd_f2u_roundtrip", fabsf(flc_gpu_u2f(c.arg[0]) - 0.25f) < 1e-6f);
    c.arg[0] = flc_gpu_f2u(NAN);
    expect("cmd_clear_color_nan_rejected", flc_gpu_validate_cmd(&c) != 0);
    c.arg[0] = flc_gpu_f2u(1.5f);
    expect("cmd_clear_color_gt1_rejected", flc_gpu_validate_cmd(&c) != 0);
    c.arg[0] = flc_gpu_f2u(-0.1f);
    expect("cmd_clear_color_neg_rejected", flc_gpu_validate_cmd(&c) != 0);

    memset(&c, 0, sizeof c);
    c.op = FLC_GL_CLEAR; c.argc = 1; c.arg[0] = FLC_GL_COLOR_BUFFER_BIT_VAL;
    expect("cmd_clear_ok", flc_gpu_validate_cmd(&c) == 0);
    c.arg[0] = 0x00000100u; /* DEPTH_BUFFER_BIT 不在子集内 */
    expect("cmd_clear_bad_mask", flc_gpu_validate_cmd(&c) != 0);

    c.op = 99;
    expect("cmd_unknown_op_rejected", flc_gpu_validate_cmd(&c) != 0);

    /* 4. 高刷节拍钳制与一致性校验（M3-0c） */
    flc_gpu_pace_t p = flc_gpu_clamp_pace(30u, 120u, 0);
    expect("pace_30_on_120", p.target_hz == 30u && p.clamped_hz == 30u && p.interval_ns == 33333333ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(60u, 120u, 0);
    expect("pace_60_on_120", p.target_hz == 60u && p.clamped_hz == 60u && p.interval_ns == 16666666ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(90u, 120u, 0);
    expect("pace_90_on_120", p.target_hz == 90u && p.clamped_hz == 90u && p.interval_ns == 11111111ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(120u, 120u, 0);
    expect("pace_120_on_120", p.target_hz == 120u && p.clamped_hz == 120u && p.interval_ns == 8333333ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(144u, 120u, 0);
    expect("pace_144_clamped_120", p.target_hz == 144u && p.clamped_hz == 120u && p.interval_ns == 8333333ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(185u, 120u, 0);
    expect("pace_185_clamped_120", p.target_hz == 185u && p.clamped_hz == 120u && p.interval_ns == 8333333ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(185u, 185u, 0);
    expect("pace_185_on_185", p.target_hz == 185u && p.clamped_hz == 185u && p.interval_ns == 5405405ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(120u, 120u, 1);
    expect("pace_quirk_caps_60", p.target_hz == 120u && p.clamped_hz == 60u && p.interval_ns == 16666666ull && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(0u, 120u, 0);
    expect("pace_zero_defaults_120", p.target_hz == 120u && p.clamped_hz == 120u && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(0u, 60u, 0);
    expect("pace_zero_clamped_60_on_60hz", p.target_hz == 120u && p.clamped_hz == 60u && flc_gpu_validate_pace(&p) == 0);
    p = flc_gpu_clamp_pace(999u, 240u, 0);
    expect("pace_overflow_clamped_185", p.target_hz == 185u && p.clamped_hz == 185u && flc_gpu_validate_pace(&p) == 0);

    flc_gpu_pace_t bad = { 120u, 120u, 1000ull };
    expect("pace_bad_interval", flc_gpu_validate_pace(&bad) != 0);
    bad = (flc_gpu_pace_t){ 60u, 120u, 8333333ull };
    expect("pace_clamped_gt_target", flc_gpu_validate_pace(&bad) != 0);
    bad = (flc_gpu_pace_t){ 0u, 30u, 33333333ull };
    expect("pace_bad_zero_target", flc_gpu_validate_pace(&bad) != 0);
    bad = (flc_gpu_pace_t){ 200u, 120u, 8333333ull };
    expect("pace_bad_gt_max", flc_gpu_validate_pace(&bad) != 0);

    /* 5. 离屏渲染槽（OffscreenSink）参数校验与节流周期（M4-0a） */
    flc_gpu_sink_t sk = flc_gpu_normalize_sink(FLC_SINK_OFFSCREEN, 1u, 0u);
    expect("sink_offscreen_1hz_ok", sk.mode == FLC_SINK_OFFSCREEN && sk.max_bg_hz == 1u &&
           sk.flags == 0u && flc_gpu_validate_sink(&sk) == 0 &&
           flc_gpu_sink_bg_interval_ns(&sk) == 1000000000ull);
    sk = flc_gpu_normalize_sink(FLC_SINK_OFFSCREEN, 0u, 2u);
    expect("sink_offscreen_zero_defaults_1hz", sk.max_bg_hz == 1u && sk.session_id == 2u &&
           flc_gpu_validate_sink(&sk) == 0);
    sk = flc_gpu_normalize_sink(FLC_SINK_OFFSCREEN, 99u, 1u);
    expect("sink_offscreen_clamped_5hz", sk.max_bg_hz == 5u &&
           flc_gpu_sink_bg_interval_ns(&sk) == 200000000ull &&
           flc_gpu_validate_sink(&sk) == 0);
    sk = flc_gpu_normalize_sink(FLC_SINK_DISPLAY, 1u, 0u);
    expect("sink_display_interval_zero", sk.mode == FLC_SINK_DISPLAY &&
           flc_gpu_sink_bg_interval_ns(&sk) == 0ull && flc_gpu_validate_sink(&sk) == 0);

    flc_gpu_sink_t bad_sk = { 2u, 1u, 0u, 0u };
    expect("sink_bad_mode", flc_gpu_validate_sink(&bad_sk) != 0);
    bad_sk = (flc_gpu_sink_t){ FLC_SINK_OFFSCREEN, 0u, 0u, 0u };
    expect("sink_bad_offscreen_zero_hz", flc_gpu_validate_sink(&bad_sk) != 0);
    bad_sk = (flc_gpu_sink_t){ FLC_SINK_OFFSCREEN, 6u, 0u, 0u };
    expect("sink_bad_hz_gt_max", flc_gpu_validate_sink(&bad_sk) != 0);
    bad_sk = (flc_gpu_sink_t){ FLC_SINK_DISPLAY, 1u, 0u, 1u };
    expect("sink_bad_nonzero_flags", flc_gpu_validate_sink(&bad_sk) != 0);
    expect("sink_null_rejected", flc_gpu_validate_sink(NULL) != 0);

    printf("gpu_proto_test: pass=%d fail=%d\n", g_pass, g_fail);
    return g_fail == 0 ? 0 : 1;
}
