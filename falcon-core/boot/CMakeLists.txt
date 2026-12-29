# Falcon: libfalcon_init.so —— 监督进程（可执行文件，命名为 lib*.so）
add_executable(falcon_init init_main.c probe.c rlimit.c ctl_server.c props.c logsink.c diag.c rootfs_gate.c backend.c lifecycle.c fusion.c)
target_include_directories(falcon_init PRIVATE ${FLC_INC})
target_link_libraries(falcon_init PRIVATE flc_common)
target_link_options(falcon_init PRIVATE -pie)
flc_exe_as_lib(falcon_init)
