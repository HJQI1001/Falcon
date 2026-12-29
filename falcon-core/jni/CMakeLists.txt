# Falcon: libfalcon_jni.so —— 宿主 App 进程内的 JNI 库
add_library(falcon_jni SHARED jni_ctl.c jni_gfx.c jni_input.c jni_ime.c)
target_include_directories(falcon_jni PRIVATE ${FLC_INC})
target_link_libraries(falcon_jni PRIVATE flc_common android EGL GLESv2)
