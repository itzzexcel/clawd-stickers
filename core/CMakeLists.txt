cmake_minimum_required(VERSION 3.22)
if(POLICY CMP0135)
    cmake_policy(SET CMP0135 NEW)
endif()
project(clawd_core LANGUAGES C CXX)

option(CLAWD_BUILD_TESTS "Build native CTest unit tests for clawd-core" ON)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(FetchContent)

# --- Google libwebp (only libwebp + libwebpmux for WebPAnimEncoder) ---
set(WEBP_BUILD_ANIM_UTILS OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_CWEBP OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_DWEBP OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_GIF2WEBP OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_IMG2WEBP OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_VWEBP OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_WEBPINFO OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_WEBPMUX OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_EXTRAS OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_LIBWEBPMUX ON CACHE BOOL "" FORCE)
set(WEBP_BUILD_WEBP_JS OFF CACHE BOOL "" FORCE)
set(WEBP_BUILD_FUZZTEST OFF CACHE BOOL "" FORCE)
set(WEBP_ENABLE_SIMD ON CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    libwebp
    URL https://github.com/webmproject/libwebp/archive/refs/tags/v1.5.0.tar.gz
)
FetchContent_MakeAvailable(libwebp)

# --- zlib (system z on Android/Apple, FetchContent fallback on host Windows) ---
set(CLAWD_ZLIB_TARGET "")
if(ANDROID OR APPLE)
    find_library(SYS_ZLIB z REQUIRED)
    set(CLAWD_ZLIB_TARGET ${SYS_ZLIB})
else()
    find_package(ZLIB QUIET)
    if(ZLIB_FOUND)
        set(CLAWD_ZLIB_TARGET ZLIB::ZLIB)
    else()
        set(ZLIB_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
        set(ZLIB_BUILD_SHARED OFF CACHE BOOL "" FORCE)
        set(SKIP_INSTALL_ALL ON CACHE BOOL "" FORCE)
        FetchContent_Declare(
            zlib_fc
            URL https://github.com/madler/zlib/archive/refs/tags/v1.3.1.tar.gz
        )
        FetchContent_MakeAvailable(zlib_fc)
        set(CLAWD_ZLIB_TARGET zlibstatic)
    endif()
endif()

add_library(clawd_core STATIC
    src/gif_decoder.cpp
    src/webp_encoder.cpp
    src/tgs_encoder.cpp
    src/clawd_c_api.cpp
)

target_include_directories(clawd_core
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
    PRIVATE
        ${libwebp_SOURCE_DIR}/src
)

if(DEFINED zlib_fc_SOURCE_DIR)
    target_include_directories(clawd_core PRIVATE ${zlib_fc_SOURCE_DIR} ${zlib_fc_BINARY_DIR})
endif()

target_link_libraries(clawd_core
    PUBLIC
        webp
        libwebpmux
        ${CLAWD_ZLIB_TARGET}
)

if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|GNU")
    target_compile_options(clawd_core PRIVATE -O2 -Wall -Wextra)
endif()

if(CLAWD_BUILD_TESTS)
    enable_testing()
    add_executable(clawd_core_tests tests/core_tests.cpp)
    target_link_libraries(clawd_core_tests PRIVATE clawd_core ${CLAWD_ZLIB_TARGET})
    if(DEFINED zlib_fc_SOURCE_DIR)
        target_include_directories(clawd_core_tests PRIVATE ${zlib_fc_SOURCE_DIR} ${zlib_fc_BINARY_DIR})
    endif()
    add_test(NAME clawd_core_tests COMMAND clawd_core_tests)
endif()
