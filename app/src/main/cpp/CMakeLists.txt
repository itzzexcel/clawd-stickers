cmake_minimum_required(VERSION 3.22)
project(clawd_jni LANGUAGES C CXX)

set(CLAWD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../core ${CMAKE_CURRENT_BINARY_DIR}/clawd_core_build)

add_library(clawd_jni SHARED jni_bridge.cpp)

target_compile_features(clawd_jni PRIVATE cxx_std_20)
target_link_libraries(clawd_jni PRIVATE clawd_core log)
