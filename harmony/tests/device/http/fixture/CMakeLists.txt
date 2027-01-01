cmake_minimum_required(VERSION 3.16)
project(dzhz_http_fixture LANGUAGES CXX)
add_library(http_fixture SHARED bridge.cpp)
target_compile_features(http_fixture PRIVATE cxx_std_17)
target_link_libraries(http_fixture PRIVATE libace_napi.z.so
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../libs/arm64-v8a/libbench_curl.so" libc++_shared.so)
