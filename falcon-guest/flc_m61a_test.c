/* SPDX-License-Identifier: GPL-3.0-or-later
 * Falcon Phase 6 (M6-1a): Android 17 实机端到端图形基线验收工具（flc_m61a_test）。
 * 验证项：
 *   1) VINTF 声明：AServiceManager_isDeclared(IAllocator/default, IComposer/default, mapper/falcon)
 *   2) Gralloc5：AHardwareBuffer_allocate / describe / lock / write / Unix socket 跨进程传递 / verify
 *   3) Vulkan：libvulkan.so -> vkCreateInstance -> vkEnumeratePhysicalDevices -> deviceName
 *   4) EGL/GLES：ANGLE 64x64 RGBA8 pbuffer -> glClear(0.25, 0.50, 0.75, 1.0) -> glReadPixels 校验
 */
#define _GNU_SOURCE
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/hardware_buffer.h>
#include <dlfcn.h>
#include <errno.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

static int g_pass;
static int g_fail;

#define CHECK(cond, name, detail) do { \
    if (cond) { g_pass++; printf("flc_m61a_test: PASS %s %s\n", name, detail ? detail : ""); } \
    else { g_fail++; printf("flc_m61a_test: FAIL %s errno=%d %s\n", name, errno, detail ? detail : ""); } \
    fflush(stdout); \
} while (0)

typedef bool (*pfn_is_declared_t)(const char *);
typedef int (*pfn_ahb_alloc_t)(const AHardwareBuffer_Desc *, AHardwareBuffer **);
typedef void (*pfn_ahb_desc_t)(const AHardwareBuffer *, AHardwareBuffer_Desc *);
typedef int (*pfn_ahb_lock_t)(AHardwareBuffer *, uint64_t, int32_t, const ARect *, void **);
typedef int (*pfn_ahb_unlock_t)(AHardwareBuffer *, int32_t *);
typedef void (*pfn_ahb_rel_t)(AHardwareBuffer *);
typedef int (*pfn_ahb_send_t)(const AHardwareBuffer *, int);
typedef int (*pfn_ahb_recv_t)(int, AHardwareBuffer **);

static void test_vintf(void) {
    void *bn = dlopen("libbinder_ndk.so", RTLD_NOW);
    pfn_is_declared_t is_decl = bn ? (pfn_is_declared_t)dlsym(bn, "AServiceManager_isDeclared") : NULL;
    if (!is_decl) {
        CHECK(0, "vintf_dlopen", "missing AServiceManager_isDeclared");
        return;
    }
    bool has_alloc = is_decl("android.hardware.graphics.allocator.IAllocator/default");
    bool has_comp = is_decl("android.hardware.graphics.composer3.IComposer/default");
    bool has_mapper = is_decl("mapper/falcon");
    CHECK(has_alloc, "vintf_iallocator_declared", has_alloc ? "true" : "false");
    CHECK(has_comp, "vintf_icomposer_declared", has_comp ? "true" : "false");
    CHECK(has_mapper, "vintf_mapper_declared", has_mapper ? "true" : "false");
}

static void test_ahardwarebuffer(void) {
    void *nw = dlopen("libnativewindow.so", RTLD_NOW);
    if (!nw) {
        CHECK(0, "ahb_dlopen", dlerror());
        return;
    }
    pfn_ahb_alloc_t fn_alloc = (pfn_ahb_alloc_t)dlsym(nw, "AHardwareBuffer_allocate");
    pfn_ahb_desc_t fn_desc = (pfn_ahb_desc_t)dlsym(nw, "AHardwareBuffer_describe");
    pfn_ahb_lock_t fn_lock = (pfn_ahb_lock_t)dlsym(nw, "AHardwareBuffer_lock");
    pfn_ahb_unlock_t fn_unlock = (pfn_ahb_unlock_t)dlsym(nw, "AHardwareBuffer_unlock");
    pfn_ahb_rel_t fn_rel = (pfn_ahb_rel_t)dlsym(nw, "AHardwareBuffer_release");
    pfn_ahb_send_t fn_send = (pfn_ahb_send_t)dlsym(nw, "AHardwareBuffer_sendHandleToUnixSocket");
    pfn_ahb_recv_t fn_recv = (pfn_ahb_recv_t)dlsym(nw, "AHardwareBuffer_recvHandleFromUnixSocket");
    if (!fn_alloc || !fn_desc || !fn_lock || !fn_unlock || !fn_rel || !fn_send || !fn_recv) {
        CHECK(0, "ahb_symbols", "missing AHardwareBuffer symbols");
        return;
    }

    AHardwareBuffer_Desc desc;
    memset(&desc, 0, sizeof(desc));
    desc.width = 1080u;
    desc.height = 1920u;
    desc.layers = 1u;
    desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    desc.usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN |
                 AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                 AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;

    AHardwareBuffer *buf = NULL;
    int rc = fn_alloc(&desc, &buf);
    char detail[160];
    snprintf(detail, sizeof(detail), "rc=%d buf=%p", rc, (void *)buf);
    CHECK(rc == 0 && buf != NULL, "ahb_allocate_1080x1920", detail);
    if (rc != 0 || !buf) return;

    AHardwareBuffer_Desc got;
    memset(&got, 0, sizeof(got));
    fn_desc(buf, &got);
    snprintf(detail, sizeof(detail), "w=%u h=%u stride=%u fmt=%u",
             got.width, got.height, got.stride, got.format);
    CHECK(got.width == 1080u && got.height == 1920u && got.stride >= 1080u &&
          got.format == AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
          "ahb_describe", detail);

    void *ptr = NULL;
    rc = fn_lock(buf, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &ptr);
    snprintf(detail, sizeof(detail), "rc=%d ptr=%p", rc, ptr);
    CHECK(rc == 0 && ptr != NULL, "ahb_lock_write", detail);
    if (rc == 0 && ptr) {
        uint32_t *px = (uint32_t *)ptr;
        for (uint32_t i = 0; i < 64u; i++) px[i] = 0xa55a0000u | i;
        px[(uint64_t)got.stride * 100u + 50u] = 0xdeadbeefu;
        int32_t fence = -1;
        int urc = fn_unlock(buf, &fence);
        if (fence >= 0) close(fence);
        snprintf(detail, sizeof(detail), "rc=%d", urc);
        CHECK(urc == 0, "ahb_unlock_write", detail);
    }

    int sv[2] = { -1, -1 };
    if (socketpair(AF_UNIX, SOCK_STREAM, 0, sv) != 0) {
        CHECK(0, "ahb_socketpair", "socketpair failed");
        fn_rel(buf);
        return;
    }

    pid_t pid = fork();
    if (pid == 0) {
        close(sv[0]);
        AHardwareBuffer *rbuf = NULL;
        int rrc = fn_recv(sv[1], &rbuf);
        close(sv[1]);
        if (rrc != 0 || !rbuf) {
            fprintf(stderr, "flc_m61a_test: child recv failed rc=%d\n", rrc);
            _exit(2);
        }
        AHardwareBuffer_Desc rd;
        memset(&rd, 0, sizeof(rd));
        fn_desc(rbuf, &rd);
        if (rd.width != 1080u || rd.height != 1920u || rd.stride < 1080u) _exit(3);
        void *rptr = NULL;
        if (fn_lock(rbuf, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, NULL, &rptr) != 0 || !rptr) _exit(4);
        const uint32_t *rpx = (const uint32_t *)rptr;
        int bad = 0;
        for (uint32_t i = 0; i < 64u; i++) {
            if (rpx[i] != (0xa55a0000u | i)) bad++;
        }
        if (rpx[(uint64_t)rd.stride * 100u + 50u] != 0xdeadbeefu) bad++;
        int32_t rf = -1;
        (void)fn_unlock(rbuf, &rf);
        if (rf >= 0) close(rf);
        fn_rel(rbuf);
        _exit(bad == 0 ? 0 : 5);
    }

    close(sv[1]);
    int src = fn_send(buf, sv[0]);
    close(sv[0]);
    int st = 0;
    (void)waitpid(pid, &st, 0);
    int child_rc = (WIFEXITED(st)) ? WEXITSTATUS(st) : -1;
    snprintf(detail, sizeof(detail), "send_rc=%d child_rc=%d", src, child_rc);
    CHECK(src == 0 && child_rc == 0, "ahb_ipc_roundtrip", detail);
    fn_rel(buf);
}

static void test_vulkan(void) {
    void *vk = dlopen("/system/lib64/libvulkan.so", RTLD_NOW);
    if (!vk) {
        CHECK(0, "vk_dlopen", dlerror());
        return;
    }
    PFN_vkCreateInstance p_ci = (PFN_vkCreateInstance)dlsym(vk, "vkCreateInstance");
    PFN_vkEnumeratePhysicalDevices p_epd = (PFN_vkEnumeratePhysicalDevices)dlsym(vk, "vkEnumeratePhysicalDevices");
    PFN_vkGetPhysicalDeviceProperties p_gpdp = (PFN_vkGetPhysicalDeviceProperties)dlsym(vk, "vkGetPhysicalDeviceProperties");
    PFN_vkDestroyInstance p_di = (PFN_vkDestroyInstance)dlsym(vk, "vkDestroyInstance");
    if (!p_ci || !p_epd || !p_gpdp || !p_di) {
        CHECK(0, "vk_symbols", "missing loader symbols");
        return;
    }

    VkApplicationInfo ai;
    memset(&ai, 0, sizeof(ai));
    ai.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    ai.pApplicationName = "flc_m61a_test";
    ai.apiVersion = VK_API_VERSION_1_1;

    VkInstanceCreateInfo ici;
    memset(&ici, 0, sizeof(ici));
    ici.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ici.pApplicationInfo = &ai;

    VkInstance inst = VK_NULL_HANDLE;
    VkResult vr = p_ci(&ici, NULL, &inst);
    char detail[320];
    snprintf(detail, sizeof(detail), "vr=%d inst=%p", vr, (void *)inst);
    CHECK(vr == VK_SUCCESS && inst != VK_NULL_HANDLE, "vk_create_instance", detail);
    if (vr != VK_SUCCESS || !inst) return;

    uint32_t cnt = 0;
    vr = p_epd(inst, &cnt, NULL);
    if (vr != VK_SUCCESS || cnt == 0u) {
        snprintf(detail, sizeof(detail), "vr=%d count=%u", vr, cnt);
        CHECK(0, "vk_enum_physical_devices", detail);
        p_di(inst, NULL);
        return;
    }
    VkPhysicalDevice pd = VK_NULL_HANDLE;
    uint32_t one = 1u;
    vr = p_epd(inst, &one, &pd);
    VkPhysicalDeviceProperties props;
    memset(&props, 0, sizeof(props));
    if (vr == VK_SUCCESS || vr == VK_INCOMPLETE) {
        p_gpdp(pd, &props);
    }
    snprintf(detail, sizeof(detail), "count=%u api=0x%x device=%s",
             cnt, props.apiVersion, props.deviceName);
    CHECK(cnt > 0u && props.deviceName[0] != '\0', "vk_enum_physical_devices", detail);
    p_di(inst, NULL);
}

static void test_egl_angle(void) {
    void *egl = dlopen("/system/lib64/libEGL.so", RTLD_NOW);
    void *gl = dlopen("/system/lib64/libGLESv2.so", RTLD_NOW);
    if (!egl || !gl) {
        CHECK(0, "egl_dlopen", dlerror());
        return;
    }
    EGLDisplay (*p_getDisplay)(EGLNativeDisplayType) = dlsym(egl, "eglGetDisplay");
    EGLBoolean (*p_init)(EGLDisplay, EGLint *, EGLint *) = dlsym(egl, "eglInitialize");
    EGLBoolean (*p_choose)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *) = dlsym(egl, "eglChooseConfig");
    EGLContext (*p_ctx)(EGLDisplay, EGLConfig, EGLContext, const EGLint *) = dlsym(egl, "eglCreateContext");
    EGLSurface (*p_pb)(EGLDisplay, EGLConfig, const EGLint *) = dlsym(egl, "eglCreatePbufferSurface");
    EGLBoolean (*p_mk)(EGLDisplay, EGLSurface, EGLSurface, EGLContext) = dlsym(egl, "eglMakeCurrent");
    EGLBoolean (*p_dctx)(EGLDisplay, EGLContext) = dlsym(egl, "eglDestroyContext");
    EGLBoolean (*p_dsurf)(EGLDisplay, EGLSurface) = dlsym(egl, "eglDestroySurface");
    EGLBoolean (*p_term)(EGLDisplay) = dlsym(egl, "eglTerminate");
    EGLint (*p_err)(void) = dlsym(egl, "eglGetError");
    const GLubyte *(*p_str)(GLenum) = dlsym(gl, "glGetString");
    void (*p_clearColor)(GLfloat, GLfloat, GLfloat, GLfloat) = dlsym(gl, "glClearColor");
    void (*p_clear)(GLbitfield) = dlsym(gl, "glClear");
    void (*p_read)(GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, void *) = dlsym(gl, "glReadPixels");
    if (!p_getDisplay || !p_init || !p_choose || !p_ctx || !p_pb || !p_mk || !p_str || !p_clearColor || !p_clear || !p_read) {
        CHECK(0, "egl_symbols", "missing EGL/GLES symbols");
        return;
    }

    EGLDisplay dpy = p_getDisplay(EGL_DEFAULT_DISPLAY);
    EGLint maj = 0, min = 0;
    char detail[256];
    if (dpy == EGL_NO_DISPLAY || !p_init(dpy, &maj, &min)) {
        snprintf(detail, sizeof(detail), "dpy=%p err=0x%x", dpy, p_err ? p_err() : 0);
        CHECK(0, "egl_init", detail);
        return;
    }

    const EGLint cfg_attr[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    EGLConfig cfg = NULL;
    EGLint ncfg = 0;
    if (!p_choose(dpy, cfg_attr, &cfg, 1, &ncfg) || ncfg < 1) {
        snprintf(detail, sizeof(detail), "ncfg=%d err=0x%x", ncfg, p_err ? p_err() : 0);
        CHECK(0, "egl_choose_config", detail);
        if (p_term) p_term(dpy);
        return;
    }

    const EGLint ctx_attr[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    EGLContext ctx = p_ctx(dpy, cfg, EGL_NO_CONTEXT, ctx_attr);
    const EGLint pb_attr[] = { EGL_WIDTH, 64, EGL_HEIGHT, 64, EGL_NONE };
    EGLSurface surf = p_pb(dpy, cfg, pb_attr);
    if (ctx == EGL_NO_CONTEXT || surf == EGL_NO_SURFACE || !p_mk(dpy, surf, surf, ctx)) {
        snprintf(detail, sizeof(detail), "ctx=%p surf=%p err=0x%x", ctx, surf, p_err ? p_err() : 0);
        CHECK(0, "egl_make_current", detail);
        if (p_dsurf && surf != EGL_NO_SURFACE) p_dsurf(dpy, surf);
        if (p_dctx && ctx != EGL_NO_CONTEXT) p_dctx(dpy, ctx);
        if (p_term) p_term(dpy);
        return;
    }

    const char *renderer = (const char *)p_str(GL_RENDERER);
    const char *version = (const char *)p_str(GL_VERSION);
    p_clearColor(0.25f, 0.50f, 0.75f, 1.0f);
    p_clear(GL_COLOR_BUFFER_BIT);
    uint8_t px[4] = { 0, 0, 0, 0 };
    p_read(32, 32, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);

    int ok = (abs((int)px[0] - 64) <= 2 &&
              abs((int)px[1] - 128) <= 2 &&
              abs((int)px[2] - 191) <= 2 &&
              abs((int)px[3] - 255) <= 2);
    snprintf(detail, sizeof(detail), "egl=%d.%d rgba=(%u,%u,%u,%u) renderer=%s version=%s",
             maj, min, px[0], px[1], px[2], px[3],
             renderer ? renderer : "null", version ? version : "null");
    CHECK(ok, "egl_pbuffer_clear_readpixels", detail);

    p_mk(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (p_dsurf) p_dsurf(dpy, surf);
    if (p_dctx) p_dctx(dpy, ctx);
    if (p_term) p_term(dpy);
}

int main(void) {
    setvbuf(stdout, NULL, _IONBF, 0);
    test_vintf();
    test_ahardwarebuffer();
    test_vulkan();
    test_egl_angle();
    printf("flc_m61a_test: summary pass=%d fail=%d result=%s\n",
           g_pass, g_fail, g_fail == 0 ? "PASS" : "FAIL");
    return g_fail == 0 ? 0 : 1;
}
