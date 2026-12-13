cmake_minimum_required(VERSION 3.18)
project(libstable_diffusion_core.so C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# The QAIRT SDK the backend compiles against: its QNN headers and SampleApp sources.
# `python3 fetch_qairt.py` puts exactly those (about 3 MB) in 3rdparty/qairt/<version>/;
# a full SDK install of the same version works too: pass -DQNN_SDK_ROOT=... (the environment's
# QNN_SDK_ROOT is NOT read: Qualcomm's envsetup points it at whatever SDK was set up last).
# The runtime libraries are not taken from here: the app downloads them at first run.
set(NM_QAIRT_VERSION 2.49.0.260730)
if(NOT QNN_SDK_ROOT)
    set(QNN_SDK_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/qairt/${NM_QAIRT_VERSION})
endif()
file(TO_CMAKE_PATH "${QNN_SDK_ROOT}" QNN_SDK_ROOT)
if(NOT EXISTS ${QNN_SDK_ROOT}/include/QNN/QnnTypes.h
   OR NOT EXISTS ${QNN_SDK_ROOT}/examples/QNN/SampleApp/SampleApp/src/QnnSampleApp.cpp)
    message(FATAL_ERROR
        "No QAIRT SDK at '${QNN_SDK_ROOT}'. Run `python3 fetch_qairt.py` in backend/ "
        "(it fetches the ${NM_QAIRT_VERSION} headers and SampleApp), or pass "
        "-DQNN_SDK_ROOT=<a QAIRT ${NM_QAIRT_VERSION} install>.")
endif()
message(STATUS "QAIRT SDK: ${QNN_SDK_ROOT}")

# Vendor sources, fetched at their pinned commits by fetch_deps.sh (deps.lock).
foreach(_dep MNN cpp-httplib json stb xtensor xtl xsimd xtensor-blas zstd tokenizers-cpp)
    if(NOT EXISTS ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/${_dep}/.nm-commit
       AND NOT EXISTS ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/${_dep}/.git)
        message(FATAL_ERROR "3rdparty/${_dep} is missing: run `bash fetch_deps.sh` in backend/.")
    endif()
endforeach()

# ccache when it is installed; the build does not need it.
find_program(CCACHE_PROGRAM ccache)
if(CCACHE_PROGRAM)
    set(CMAKE_C_COMPILER_LAUNCHER ${CCACHE_PROGRAM})
    set(CMAKE_CXX_COMPILER_LAUNCHER ${CCACHE_PROGRAM})
endif()

file(COPY ${QNN_SDK_ROOT}/examples/QNN/SampleApp/SampleApp/
    DESTINATION ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp)
# git apply is wrong for a fork, in two independent ways, and BOTH exit 0.
#   1. --directory=app/src/main/cpp/ encodes local-dream's layout; this tree is
#      backend-src/, so every path misses.
#   2. Even with the prefix removed, git apply refuses paths that are gitignored
#      -- which backend-src/ is, deliberately and permanently.
# Either way it prints "Skipped patch ..." and still returns 0, so the configure
# reports "Patch: 0" while QnnSampleApp.cpp stays unpatched. That surfaces much
# later as a compile error naming mmap, with nothing pointing back here.
# patch(1) cares about neither git nor the layout. --forward makes re-running
# harmless when file(COPY) above has not refreshed the pristine SDK copy.
# patch(1) is not on the Windows PATH -- it ships inside Git. Resolve it
# explicitly and REQUIRE it, so a missing tool stops the configure instead of
# quietly producing an unpatched tree.
find_program(PATCH_EXECUTABLE NAMES patch
    HINTS "$ENV{ProgramFiles}/Git/usr/bin" "$ENV{ProgramW6432}/Git/usr/bin"
    REQUIRED)
execute_process(COMMAND ${PATCH_EXECUTABLE} -p1 --forward -i ${CMAKE_CURRENT_SOURCE_DIR}/SampleApp.patch
    WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}
    RESULT_VARIABLE patch_result
    OUTPUT_VARIABLE patch_output
    ERROR_VARIABLE patch_error
)
message(STATUS "Patch: ${patch_result}")
message(STATUS "Patch: ${patch_output}")
message(STATUS "Patch: ${patch_error}")

# ⚠⚠ VERIFY BY CONTENT, NOT BY EXIT CODE. This step has now failed silently in
# three different ways -- git apply with the wrong --directory, git apply
# refusing a gitignored path, and patch(1) missing from PATH -- and every one of
# them still let the configure report success. The file(COPY) above restores the
# pristine SDK copy on every configure, so an unnoticed failure does not merely
# skip work: it REVERTS the previous run's patch, and the build then dies far
# away in QnnModel.hpp complaining that m_graphsInfo is private.
file(READ ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/QnnSampleApp.hpp _sampleapp_hpp)
string(FIND "${_sampleapp_hpp}" "//  private:" _sampleapp_patched)
if(_sampleapp_patched EQUAL -1)
    message(FATAL_ERROR
        "SampleApp.patch did NOT apply -- QnnSampleApp.hpp still has a live 'private:'.\n"
        "  patch tool  : ${PATCH_EXECUTABLE}\n"
        "  exit        : ${patch_result}\n"
        "  stdout      : ${patch_output}\n"
        "  stderr      : ${patch_error}\n"
        "Without it QnnModel.hpp cannot reach m_graphsInfo/m_graphsCount.")
endif()

# The QNN runtime libraries (libQnnHtp.so, the stubs and skels) are NOT copied out of the SDK any
# more: the app downloads QAIRT's runtime for the phone's own NPU at first run (QnnPack.kt).

# The HOST, not the target: WIN32 is false when cross-compiling to Android, so `if(WIN32)` chose
# linux-x86_64 on a Windows host too.
if(CMAKE_HOST_WIN32)
    set(PLATFORM_NAME "windows")
    set(HOST_TAG "windows-x86_64")
else()
    set(PLATFORM_NAME "linux")
    set(HOST_TAG "linux-x86_64")
endif()

set(OUTPUT_SUFFIX ${CMAKE_ANDROID_ARCH_ABI})
set(PLATFORM_LIBS log android dl m c GLESv2 EGL)
# tokenizers-cpp hands ANDROID_TOOLCHAIN_ROOT to cargo as CC/AR for the onig crate. The NDK's toolchain
# file already sets it; only fill it in when it is missing. (An unconditional set(... CACHE) dropped the
# toolchain's value on the FIRST configure under policy CMP0126 OLD, so a fresh Windows build handed
# cargo a linux-x86_64 clang; a second configure hid it.)
if(NOT ANDROID_TOOLCHAIN_ROOT)
    set(ANDROID_TOOLCHAIN_ROOT ${CMAKE_ANDROID_NDK}/toolchains/llvm/prebuilt/${HOST_TAG})
endif()
message(STATUS "NDK toolchain: ${ANDROID_TOOLCHAIN_ROOT}")

add_compile_options(
    -O3
    -Wall
    -fno-rtti
    -fPIC
    # -Werror
    -fvisibility=hidden
    # Reproducible builds (GitHub #166): __FILE__ in asserts and logs reads backend/src/..., not the folder
    # this tree was cloned into, so a Linux build from any folder gives CI's bytes. build.sh does the same for
    # the Rust half (RUSTFLAGS --remap-path-prefix). docs/BUILDING.md, "Which build is in the APK".
    -ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=backend
)

set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -Wno-error=for-loop-analysis")

# ZSTD
set(ZSTD_ROOT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/zstd)

set(ZSTD_BUILD_PROGRAMS OFF CACHE BOOL "Build zstd programs" FORCE)
set(ZSTD_BUILD_STATIC ON CACHE BOOL "Build static zstd library" FORCE)
set(ZSTD_MULTITHREAD_SUPPORT OFF CACHE BOOL "Enable multithreading support" FORCE)
set(ZSTD_BUILD_TESTS OFF CACHE BOOL "Build zstd tests" FORCE)

add_subdirectory(${ZSTD_ROOT_DIR}/build/cmake zstd EXCLUDE_FROM_ALL)

set(ZSTD_INCLUDE_DIR ${ZSTD_ROOT_DIR}/lib)

# MNN
set(MNN_ROOT_DIR 3rdparty/MNN)
set(MNN_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(MNN_LOW_MEMORY ON CACHE BOOL "" FORCE)
set(MNN_CPU_WEIGHT_DEQUANT_GEMM ON CACHE BOOL "" FORCE)
set(MNN_BUILD_FOR_ANDROID ON CACHE BOOL "" FORCE)
set(MNN_BUILD_FOR_ANDROID_COMMAND ON CACHE BOOL "" FORCE)
set(MNN_USE_LOGCAT OFF CACHE BOOL "" FORCE)
set(MNN_OPENCL ON CACHE BOOL "" FORCE)
set(MNN_SUPPORT_TRANSFORMER_FUSE ON CACHE BOOL "" FORCE)
add_subdirectory(3rdparty/MNN)

set(XTENSOR_USE_XSIMD ON)

set(PACKAGE_INCLUDES
    ${MNN_ROOT_DIR}/include
    ${QNN_SDK_ROOT}/include/QNN
    ${CMAKE_CURRENT_SOURCE_DIR}/include/
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/cpp-httplib
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/json/include/nlohmann
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/json/include
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/stb
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/xtensor/include
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/xtl/include
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/xsimd/include
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/xtensor-blas/include
    ${ZSTD_INCLUDE_DIR}

    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/CachingUtil
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/Log
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/PAL/include
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/Utils
    ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src/WrapperUtils
)

# tokenizers-cpp
set(TOKENZIER_CPP_PATH ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/tokenizers-cpp)

if(NOT DEFINED CMAKE_ANDROID_ARCH_ABI)
    set(CMAKE_ANDROID_ARCH_ABI "arm64-v8a" CACHE STRING "Android ABI" FORCE)
endif()
if(NOT DEFINED ANDROID_ABI)
    set(ANDROID_ABI ${CMAKE_ANDROID_ARCH_ABI} CACHE STRING "Android ABI" FORCE)
endif()

add_subdirectory(${TOKENZIER_CPP_PATH} tokenizers EXCLUDE_FROM_ALL)

# set(SRC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/src)
set(SRC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/3rdparty/SampleApp/src)
message(STATUS "SRC_DIR: ${SRC_DIR}")
set(SRC_DIR_LOG ${SRC_DIR}/Log)
set(SRC_DIR_PAL_LINUX ${SRC_DIR}/PAL/src/linux)
set(SRC_DIR_PAL_COMMON ${SRC_DIR}/PAL/src/common)
set(SRC_DIR_UTILS ${SRC_DIR}/Utils)
set(SRC_DIR_WRAPPER_UTILS ${SRC_DIR}/WrapperUtils)

# collect source files
file(GLOB SOURCES
    "${CMAKE_CURRENT_SOURCE_DIR}/src/main.cpp"
    # "${CMAKE_CURRENT_SOURCE_DIR}/src/*.cpp"
    "${SRC_DIR}/QnnSampleApp.cpp"
    "${SRC_DIR_LOG}/*.cpp"
    "${SRC_DIR_PAL_LINUX}/*.cpp"
    "${SRC_DIR_PAL_COMMON}/*.cpp"
    "${SRC_DIR_UTILS}/*.cpp"
    "${SRC_DIR_WRAPPER_UTILS}/*.cpp"
)

if(QNN_DEBUG_ENABLE)
    add_compile_options(-O0 -g)
    add_definitions(-DQNN_API=)
else()
    add_definitions(-DQNN_API=__attribute__\(\(visibility\(\"default\"\)\)\))
endif()

# executable
add_executable(${PROJECT_NAME} ${SOURCES})
if(NOT QNN_DEBUG_ENABLE)
    target_link_options(${PROJECT_NAME} PRIVATE "-Wl,-s")
endif()
# 16 KB page alignment. NDK 27 still emits 4 KB-aligned LOAD segments; a device
# booted with 16 KB pages then refuses to map this binary at all, so the app
# installs and every generation fails with the exec never getting off the
# ground. NDK 28+ defaults to this and the flag becomes a no-op.
target_link_options(${PROJECT_NAME} PRIVATE "-Wl,-z,max-page-size=16384")
target_include_directories(${PROJECT_NAME} PRIVATE ${PACKAGE_INCLUDES})

set_target_properties(${PROJECT_NAME}
    PROPERTIES
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/bin/${OUTPUT_SUFFIX}"
)

target_compile_definitions(${PROJECT_NAME}
    PRIVATE
    XTENSOR_USE_XSIMD
)

# link
target_link_libraries(${PROJECT_NAME}
    PRIVATE
    ${PLATFORM_LIBS}
    MNN
    tokenizers_cpp
    libzstd
)
