# Falcon M2-3: 媒体与基础外设桥接库（:hw_bridge 进程）
add_library(falcon_hw SHARED hw_server.c codec.c audio.c sensor.c input.c hw_ime.c hw_bridge.c)
target_include_directories(falcon_hw PRIVATE ${FLC_INC} ${CMAKE_CURRENT_SOURCE_DIR}/../../falcon-core/common)
target_link_libraries(falcon_hw PRIVATE flc_common android mediandk aaudio log)
