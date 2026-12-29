/* Falcon Phase 6 (M6-0): freestanding 虚拟 /dev/ashmem 驱动。
 * 底层基于 memfd_create（含 flc_shm_engine 三级回落），元数据以 (st_dev, st_ino) 为键，
 * 天然支持 dup / fork / Binder SCM_RIGHTS 跨进程传递后的尺寸与权限查询。 */
#include <asm/unistd.h>
#include <linux/fcntl.h>
#include <linux/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include "raw.h"

#define FLC_ASHMEM_IOC_MAGIC     0x77u
#define FLC_ASHMEM_NAME_LEN      256u
#define FLC_ASHMEM_SLOTS         256u
#define FLC_ASHMEM_PROT_ALL      ((unsigned long)(PROT_READ | PROT_WRITE | PROT_EXEC))
#define FLC_ASHMEM_AT_EMPTY_PATH 0x1000 /* FLC_ALLOW:Linux AT_EMPTY_PATH 标志值，与页大小无关 */

struct flc_ashmem_pin {
    uint32_t offset;
    uint32_t len;
};

#define FLC_ASHMEM_SET_NAME        _IOW(FLC_ASHMEM_IOC_MAGIC, 1, char[FLC_ASHMEM_NAME_LEN])
#define FLC_ASHMEM_GET_NAME        _IOR(FLC_ASHMEM_IOC_MAGIC, 2, char[FLC_ASHMEM_NAME_LEN])
#define FLC_ASHMEM_SET_SIZE        _IOW(FLC_ASHMEM_IOC_MAGIC, 3, size_t)
#define FLC_ASHMEM_GET_SIZE        _IO(FLC_ASHMEM_IOC_MAGIC, 4)
#define FLC_ASHMEM_SET_PROT_MASK   _IOW(FLC_ASHMEM_IOC_MAGIC, 5, unsigned long)
#define FLC_ASHMEM_GET_PROT_MASK   _IO(FLC_ASHMEM_IOC_MAGIC, 6)
#define FLC_ASHMEM_PIN             _IOW(FLC_ASHMEM_IOC_MAGIC, 7, struct flc_ashmem_pin)
#define FLC_ASHMEM_UNPIN           _IOW(FLC_ASHMEM_IOC_MAGIC, 8, struct flc_ashmem_pin)
#define FLC_ASHMEM_GET_PIN_STATUS  _IO(FLC_ASHMEM_IOC_MAGIC, 9)
#define FLC_ASHMEM_PURGE_ALL_CACHE _IO(FLC_ASHMEM_IOC_MAGIC, 10)
#define FLC_ASHMEM_GET_FILE_ID     _IOR(FLC_ASHMEM_IOC_MAGIC, 11, unsigned long)

typedef struct flc_ashmem_entry {
    int used;
    uint64_t dev;
    uint64_t ino;
    uint64_t seq;
    size_t size;
    unsigned long prot_mask;
    int pinned;
    char name[FLC_ASHMEM_NAME_LEN];
} flc_ashmem_entry_t;

static _Atomic int g_ashmem_lock;
static uint64_t g_ashmem_seq;
static flc_ashmem_entry_t g_ashmem[FLC_ASHMEM_SLOTS];

static void ashmem_lock(void) {
    int expect = 0;
    while (!atomic_compare_exchange_weak(&g_ashmem_lock, &expect, 1)) {
        expect = 0;
        flc_sys4(__NR_sched_yield, 0, 0, 0, 0);
    }
}

static void ashmem_unlock(void) {
    atomic_store(&g_ashmem_lock, 0);
}

static flc_ashmem_entry_t *ashmem_find_or_alloc_locked(uint64_t dev, uint64_t ino, size_t cur_size) {
    flc_ashmem_entry_t *empty = 0;
    flc_ashmem_entry_t *oldest = &g_ashmem[0];
    for (size_t i = 0; i < FLC_ASHMEM_SLOTS; i++) {
        flc_ashmem_entry_t *e = &g_ashmem[i];
        if (e->used && e->dev == dev && e->ino == ino) {
            e->seq = ++g_ashmem_seq;
            if (cur_size > 0 && e->size == 0) e->size = cur_size;
            return e;
        }
        if (!e->used && !empty) empty = e;
        if (e->used && e->seq < oldest->seq) oldest = e;
    }
    flc_ashmem_entry_t *slot = empty ? empty : oldest;
    memset(slot, 0, sizeof *slot);
    slot->used = 1;
    slot->dev = dev;
    slot->ino = ino;
    slot->seq = ++g_ashmem_seq;
    slot->size = cur_size;
    slot->prot_mask = FLC_ASHMEM_PROT_ALL;
    slot->pinned = 0;
    return slot;
}

/* fork 后子进程里仅重置锁，保留已继承 fd 对应的 inode 元数据 */
void flc_ashmem_after_fork(void) {
    atomic_store(&g_ashmem_lock, 0);
}

long flc_ashmem_open(long flags) {
    long fd = flc_shm_engine("flc-ashmem", flags & O_CLOEXEC);
    if (fd < 0) return fd;
    struct stat st;
    if (flc_sys4(__NR_newfstatat, fd, "", &st, FLC_ASHMEM_AT_EMPTY_PATH) == 0) {
        ashmem_lock();
        (void)ashmem_find_or_alloc_locked((uint64_t)st.st_dev, (uint64_t)st.st_ino,
                                          st.st_size > 0 ? (size_t)st.st_size : 0u);
        ashmem_unlock();
    }
    return fd;
}

long flc_ashmem_ioctl(long fd, unsigned long cmd, void *arg) {
    fd = (int32_t)fd;
    cmd = (uint32_t)cmd;
    struct stat st;
    long sr = flc_sys4(__NR_newfstatat, fd, "", &st, FLC_ASHMEM_AT_EMPTY_PATH);
    if (sr < 0) return -EBADF;
    if (!S_ISREG(st.st_mode)) return -ENOTTY;

    uint64_t dev = (uint64_t)st.st_dev;
    uint64_t ino = (uint64_t)st.st_ino;
    size_t st_size = st.st_size > 0 ? (size_t)st.st_size : 0u;

    switch (cmd) {
    case FLC_ASHMEM_SET_NAME: {
        const char *src = (const char *)arg;
        if (!src) return -EFAULT;
        char tmp[FLC_ASHMEM_NAME_LEN];
        size_t i = 0;
        while (i + 1u < FLC_ASHMEM_NAME_LEN && src[i] != '\0') {
            tmp[i] = src[i];
            i++;
        }
        tmp[i] = '\0';
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        memcpy(e->name, tmp, FLC_ASHMEM_NAME_LEN);
        ashmem_unlock();
        return 0;
    }
    case FLC_ASHMEM_GET_NAME: {
        char *dst = (char *)arg;
        if (!dst) return -EFAULT;
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        memcpy(dst, e->name, FLC_ASHMEM_NAME_LEN);
        dst[FLC_ASHMEM_NAME_LEN - 1u] = '\0';
        ashmem_unlock();
        return 0;
    }
    case FLC_ASHMEM_SET_SIZE: {
        size_t req = (size_t)(uintptr_t)arg;
        if (req == 0u) return -EINVAL;
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        if (e->size > 0u || st_size > 0u) {
            ashmem_unlock();
            return -EINVAL;
        }
        long tr = flc_sys2(__NR_ftruncate, fd, (long)req);
        if (tr < 0) {
            ashmem_unlock();
            return tr;
        }
        e->size = req;
        ashmem_unlock();
        return 0;
    }
    case FLC_ASHMEM_GET_SIZE: {
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        size_t sz = st_size > 0u ? st_size : e->size;
        ashmem_unlock();
        return (long)sz;
    }
    case FLC_ASHMEM_SET_PROT_MASK: {
        unsigned long prot = (unsigned long)(uintptr_t)arg;
        if ((prot & ~FLC_ASHMEM_PROT_ALL) != 0ul) return -EINVAL;
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        /* 与内核 ashmem 语义一致：只允许收紧映射权限，禁止提权 */
        if ((prot & ~e->prot_mask) != 0ul) {
            ashmem_unlock();
            return -EINVAL;
        }
        e->prot_mask = prot;
        ashmem_unlock();
        return 0;
    }
    case FLC_ASHMEM_GET_PROT_MASK: {
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        unsigned long prot = e->prot_mask;
        ashmem_unlock();
        return (long)prot;
    }
    case FLC_ASHMEM_PIN:
    case FLC_ASHMEM_UNPIN: {
        const struct flc_ashmem_pin *pin = (const struct flc_ashmem_pin *)arg;
        if (!pin) return -EFAULT;
        ashmem_lock();
        flc_ashmem_entry_t *e = ashmem_find_or_alloc_locked(dev, ino, st_size);
        size_t sz = st_size > 0u ? st_size : e->size;
        if (pin->offset != 0u || pin->len != 0u) {
            if (sz == 0u || (size_t)pin->offset > sz || (size_t)pin->len > sz - (size_t)pin->offset) {
                ashmem_unlock();
                return -EINVAL;
            }
        }
        e->pinned = (cmd == FLC_ASHMEM_PIN) ? 1 : 0;
        ashmem_unlock();
        return 0;
    }
    case FLC_ASHMEM_GET_PIN_STATUS:
        return 0; /* 0 = ASHMEM_NOT_PURGED */
    case FLC_ASHMEM_PURGE_ALL_CACHE:
        return 0;
    case FLC_ASHMEM_GET_FILE_ID: {
        unsigned long *out = (unsigned long *)arg;
        if (!out) return -EFAULT;
        *out = (unsigned long)ino;
        return 0;
    }
    default:
        return -EINVAL;
    }
}
