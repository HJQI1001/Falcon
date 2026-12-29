# Falcon: libfalcon_binderd.so —— 用户态 binderd（可执行文件，命名为 lib*.so）
add_executable(falcon_binderd main.c proc.c node.c txn.c death.c freeze.c stats.c)
target_include_directories(falcon_binderd PRIVATE ${FLC_INC})
target_link_libraries(falcon_binderd PRIVATE flc_common)
target_link_options(falcon_binderd PRIVATE -pie)
flc_exe_as_lib(falcon_binderd)
