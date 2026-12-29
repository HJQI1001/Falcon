/* Falcon: common 静态库对外接口（bionic 进程使用） */
#ifndef FLC_COMMON_H
#define FLC_COMMON_H
#include <stdint.h>
#include "falcon/flc_ctl.h"
#include "falcon/flc_shm.h"

void flc_common_page_init(void);
void flc_log_open_file(const char *path);
void flc_log(int prio, const char *tag, const char *fmt, ...);

int flc_ctl_send(int fd, uint16_t cmd, int32_t status, const void *payload, uint32_t len,
                const int *fds, uint32_t nfds);
int flc_ctl_recv(int fd, flc_ctl_hdr_t *h, void *buf, uint32_t cap, int *fds, uint32_t *nfds);
#endif
