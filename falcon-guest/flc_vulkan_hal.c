/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): 虚拟 hwvulkan HAL 垫片（libvulkan_falcon.so -> /vendor/lib64/hw/vulkan.falcon.so）。
 * 封装 /data/local/tmp/libvulkan_gfxstream.so（经 kumquat 转发至 :gpu_slot），
 * 补齐 Android Loader 所需的 VK_ANDROID_native_buffer 与 ANB 图像跟踪钩子。 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>
#include "falcon/flc_gralloc_abi.h"

#define FLC_VK_ICD_PATH "/data/local/tmp/libvulkan_gfxstream.so"
#define FLC_KQ_SOCK_PATH "/dev/socket/kumquat-gpu-0"
#define FLC_VK_ANB_EXT_NAME "VK_ANDROID_native_buffer"
#define FLC_VK_STYPE_NATIVE_BUFFER_ANDROID 1000010000
#define FLC_VK_MAX_IMAGES 512u
#define FLC_VK_MAX_DEVS   16u

/* Android 内部 gralloc usage 位掩码 */
#define FLC_GRALLOC_USAGE_SW_READ_OFTEN   0x00000003ull
#define FLC_GRALLOC_USAGE_SW_WRITE_OFTEN  0x00000030ull
#define FLC_GRALLOC_USAGE_HW_TEXTURE      0x00000100ull
#define FLC_GRALLOC_USAGE_HW_RENDER       0x00000200ull

typedef PFN_vkVoidFunction (VKAPI_PTR *pfn_icd_gipa_t)(VkInstance, const char *);
typedef uint64_t (*pfn_host_img_t)(VkImage);

typedef struct vk_dev_entry {
    int used;
    VkDevice dev;
    VkInstance inst;
    PFN_vkGetDeviceProcAddr icd_gdpa;
    PFN_vkCreateImage icd_create_image;
    PFN_vkDestroyImage icd_destroy_image;
    PFN_vkQueueSubmit icd_queue_submit;
    PFN_vkQueueWaitIdle icd_queue_wait_idle;
    PFN_vkGetDeviceQueue icd_get_queue;
    uint32_t gfx_qf;
} vk_dev_entry_t;

typedef struct vk_img_entry {
    int used;
    VkDevice dev;
    VkImage img;
    uint64_t host_img_handle;
    uint32_t width;
    uint32_t height;
    uint32_t stride;
    int32_t format;
} vk_img_entry_t;

static pthread_mutex_t g_vk_lock = PTHREAD_MUTEX_INITIALIZER;
static void *g_icd_dl;
static pfn_icd_gipa_t g_icd_gipa;
static pfn_host_img_t g_fn_host_img;
static vk_dev_entry_t g_devs[FLC_VK_MAX_DEVS];
static vk_img_entry_t g_imgs[FLC_VK_MAX_IMAGES];
static uint32_t g_last_gfx_qf;
static VkInstance g_last_inst;

static int ensure_icd_locked(void) {
    if (g_icd_gipa) return 0;
    setenv("KUMQUAT_GPU_SOCKET_PATH", FLC_KQ_SOCK_PATH, 0);
    g_icd_dl = dlopen(FLC_VK_ICD_PATH, RTLD_NOW | RTLD_LOCAL);
    if (!g_icd_dl) return -ENOENT;
    g_icd_gipa = (pfn_icd_gipa_t)dlsym(g_icd_dl, "vk_icdGetInstanceProcAddr");
    g_fn_host_img = (pfn_host_img_t)dlsym(g_icd_dl, "gfxstream_vk_get_host_image_handle");
    if (!g_icd_gipa) {
        dlclose(g_icd_dl);
        g_icd_dl = NULL;
        return -ELIBBAD;
    }
    return 0;
}

static vk_dev_entry_t *find_dev_locked(VkDevice dev) {
    for (uint32_t i = 0; i < FLC_VK_MAX_DEVS; i++) {
        if (g_devs[i].used && g_devs[i].dev == dev) return &g_devs[i];
    }
    return NULL;
}

static VkResult VKAPI_CALL shim_enum_dev_exts_inst(VkPhysicalDevice pd, const char *layer,
                                                   uint32_t *count, VkExtensionProperties *props) {
    PFN_vkEnumerateDeviceExtensionProperties fn = NULL;
    pthread_mutex_lock(&g_vk_lock);
    if (g_icd_gipa) {
        fn = (PFN_vkEnumerateDeviceExtensionProperties)g_icd_gipa(g_last_inst, "vkEnumerateDeviceExtensionProperties");
    }
    pthread_mutex_unlock(&g_vk_lock);
    if (!fn) {
        if (count) *count = 0;
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    uint32_t orig_cap = props ? *count : 0u;
    uint32_t icd_cnt = 0;
    VkResult vr = fn(pd, layer, &icd_cnt, NULL);
    if (vr != VK_SUCCESS) return vr;
    if (!props) {
        *count = icd_cnt + 1u;
        return VK_SUCCESS;
    }
    uint32_t copy_n = orig_cap < icd_cnt ? orig_cap : icd_cnt;
    VkResult rr = fn(pd, layer, &copy_n, props);
    if (rr != VK_SUCCESS && rr != VK_INCOMPLETE) return rr;
    int has_anb = 0;
    for (uint32_t i = 0; i < copy_n; i++) {
        if (strcmp(props[i].extensionName, FLC_VK_ANB_EXT_NAME) == 0) {
            has_anb = 1;
            break;
        }
    }
    if (!has_anb && copy_n < orig_cap) {
        memset(&props[copy_n], 0, sizeof(props[copy_n]));
        strncpy(props[copy_n].extensionName, FLC_VK_ANB_EXT_NAME, VK_MAX_EXTENSION_NAME_SIZE - 1);
        props[copy_n].specVersion = 8u;
        copy_n++;
        *count = copy_n;
        return (icd_cnt + 1u <= orig_cap) ? VK_SUCCESS : VK_INCOMPLETE;
    }
    *count = copy_n;
    return has_anb ? rr : VK_INCOMPLETE;
}

static VkResult VKAPI_CALL shim_get_swapchain_gralloc_usage(VkDevice dev, VkFormat fmt,
                                                            VkImageUsageFlags usage, int *out_usage) {
    (void)dev; (void)fmt; (void)usage;
    if (!out_usage) return VK_ERROR_INITIALIZATION_FAILED;
    *out_usage = (int)(FLC_GRALLOC_USAGE_HW_TEXTURE | FLC_GRALLOC_USAGE_HW_RENDER |
                       FLC_GRALLOC_USAGE_SW_READ_OFTEN | FLC_GRALLOC_USAGE_SW_WRITE_OFTEN);
    return VK_SUCCESS;
}

static VkResult VKAPI_CALL shim_get_swapchain_gralloc_usage2(VkDevice dev, VkFormat fmt,
                                                             VkImageUsageFlags usage,
                                                             VkFlags sw_usage,
                                                             uint64_t *prod_usage, uint64_t *cons_usage) {
    (void)dev; (void)fmt; (void)usage; (void)sw_usage;
    uint64_t base = FLC_GRALLOC_USAGE_HW_TEXTURE | FLC_GRALLOC_USAGE_HW_RENDER |
                    FLC_GRALLOC_USAGE_SW_READ_OFTEN | FLC_GRALLOC_USAGE_SW_WRITE_OFTEN;
    if (prod_usage) *prod_usage = base;
    if (cons_usage) *cons_usage = base;
    return VK_SUCCESS;
}

static VkResult VKAPI_CALL shim_acquire_image_android(VkDevice dev, VkImage img, int native_fence_fd,
                                                      VkSemaphore sem, VkFence fence) {
    (void)img;
    if (native_fence_fd >= 0) close(native_fence_fd);
    if (sem == VK_NULL_HANDLE && fence == VK_NULL_HANDLE) return VK_SUCCESS;
    PFN_vkGetDeviceQueue get_q = NULL;
    PFN_vkQueueSubmit submit = NULL;
    uint32_t qf = 0;
    pthread_mutex_lock(&g_vk_lock);
    vk_dev_entry_t *de = find_dev_locked(dev);
    if (de) {
        get_q = de->icd_get_queue;
        submit = de->icd_queue_submit;
        qf = de->gfx_qf;
    }
    pthread_mutex_unlock(&g_vk_lock);
    if (!get_q || !submit) return VK_SUCCESS;
    VkQueue q = VK_NULL_HANDLE;
    get_q(dev, qf, 0, &q);
    if (q == VK_NULL_HANDLE) return VK_SUCCESS;
    VkSubmitInfo si;
    memset(&si, 0, sizeof(si));
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.signalSemaphoreCount = (sem != VK_NULL_HANDLE) ? 1u : 0u;
    si.pSignalSemaphores = (sem != VK_NULL_HANDLE) ? &sem : NULL;
    return submit(q, 1u, &si, fence);
}

static VkResult VKAPI_CALL shim_queue_release_image_android(VkQueue queue, uint32_t wait_cnt,
                                                            const VkSemaphore *wait_sems,
                                                            VkImage img, int *out_fence_fd) {
    (void)img;
    if (out_fence_fd) *out_fence_fd = -1;
    PFN_vkQueueSubmit submit = NULL;
    PFN_vkQueueWaitIdle wait_idle = NULL;
    pthread_mutex_lock(&g_vk_lock);
    for (uint32_t i = 0; i < FLC_VK_MAX_DEVS; i++) {
        if (g_devs[i].used) {
            submit = g_devs[i].icd_queue_submit;
            wait_idle = g_devs[i].icd_queue_wait_idle;
            break;
        }
    }
    pthread_mutex_unlock(&g_vk_lock);
    if (submit && wait_cnt > 0u && wait_sems) {
        VkPipelineStageFlags *stages = (VkPipelineStageFlags *)calloc(wait_cnt, sizeof(*stages));
        if (stages) {
            for (uint32_t i = 0; i < wait_cnt; i++) stages[i] = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
            VkSubmitInfo si;
            memset(&si, 0, sizeof(si));
            si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
            si.waitSemaphoreCount = wait_cnt;
            si.pWaitSemaphores = wait_sems;
            si.pWaitDstStageMask = stages;
            (void)submit(queue, 1u, &si, VK_NULL_HANDLE);
            free(stages);
        }
    }
    if (wait_idle) (void)wait_idle(queue);
    return VK_SUCCESS;
}

static VkResult VKAPI_CALL shim_create_image(VkDevice dev, const VkImageCreateInfo *ci,
                                             const VkAllocationCallbacks *alloc, VkImage *out_img) {
    PFN_vkCreateImage fn = NULL;
    pthread_mutex_lock(&g_vk_lock);
    vk_dev_entry_t *de = find_dev_locked(dev);
    if (de) fn = de->icd_create_image;
    pthread_mutex_unlock(&g_vk_lock);
    if (!fn || !ci) return VK_ERROR_INITIALIZATION_FAILED;

    /* 剥离 VK_STRUCTURE_TYPE_NATIVE_BUFFER_ANDROID 节点并记录关联 */
    const VkBaseInStructure *p = (const VkBaseInStructure *)ci->pNext;
    int has_anb = 0;
    const void *clean_next = NULL;
    while (p) {
        if ((int32_t)p->sType == FLC_VK_STYPE_NATIVE_BUFFER_ANDROID) {
            has_anb = 1;
        } else if (!clean_next) {
            clean_next = p;
        }
        p = p->pNext;
    }
    VkImageCreateInfo local_ci = *ci;
    if (has_anb) {
        local_ci.pNext = clean_next;
        local_ci.usage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    }
    VkResult vr = fn(dev, &local_ci, alloc, out_img);
    if (vr == VK_SUCCESS && has_anb && out_img && *out_img != VK_NULL_HANDLE) {
        uint64_t hh = g_fn_host_img ? g_fn_host_img(*out_img) : 0ull;
        pthread_mutex_lock(&g_vk_lock);
        for (uint32_t i = 0; i < FLC_VK_MAX_IMAGES; i++) {
            if (!g_imgs[i].used) {
                g_imgs[i].used = 1;
                g_imgs[i].dev = dev;
                g_imgs[i].img = *out_img;
                g_imgs[i].host_img_handle = hh;
                g_imgs[i].width = ci->extent.width;
                g_imgs[i].height = ci->extent.height;
                g_imgs[i].stride = ci->extent.width;
                g_imgs[i].format = (int32_t)ci->format;
                break;
            }
        }
        pthread_mutex_unlock(&g_vk_lock);
    }
    return vr;
}

static void VKAPI_CALL shim_destroy_image(VkDevice dev, VkImage img,
                                          const VkAllocationCallbacks *alloc) {
    PFN_vkDestroyImage fn = NULL;
    pthread_mutex_lock(&g_vk_lock);
    vk_dev_entry_t *de = find_dev_locked(dev);
    if (de) fn = de->icd_destroy_image;
    for (uint32_t i = 0; i < FLC_VK_MAX_IMAGES; i++) {
        if (g_imgs[i].used && g_imgs[i].dev == dev && g_imgs[i].img == img) {
            memset(&g_imgs[i], 0, sizeof(g_imgs[i]));
            break;
        }
    }
    pthread_mutex_unlock(&g_vk_lock);
    if (fn) fn(dev, img, alloc);
}

static PFN_vkVoidFunction VKAPI_CALL shim_get_device_proc_addr(VkDevice dev, const char *name) {
    if (!name) return NULL;
    if (strcmp(name, "vkCreateImage") == 0) return (PFN_vkVoidFunction)shim_create_image;
    if (strcmp(name, "vkDestroyImage") == 0) return (PFN_vkVoidFunction)shim_destroy_image;
    if (strcmp(name, "vkGetSwapchainGrallocUsageANDROID") == 0) return (PFN_vkVoidFunction)shim_get_swapchain_gralloc_usage;
    if (strcmp(name, "vkGetSwapchainGrallocUsage2ANDROID") == 0) return (PFN_vkVoidFunction)shim_get_swapchain_gralloc_usage2;
    if (strcmp(name, "vkAcquireImageANDROID") == 0) return (PFN_vkVoidFunction)shim_acquire_image_android;
    if (strcmp(name, "vkQueueSignalReleaseImageANDROID") == 0) return (PFN_vkVoidFunction)shim_queue_release_image_android;
    PFN_vkGetDeviceProcAddr gdpa = NULL;
    pthread_mutex_lock(&g_vk_lock);
    vk_dev_entry_t *de = find_dev_locked(dev);
    if (de) gdpa = de->icd_gdpa;
    pthread_mutex_unlock(&g_vk_lock);
    return gdpa ? gdpa(dev, name) : NULL;
}

static VkResult VKAPI_CALL shim_create_device(VkPhysicalDevice pd, const VkDeviceCreateInfo *ci,
                                              const VkAllocationCallbacks *alloc, VkDevice *out_dev) {
    PFN_vkCreateDevice fn = NULL;
    PFN_vkGetDeviceProcAddr gdpa = NULL;
    PFN_vkEnumerateDeviceExtensionProperties enum_ext = NULL;
    pthread_mutex_lock(&g_vk_lock);
    if (g_icd_gipa) {
        fn = (PFN_vkCreateDevice)g_icd_gipa(g_last_inst, "vkCreateDevice");
        gdpa = (PFN_vkGetDeviceProcAddr)g_icd_gipa(g_last_inst, "vkGetDeviceProcAddr");
        enum_ext = (PFN_vkEnumerateDeviceExtensionProperties)g_icd_gipa(g_last_inst, "vkEnumerateDeviceExtensionProperties");
    }
    pthread_mutex_unlock(&g_vk_lock);
    if (!fn || !ci || !out_dev) return VK_ERROR_INITIALIZATION_FAILED;

    /* 仅保留底层 ICD 支持的扩展，过滤 VK_ANDROID_native_buffer 等垫片扩展 */
    VkExtensionProperties *avail = NULL;
    uint32_t navail = 0;
    if (enum_ext && enum_ext(pd, NULL, &navail, NULL) == VK_SUCCESS && navail > 0u) {
        avail = (VkExtensionProperties *)calloc(navail, sizeof(*avail));
        if (avail) (void)enum_ext(pd, NULL, &navail, avail);
    }

    const char **filtered = NULL;
    uint32_t nfilt = 0;
    if (ci->enabledExtensionCount > 0u && ci->ppEnabledExtensionNames) {
        filtered = (const char **)calloc(ci->enabledExtensionCount, sizeof(*filtered));
        if (filtered) {
            for (uint32_t i = 0; i < ci->enabledExtensionCount; i++) {
                const char *en = ci->ppEnabledExtensionNames[i];
                if (!en) continue;
                if (strcmp(en, FLC_VK_ANB_EXT_NAME) == 0) continue;
                int keep = 1;
                if (avail && strncmp(en, "VK_ANDROID_", 11) == 0) {
                    keep = 0;
                    for (uint32_t j = 0; j < navail; j++) {
                        if (strcmp(avail[j].extensionName, en) == 0) { keep = 1; break; }
                    }
                }
                if (keep) filtered[nfilt++] = en;
            }
        }
    }
    free(avail);

    VkDeviceCreateInfo local_ci = *ci;
    local_ci.enabledExtensionCount = nfilt;
    local_ci.ppEnabledExtensionNames = filtered;
    uint32_t qf = 0;
    if (ci->queueCreateInfoCount > 0u && ci->pQueueCreateInfos) {
        qf = ci->pQueueCreateInfos[0].queueFamilyIndex;
        pthread_mutex_lock(&g_vk_lock);
        g_last_gfx_qf = qf;
        pthread_mutex_unlock(&g_vk_lock);
    }

    VkResult vr = fn(pd, &local_ci, alloc, out_dev);
    free(filtered);
    if (vr == VK_SUCCESS && *out_dev != VK_NULL_HANDLE && gdpa) {
        pthread_mutex_lock(&g_vk_lock);
        for (uint32_t i = 0; i < FLC_VK_MAX_DEVS; i++) {
            if (!g_devs[i].used) {
                g_devs[i].used = 1;
                g_devs[i].dev = *out_dev;
                g_devs[i].inst = g_last_inst;
                g_devs[i].icd_gdpa = gdpa;
                g_devs[i].icd_create_image = (PFN_vkCreateImage)gdpa(*out_dev, "vkCreateImage");
                g_devs[i].icd_destroy_image = (PFN_vkDestroyImage)gdpa(*out_dev, "vkDestroyImage");
                g_devs[i].icd_queue_submit = (PFN_vkQueueSubmit)gdpa(*out_dev, "vkQueueSubmit");
                g_devs[i].icd_queue_wait_idle = (PFN_vkQueueWaitIdle)gdpa(*out_dev, "vkQueueWaitIdle");
                g_devs[i].icd_get_queue = (PFN_vkGetDeviceQueue)gdpa(*out_dev, "vkGetDeviceQueue");
                g_devs[i].gfx_qf = qf;
                break;
            }
        }
        pthread_mutex_unlock(&g_vk_lock);
    }
    return vr;
}

static PFN_vkVoidFunction VKAPI_CALL shim_get_instance_proc_addr(VkInstance inst, const char *name) {
    if (!name) return NULL;
    if (strcmp(name, "vkEnumerateDeviceExtensionProperties") == 0) {
        return (PFN_vkVoidFunction)shim_enum_dev_exts_inst;
    }
    if (strcmp(name, "vkCreateDevice") == 0) return (PFN_vkVoidFunction)shim_create_device;
    if (strcmp(name, "vkGetDeviceProcAddr") == 0) return (PFN_vkVoidFunction)shim_get_device_proc_addr;
    if (strcmp(name, "vkCreateImage") == 0) return (PFN_vkVoidFunction)shim_create_image;
    if (strcmp(name, "vkDestroyImage") == 0) return (PFN_vkVoidFunction)shim_destroy_image;
    if (strcmp(name, "vkGetSwapchainGrallocUsageANDROID") == 0) return (PFN_vkVoidFunction)shim_get_swapchain_gralloc_usage;
    if (strcmp(name, "vkGetSwapchainGrallocUsage2ANDROID") == 0) return (PFN_vkVoidFunction)shim_get_swapchain_gralloc_usage2;
    if (strcmp(name, "vkAcquireImageANDROID") == 0) return (PFN_vkVoidFunction)shim_acquire_image_android;
    if (strcmp(name, "vkQueueSignalReleaseImageANDROID") == 0) return (PFN_vkVoidFunction)shim_queue_release_image_android;

    pthread_mutex_lock(&g_vk_lock);
    if (!g_icd_gipa) (void)ensure_icd_locked();
    pfn_icd_gipa_t gipa = g_icd_gipa;
    pthread_mutex_unlock(&g_vk_lock);
    return gipa ? gipa(inst, name) : NULL;
}

static int hwvk_enum_inst_exts(const char *layer, uint32_t *count, void *props) {
    pthread_mutex_lock(&g_vk_lock);
    int er = ensure_icd_locked();
    pfn_icd_gipa_t gipa = g_icd_gipa;
    pthread_mutex_unlock(&g_vk_lock);
    if (er != 0 || !gipa) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkEnumerateInstanceExtensionProperties fn =
        (PFN_vkEnumerateInstanceExtensionProperties)gipa(VK_NULL_HANDLE, "vkEnumerateInstanceExtensionProperties");
    if (!fn) return VK_ERROR_INITIALIZATION_FAILED;
    return (int)fn(layer, count, (VkExtensionProperties *)props);
}

static int hwvk_create_instance(const void *create_info, const void *allocator, void **out_inst) {
    pthread_mutex_lock(&g_vk_lock);
    int er = ensure_icd_locked();
    pfn_icd_gipa_t gipa = g_icd_gipa;
    pthread_mutex_unlock(&g_vk_lock);
    if (er != 0 || !gipa || !create_info || !out_inst) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkCreateInstance fn = (PFN_vkCreateInstance)gipa(VK_NULL_HANDLE, "vkCreateInstance");
    if (!fn) return VK_ERROR_INITIALIZATION_FAILED;

    const VkInstanceCreateInfo *ici = (const VkInstanceCreateInfo *)create_info;
    VkInstanceCreateInfo local_ci = *ici;
    const char **filtered = NULL;
    uint32_t nfilt = 0;
    if (ici->enabledExtensionCount > 0u && ici->ppEnabledExtensionNames) {
        filtered = (const char **)calloc(ici->enabledExtensionCount, sizeof(*filtered));
        if (filtered) {
            for (uint32_t i = 0; i < ici->enabledExtensionCount; i++) {
                const char *en = ici->ppEnabledExtensionNames[i];
                if (!en || strncmp(en, "VK_ANDROID_", 11) == 0) continue;
                filtered[nfilt++] = en;
            }
            local_ci.enabledExtensionCount = nfilt;
            local_ci.ppEnabledExtensionNames = filtered;
        }
    }
    VkInstance inst = VK_NULL_HANDLE;
    VkResult vr = fn(&local_ci, (const VkAllocationCallbacks *)allocator, &inst);
    free(filtered);
    if (vr == VK_SUCCESS) {
        pthread_mutex_lock(&g_vk_lock);
        g_last_inst = inst;
        pthread_mutex_unlock(&g_vk_lock);
        *out_inst = (void *)inst;
    }
    return (int)vr;
}

static void *hwvk_get_inst_proc(void *inst, const char *name) {
    return (void *)shim_get_instance_proc_addr((VkInstance)inst, name);
}

static int hwvk_close(flc_hw_device_t *dev) {
    free(dev);
    return 0;
}

static int hwvk_open(const flc_hw_module_t *mod, const char *id, flc_hw_device_t **out_dev) {
    if (!id || strcmp(id, FLC_HWVULKAN_DEVICE_0) != 0 || !out_dev) return -EINVAL;
    flc_hwvulkan_device_t *dev = (flc_hwvulkan_device_t *)calloc(1, sizeof(*dev));
    if (!dev) return -ENOMEM;
    dev->common.tag = FLC_HW_DEVICE_TAG;
    dev->common.version = FLC_HWVULKAN_DEVICE_API_VERSION_0_1;
    dev->common.module = (flc_hw_module_t *)mod;
    dev->common.close = hwvk_close;
    dev->EnumerateInstanceExtensionProperties = hwvk_enum_inst_exts;
    dev->CreateInstance = hwvk_create_instance;
    dev->GetInstanceProcAddr = hwvk_get_inst_proc;
    *out_dev = &dev->common;
    return 0;
}

static flc_hw_module_methods_t g_hwvk_methods = {
    .open = hwvk_open,
};

__attribute__((visibility("default")))
flc_hwvulkan_module_t FLC_HAL_MODULE_INFO_SYM = {
    .common = {
        .tag = FLC_HW_MODULE_TAG,
        .module_api_version = FLC_HWVULKAN_MODULE_API_VERSION_0_1,
        .hal_api_version = 0u,
        .id = FLC_HWVULKAN_HARDWARE_MODULE_ID,
        .name = "Falcon Virtual Vulkan HAL",
        .author = "Falcon",
        .methods = &g_hwvk_methods,
        .dso = NULL,
        .reserved = {0},
    }
};
