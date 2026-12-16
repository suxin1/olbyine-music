cmake_minimum_required(VERSION 3.22.1)
project(olbyineusb C CXX)
add_library(olbyineusb SHARED olbyine_usb.c)
find_library(log-lib log)
target_link_libraries(olbyineusb ${log-lib})

# 酷狗本地 API 服务的 JNI 桥接：dlopen libkugou_server.so（jniLibs 里的预编译产物），
# 不修改 Rust 源码，上游升级时直接替换 .so。
add_library(kugoubridge SHARED kugou_bridge.c)
target_link_libraries(kugoubridge ${log-lib} dl)

# 歌词样式的原生部分（隐喻的 Vulkan 后端，试验）
add_subdirectory(fx)
