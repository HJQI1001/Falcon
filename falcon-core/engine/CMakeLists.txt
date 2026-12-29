# Falcon: flc_engine 静态库（freestanding，链接进 libfalcon_ulx.so）
add_library(flc_engine STATIC
  libc_min.c seccomp_filter.c sigsys.c dispatch.c path.c procfs.c proc_sanitize.c selinuxfs.c
  cred.c vpid.c proc.c binder_client.c ashmem.c fdcloak.c overlay.c ksu_trap.c meta_hook.c net_filter.c)
target_include_directories(flc_engine PUBLIC ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(flc_engine PRIVATE -ffreestanding -fno-stack-protector -ffixed-x18 -mgeneral-regs-only -mno-outline-atomics)
