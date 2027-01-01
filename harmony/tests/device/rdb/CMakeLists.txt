cmake_minimum_required(VERSION 3.16)
project(rdb_probe LANGUAGES C)
add_library(rdb_probe SHARED native.c legacy.c init.c)
target_link_libraries(rdb_probe PRIVATE libace_napi.z.so libnative_rdb_ndk.z.so)
