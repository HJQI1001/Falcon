# Falcon: Guest 程序（NDK bionic 构建，部署到 rootfs 的 /data/local/tmp）
set(FLC_GUEST_PROGRAMS flc_guest_init flc_gfxdemo flc_testservice flc_bindertest flc_t_exec flc_t_syscall flc_t_vpid flc_soak flc_codecd flc_codectest flc_audiotest flc_sensortest flc_inputtest flc_overlay_test flc_ksu_test flc_resetprop flc_vmount flc_zygisk_harness flc_meta_test flc_sink_test flc_freeze_test flc_fusion_test flc_ime_test flc_bridge_test flc_proc_test flc_net_test flc_m60_test flc_allocatord flc_m61a_test)

foreach(p ${FLC_GUEST_PROGRAMS})
  if(p STREQUAL "flc_gfxdemo")
    add_executable(${p} ${p}.c flc_gfx_gles.c flc_gfx_vk.c)
  else()
    add_executable(${p} ${p}.c)
  endif()
  target_include_directories(${p} PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})
  target_link_options(${p} PRIVATE -pie)
endforeach()

# flc_gfxdemo 使用原子三缓冲接口（头文件内联）与 dlopen 加载 Vulkan ICD
target_link_libraries(flc_gfxdemo PRIVATE dl)
target_link_libraries(flc_testservice PRIVATE dl binder_ndk)
target_link_libraries(flc_bindertest PRIVATE dl binder_ndk)
target_link_libraries(flc_soak PRIVATE dl binder_ndk)
target_link_libraries(flc_codecd PRIVATE dl binder_ndk)
target_link_libraries(flc_codectest PRIVATE dl binder_ndk)
target_link_libraries(flc_audiotest PRIVATE m)
target_link_libraries(flc_zygisk_harness PRIVATE dl)
target_link_libraries(flc_meta_test PRIVATE flc_rom)
target_link_libraries(flc_allocatord PRIVATE dl binder_ndk)
target_link_libraries(flc_m61a_test PRIVATE dl binder_ndk)

# M6-1a: 虚拟 Gralloc5 Mapper 与 hwvulkan HAL 动态库（16KB 对齐、BTI/PAC）
add_library(mapper_falcon SHARED flc_mapper.c)
target_include_directories(mapper_falcon PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})

add_library(vulkan_falcon SHARED flc_vulkan_hal.c)
target_include_directories(vulkan_falcon PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(vulkan_falcon PRIVATE dl)

# M3-1c: 示例 Zygisk API v4 模块动态库（16KB 对齐、BTI/PAC）
add_library(flc_zygisk_sample SHARED flc_zygisk_sample.c)
target_include_directories(flc_zygisk_sample PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})

# 静态链接版本，用于 AC-02 静态 ELF 加载测试
# NDK r30 的 crtbegin_static.o 缺少 NT_GNU_PROPERTY_TYPE_0 BTI 标记，仅该静态测试目标关闭 bti-report；
# 其余 12 个目标全部强制 -Wl,-z,bti-report=error，且 flc_t_exec_static 源码仍以 -mbranch-protection=standard 编译。
add_executable(flc_t_exec_static flc_t_exec.c)
target_include_directories(flc_t_exec_static PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})
target_link_options(flc_t_exec_static PRIVATE -static -Wl,-z,bti-report=none)

# 复制到 assets 目录（由 Gradle 的 assets 目录引用；独立构建时输出到 guest-assets）
set(FLC_ASSET_DIR "${CMAKE_CURRENT_BINARY_DIR}/guest-assets")
