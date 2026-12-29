# Falcon M2-2: GPU 探测与槽位渲染隔离库（:gpu_probe / :gpu_slot）
add_library(falcon_gpuprobe SHARED probe_jni.c)
target_include_directories(falcon_gpuprobe PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR}/../../falcon-core/common)
target_link_libraries(falcon_gpuprobe PRIVATE flc_common android EGL GLESv3 log dl)

add_library(falcon_gpuslot SHARED slot_jni.c slot_gles.c slot_ahb.c)
target_include_directories(falcon_gpuslot PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR}/../../falcon-core/common)
target_link_libraries(falcon_gpuslot PRIVATE flc_common android EGL GLESv3 log m dl)
