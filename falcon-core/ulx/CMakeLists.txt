# Falcon: libfalcon_ulx.so —— 用户态 ELF 加载器（静态、freestanding、固定基址 EXEC）
add_executable(falcon_ulx tramp_bounds.S start.S enter.S ulx_main.c elf_map.c stack.c shebang.c)
target_include_directories(falcon_ulx PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(falcon_ulx PRIVATE -ffreestanding -fno-stack-protector -ffixed-x18 -mgeneral-regs-only -mno-outline-atomics)
add_library(flc_tramp_end STATIC tramp_end.S)
# 动态定位 NDK clang builtins 静态库，消除硬编码构建机绝对路径（F-6）
execute_process(
  COMMAND ${CMAKE_C_COMPILER} --target=aarch64-none-linux-android34 -print-libgcc-file-name
  OUTPUT_VARIABLE FLC_RT_BUILTINS
  OUTPUT_STRIP_TRAILING_WHITESPACE
  RESULT_VARIABLE FLC_RT_RC
)
if(NOT FLC_RT_RC EQUAL 0 OR NOT EXISTS "${FLC_RT_BUILTINS}")
  message(FATAL_ERROR "无法定位 libclang_rt.builtins：${CMAKE_C_COMPILER}")
endif()
target_link_libraries(falcon_ulx PRIVATE flc_engine flc_tramp_end "${FLC_RT_BUILTINS}")
target_link_options(falcon_ulx PRIVATE
  -static -nostdlib -Wl,--image-base=0x2000000000
  -Wl,--undefined=__stop_flc_tramp)
flc_exe_as_lib(falcon_ulx)
