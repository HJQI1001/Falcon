/* Falcon M2-3: :hw_bridge 服务端内部共享声明 */
#ifndef FLC_HW_PRIV_H
#define FLC_HW_PRIV_H
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include "falcon/flc_hw.h"

#define FLC_INPUT_QUEUE_CAP 1024u
#define FLC_IME_QUEUE_CAP   32u

typedef struct flc_ime_q_item {
    uint32_t seq;
    uint32_t len;
    uint8_t  data[sizeof(flc_ime_event_t) + FLC_IME_MAX_TEXT_BYTES];
} flc_ime_q_item_t;

typedef struct flc_hw_codec_entry {
    char hw_name[64];
    char sw_name[64];
    uint32_t max_w;
    uint32_t max_h;
} flc_hw_codec_entry_t;

typedef struct flc_hw_catalog {
    flc_hw_codec_entry_t avc;
    flc_hw_codec_entry_t hevc;
} flc_hw_catalog_t;

typedef struct flc_hw_server {
    pthread_t accept_th;
    _Atomic int stop;
    int wake_fd[2];
    int listen_fd;
    char files_dir[256];
    char diag_dir[256];
    char sock_path[280];
    char pkg_name[128];
    flc_hw_catalog_t catalog;

    pthread_mutex_t lock;
    int slot_active[FLC_HW_MAX_CONNS];
    int slot_joined[FLC_HW_MAX_CONNS];
    int slot_fd[FLC_HW_MAX_CONNS];
    pthread_t slot_th[FLC_HW_MAX_CONNS];
    _Atomic uint64_t active_conns;
    _Atomic uint64_t total_msgs;
    _Atomic uint64_t total_errors;

    /* 触控事件路由与 1024 上限有界 FIFO 队列（§6.5） */
    pthread_mutex_t input_lock;
    int input_sub_fd;
    flc_touch_event_t input_q[FLC_INPUT_QUEUE_CAP];
    uint32_t input_q_head;
    uint32_t input_q_tail;
    uint32_t input_q_count;
    uint64_t input_forwarded;
    uint64_t input_overflow;

    /* 宿主中文输入法有界 FIFO 队列（M4-2a，FLC_CH_IME=5，不落盘明文） */
    pthread_mutex_t ime_lock;
    int ime_sub_fd;
    flc_ime_q_item_t ime_q[FLC_IME_QUEUE_CAP];
    uint32_t ime_q_head;
    uint32_t ime_q_tail;
    uint32_t ime_q_count;
    uint64_t ime_forwarded;
    uint64_t ime_overflow;

    /* 宿主通知代理限流器与 JNI 回调句柄（M4-2b，FLC_CH_BRIDGE=6） */
    pthread_mutex_t bridge_lock;
    flc_bridge_notif_limiter_t bridge_lim;
    jobject service_ref;
} flc_hw_server_t;

JNIEnv *hw_attach_env(int *out_detached);
void hw_detach_env(int detached);

uint64_t hw_mono_ns(void);
uint64_t hw_count_open_fds(void);

int hw_send_msg(int fd, uint16_t channel, uint16_t type, uint32_t seq, int32_t status,
                const void *payload, uint32_t len, const int *fds, uint32_t nfds);
ssize_t hw_recv_msg(int fd, flc_hw_hdr_t *h, void *buf, uint32_t cap,
                    int *fds, uint32_t max_fds, uint32_t *out_nfds);

void hw_codec_handle_conn(flc_hw_server_t *srv, int conn_fd,
                          const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                          int *first_fds, uint32_t first_nfds);
void hw_audio_handle_conn(flc_hw_server_t *srv, int conn_fd,
                          const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                          int *first_fds, uint32_t first_nfds);
void hw_sensor_handle_conn(flc_hw_server_t *srv, int conn_fd,
                           const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                           int *first_fds, uint32_t first_nfds);
void hw_input_handle_conn(flc_hw_server_t *srv, int conn_fd,
                          const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                          int *first_fds, uint32_t first_nfds);
void hw_ime_handle_conn(flc_hw_server_t *srv, int conn_fd,
                        const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                        int *first_fds, uint32_t first_nfds);
void hw_bridge_handle_conn(flc_hw_server_t *srv, int conn_fd,
                           const flc_hw_hdr_t *first_h, const uint8_t *first_buf,
                           int *first_fds, uint32_t first_nfds);

#endif
