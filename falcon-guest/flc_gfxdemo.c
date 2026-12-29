/* Falcon M6/M2-2: flc_gfxdemo —— 在 Guest 内绘制动态画面。
 * 支持 --backend=auto|vk|gles|shm（默认 auto：flc_gpu 可达走 GLES，不可达回落 /dev/flc_fb0 共享内存）。
 * 每帧包含：大号帧序号、单调时间毫秒、移动的竖条，防止静态假帧。
 * 用法：flc_gfxdemo [--frames N] [--sec S] [--fps F] [--backend auto|vk|gles|shm] */
#include <fcntl.h>
#include <sys/mman.h>
#include <unistd.h>
#include "guest_common.h"
#include "falcon/flc_gfx.h"
#include "falcon/flc_gpu.h"

extern int flc_gfx_query_backend(void);
extern int flc_gfx_gles_run(long frames, long fps, long sec);
extern int flc_gfx_vk_run(long frames, long fps, long sec);

static const char *arg_str(int argc, char **argv, const char *key, const char *def) {
    size_t kl = strlen(key);
    for (int i = 1; i < argc; i++) {
        if (strncmp(argv[i], key, kl) == 0) {
            if (argv[i][kl] == '=') return argv[i] + kl + 1;
            if (argv[i][kl] == 0 && i + 1 < argc) return argv[i + 1];
        }
    }
    return def;
}

/* 5x7 点阵数字与少量字符 */
static const uint8_t FONT[12][7] = {
    {0x0e,0x11,0x13,0x15,0x19,0x11,0x0e}, {0x04,0x0c,0x04,0x04,0x04,0x04,0x0e},
    {0x0e,0x11,0x01,0x02,0x04,0x08,0x1f}, {0x1f,0x02,0x04,0x02,0x01,0x11,0x0e},
    {0x02,0x06,0x0a,0x12,0x1f,0x02,0x02}, {0x1f,0x10,0x1e,0x01,0x01,0x11,0x0e},
    {0x06,0x08,0x10,0x1e,0x11,0x11,0x0e}, {0x1f,0x01,0x02,0x04,0x08,0x08,0x08},
    {0x0e,0x11,0x11,0x0e,0x11,0x11,0x0e}, {0x0e,0x11,0x11,0x0f,0x01,0x02,0x0c},
    {0,0,0,0,0,0,0}, {0,0,0,0,0,0,0}
};

/* 整段写入同一颜色（RGBA8888，行内 4 字节对齐） */
static void fill_rect(uint8_t *fb, uint32_t stride, uint32_t x, uint32_t y, uint32_t w, uint32_t h, uint32_t rgba) {
    for (uint32_t yy = 0; yy < h; yy++) {
        uint32_t *row = (uint32_t *)(void *)(fb + (size_t)(y + yy) * stride) + x;
        for (uint32_t xx = 0; xx < w; xx++) row[xx] = rgba;
    }
}

static void draw_digit(uint8_t *fb, uint32_t stride, int d, uint32_t x0, uint32_t y0, uint32_t scale, uint32_t color) {
    if (d < 0 || d > 9) return;
    for (int r = 0; r < 7; r++)
        for (int c = 0; c < 5; c++)
            if (FONT[d][r] & (0x10 >> c))
                fill_rect(fb, stride, x0 + (uint32_t)c * scale, y0 + (uint32_t)r * scale, scale, scale, color);
}

static void draw_number(uint8_t *fb, uint32_t stride, uint64_t v, uint32_t x0, uint32_t y0, uint32_t scale, uint32_t color) {
    char s[24];
    int n = snprintf(s, sizeof s, "%llu", (unsigned long long)v);
    for (int i = 0; i < n; i++) draw_digit(fb, stride, s[i] - '0', x0 + (uint32_t)i * 6 * scale, y0, scale, color);
}

int main(int argc, char **argv) {
    long frames = flc_arg_long(argc, argv, "--frames", 0);
    long fps = flc_arg_long(argc, argv, "--fps", 30);
    long sec = flc_arg_long(argc, argv, "--sec", 0);
    if (fps <= 0) fps = 30;
    const char *be = arg_str(argc, argv, "--backend", "auto");
    if (strcmp(be, "gles") == 0) {
        return flc_gfx_gles_run(frames, fps, sec);
    }
    if (strcmp(be, "vk") == 0) {
        return flc_gfx_vk_run(frames, fps, sec);
    }
    if (strcmp(be, "auto") == 0) {
        int qbe = flc_gfx_query_backend();
        if (qbe == (int)FLC_GPU_BE_VK) return flc_gfx_vk_run(frames, fps, sec);
        if (qbe == (int)FLC_GPU_BE_GLES) return flc_gfx_gles_run(frames, fps, sec);
    }
    int fd = open("/dev/flc_fb0", O_RDWR);
    if (fd < 0) { printf("flc_gfxdemo: open /dev/flc_fb0 failed: %s\n", strerror(errno)); return 1; }
    flc_fb_header_t *h = mmap(0, sizeof(flc_fb_header_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (h == MAP_FAILED || h->magic != FLC_FB_MAGIC) { printf("flc_gfxdemo: bad fb header\n"); return 1; }
    size_t total = h->data_off + (size_t)h->slot_bytes * FLC_FB_SLOTS;
    munmap(h, sizeof(flc_fb_header_t));
    uint8_t *base = mmap(0, total, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (base == MAP_FAILED) { printf("flc_gfxdemo: mmap failed\n"); return 1; }
    h = (flc_fb_header_t *)base;
    uint32_t W = h->width, H = h->height, S = h->stride_bytes;
    flc_gpu_pace_t pace = flc_gpu_clamp_pace((uint32_t)fps, FLC_GPU_PACE_SAFE_MAX_HZ, 0);
    uint64_t period = pace.interval_ns;
    uint64_t start_ns = flc_mono_ns();
    uint64_t next = start_ns;
    uint64_t end_ns = (sec > 0) ? (start_ns + (uint64_t)sec * 1000000000ull) : 0ull;
    printf("flc_gfxdemo: start %ux%u target_fps=%u clamped_fps=%u interval_ns=%llu\n",
           W, H, pace.target_hz, pace.clamped_hz, (unsigned long long)period);
    fflush(stdout);

    static uint32_t crc_table[256];
    flc_crc32_init(crc_table);
    /* 序号接着缓冲里已发布的帧数走，重启本程序后 frames.csv 的 seq 仍然递增 */
    uint64_t seq = atomic_load(&h->produced);
    uint64_t done = 0;
    for (;;) {
        uint64_t t0 = flc_mono_ns();
        uint32_t slot = flc_fb_acquire_write(h);
        uint8_t *fb = base + h->data_off + (size_t)slot * h->slot_bytes;
        seq++;
        /* 背景：随帧缓慢变化的颜色 */
        uint32_t bg = 0xff000000u | ((uint32_t)(seq * 3 % 256) << 16) | ((uint32_t)(seq * 5 % 256) << 8) | (uint32_t)(seq * 7 % 256);
        fill_rect(fb, S, 0, 0, W, 1, bg);
        for (uint32_t y = 1; y < H; y++) memcpy(fb + (size_t)y * S, fb, (size_t)W * 4);
        /* 移动竖条 */
        uint32_t bar = (uint32_t)((seq * 8) % W);
        fill_rect(fb, S, bar, 0, W - bar < 24 ? W - bar : 24, H, 0xffffffffu);
        /* 大号帧序号与时间 */
        draw_number(fb, S, seq, 40, 200, 16, 0xff00ffffu);
        draw_number(fb, S, t0 / 1000000ull, 40, 500, 10, 0xff00ff00u);

        h->slot[slot].frame_seq = seq;
        h->slot[slot].mono_ns = flc_mono_ns();
        h->slot[slot].crc32 = flc_crc32(crc_table, fb, (size_t)S * H);
        flc_fb_publish(h, slot);
        if (seq % 30 == 0) { printf("flc_gfxdemo: frame seq=%llu\n", (unsigned long long)seq); fflush(stdout); }
        done++;
        if (frames > 0 && (long)done >= frames) break;
        if (end_ns > 0ull && flc_mono_ns() >= end_ns) break;
        next += period;
        uint64_t now = flc_mono_ns();
        if (now < next) flc_sleep_until_mono_ns(next);
        else if (now - next > period) next = now; /* 落后超过一帧时不追帧，避免突发 */
    }
    uint64_t elapsed_ns = flc_mono_ns() - start_ns;
    double avg_fps = elapsed_ns > 0ull ? ((double)done * 1000000000.0) / (double)elapsed_ns : 0.0;
    printf("flc_gfxdemo: done frames=%llu elapsed_ms=%.1f avg_fps=%.2f\n",
           (unsigned long long)done, (double)elapsed_ns / 1000000.0, avg_fps);
    return 0;
}
