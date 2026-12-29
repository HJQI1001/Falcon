/* Falcon M1/M6-0: /dev/socket/logdw 接收端 -> guest.log & logcat.log（带滚动上限）。
 * bionic liblog 以 SOCK_DGRAM 向 /dev/log/logdw（即 /dev/socket/logdw）发送日志，
 * 格式：android_log_header_t(11 字节) + priority(1) + tag\0 + message\0。 */
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#include "boot_priv.h"

#define FLC_LOG_MAX_BYTES (4u << 20) /* 单文件 4 MiB 滚动上限 */

static int g_sock = -1;
static int g_out = -1;
static int g_logcat = -1;
static size_t g_out_bytes = 0;
static size_t g_logcat_bytes = 0;
static char g_out_path[512];
static char g_logcat_path[512];

static int rotate_log_if_needed(int *fd_p, size_t *bytes_p, const char *path, size_t add_len) {
    if (*fd_p < 0) return -1;
    if (*bytes_p + add_len <= FLC_LOG_MAX_BYTES) return *fd_p;
    close(*fd_p);
    *fd_p = -1;
    char bak[520];
    snprintf(bak, sizeof bak, "%s.1", path);
    (void)rename(path, bak);
    *fd_p = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    *bytes_p = 0;
    return *fd_p;
}

int boot_logsink_fd(void) { return g_sock; }

int boot_logsink_init(void) {
    char path[512], gs[480];
    struct stat st;
    snprintf(gs, sizeof gs, "%s/gs", g_boot.run);
    mkdir(gs, 0700);
    snprintf(path, sizeof path, "%s/logdw", gs);
    unlink(path);
    g_sock = socket(AF_UNIX, SOCK_DGRAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
    if (g_sock < 0) return -1;
    struct sockaddr_un sa;
    memset(&sa, 0, sizeof sa);
    sa.sun_family = AF_UNIX;
    snprintf(sa.sun_path, sizeof sa.sun_path, "%s", path);
    if (bind(g_sock, (struct sockaddr *)&sa, sizeof sa) != 0) return -1;
    chmod(path, 0666);
    snprintf(g_out_path, sizeof g_out_path, "%s/guest.log", g_boot.logs);
    snprintf(g_logcat_path, sizeof g_logcat_path, "%s/logcat.log", g_boot.logs);
    if (g_out >= 0) close(g_out);
    if (g_logcat >= 0) close(g_logcat);
    g_out = open(g_out_path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
    g_logcat = open(g_logcat_path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
    g_out_bytes = (g_out >= 0 && fstat(g_out, &st) == 0 && st.st_size > 0) ? (size_t)st.st_size : 0;
    g_logcat_bytes = (g_logcat >= 0 && fstat(g_logcat, &st) == 0 && st.st_size > 0) ? (size_t)st.st_size : 0;
    return g_out < 0 ? -1 : 0;
}

void boot_logsink_read(void) {
    unsigned char buf[8192];
    for (;;) {
        ssize_t n = recv(g_sock, buf, sizeof buf - 1, 0);
        if (n <= 0) return;
        if (n < 12 || g_out < 0) continue;
        /* 过滤非文本二进制日志流（EVENTS=2, STATS=5, SECURITY=7），避免输出乱码空行 */
        unsigned char log_id = buf[0];
        if (log_id == 2 || log_id == 5 || log_id == 7) continue;
        buf[n] = 0;
        unsigned char prio = buf[11];
        const char *tag = (const char *)buf + 12;
        size_t tl = strnlen(tag, (size_t)n - 12);
        const char *msg = tag + tl + 1;
        size_t ml = msg < (const char *)buf + n ? strnlen(msg, (size_t)((const char *)buf + n - msg)) : 0;
        if (tl == 0 && ml == 0) continue;
        static const char lv[] = "??VDIWEF";
        char line[8300];
        int m = snprintf(line, sizeof line, "%c/%.*s: %.*s\n", prio < 8 ? lv[prio] : '?',
                         (int)tl, tag, (int)ml, msg);
        if (m > 0) {
            size_t len = (size_t)m;
            if (rotate_log_if_needed(&g_out, &g_out_bytes, g_out_path, len) >= 0) {
                (void)!write(g_out, line, len);
                g_out_bytes += len;
            }
            if (rotate_log_if_needed(&g_logcat, &g_logcat_bytes, g_logcat_path, len) >= 0) {
                (void)!write(g_logcat, line, len);
                g_logcat_bytes += len;
            }
        }
    }
}
