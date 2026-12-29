/* Falcon M2-2: :gpu_slot 进程内部共享声明 */
#ifndef FLC_SLOT_PRIV_H
#define FLC_SLOT_PRIV_H
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <stdint.h>
#include "falcon/flc_gpu.h"

#define FLC_SLOT_W 720u
#define FLC_SLOT_H 1280u

typedef struct flc_ahb_slot {
    AHardwareBuffer *ahb;
    EGLImageKHR img;
    GLuint tex;
    GLuint fbo;
    uint32_t stride_px;
    uint32_t width;
    uint32_t height;
    uint64_t cpu_read_usage; /* 实际生效的 CPU 读取标志（优先 OFTEN 缓存映射） */
    int in_flight;       /* 1 表示已发给主进程等待归还 */
    int sent_to_out;     /* 当前 out_client 是否已收到该槽句柄 */
    int release_fence;   /* 主进程归还的 release fence fd（-1 表示无） */
    uint64_t frame_seq;
} flc_ahb_slot_t;

typedef struct flc_slot_gles {
    EGLDisplay dpy;
    EGLConfig cfg;
    EGLSurface pbuf;
    EGLContext ctx;
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC fn_gncb;
    PFNEGLCREATEIMAGEKHRPROC fn_create_img;
    PFNEGLDESTROYIMAGEKHRPROC fn_destroy_img;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC fn_tex_img;
    PFNEGLCREATESYNCKHRPROC fn_create_sync;
    PFNEGLDESTROYSYNCKHRPROC fn_destroy_sync;
    PFNEGLWAITSYNCKHRPROC fn_wait_sync;
    PFNEGLDUPNATIVEFENCEFDANDROIDPROC fn_dup_fence;
    int has_native_fence;
    int software_renderer;
    char renderer[160];
    uint32_t width;
    uint32_t height;
    flc_ahb_slot_t slots[FLC_GPU_SLOTS];
    uint32_t next_slot;
    uint32_t crc_table[256];
} flc_slot_gles_t;

int slot_ahb_init_pool(flc_slot_gles_t *g, uint32_t w, uint32_t h);
int slot_ahb_init_pool_raw(flc_slot_gles_t *g, uint32_t w, uint32_t h);
void slot_ahb_destroy_pool(flc_slot_gles_t *g);
int slot_ahb_acquire_free(flc_slot_gles_t *g, uint32_t *out_slot,
                          int use_gpu_fence_wait, uint64_t *out_fence_wait_us);
int slot_ahb_inflight_count(const flc_slot_gles_t *g);
void slot_ahb_reset_sent(flc_slot_gles_t *g);
void slot_ahb_reset_inflight(flc_slot_gles_t *g);
int slot_ahb_crc32(flc_slot_gles_t *g, uint32_t idx, uint32_t *out_crc);
int slot_ahb_send_handle(flc_slot_gles_t *g, uint32_t idx, int sock_fd);

int slot_gles_init(flc_slot_gles_t *g, uint32_t w, uint32_t h);
void slot_gles_destroy(flc_slot_gles_t *g);
int slot_gles_exec_cmds(flc_slot_gles_t *g, uint32_t slot_idx, const flc_gpu_cmd_t *cmds, uint32_t count);
int slot_gles_present(flc_slot_gles_t *g, uint32_t slot_idx, int sample_crc,
                      int *out_fence_fd, uint32_t *out_crc);

#endif
