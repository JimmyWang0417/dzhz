cmake_minimum_required(VERSION 3.16)
project(asset_probe LANGUAGES C)
add_library(asset_probe SHARED probe.c)
target_link_libraries(asset_probe PRIVATE libace_napi.z.so libasset_ndk.z.so)
