cmake_minimum_required(VERSION 3.22)
project(littlebit_image LANGUAGES C CXX)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_C_VISIBILITY_PRESET hidden)

# MNN 3.6.2 is built in-tree as a static core + OpenCL backend. The pinned
# submodule is the only third-party image dependency; llama.cpp/ggml remain the
# LLM stack and share no native state.
set(MNN_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party/MNN")

foreach(option
    MNN_BUILD_SHARED_LIBS
    MNN_BUILD_TOOLS
    MNN_BUILD_QUANTOOLS
    MNN_BUILD_CONVERTER
    MNN_BUILD_PROTOBUFFER
    MNN_BUILD_DEMO
    MNN_BUILD_TEST
    MNN_BUILD_BENCHMARK
    MNN_BUILD_LLM
    MNN_BUILD_DIFFUSION
    MNN_BUILD_OPENCV
    MNN_OPENMP
    MNN_SEP_BUILD)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()

set(MNN_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(MNN_OPENCL ON CACHE BOOL "" FORCE)
set(MNN_USE_SYSTEM_LIB OFF CACHE BOOL "" FORCE)
set(MNN_ARM82 ON CACHE BOOL "" FORCE)
set(MNN_SUPPORT_TRANSFORMER_FUSE ON CACHE BOOL "" FORCE)
set(MNN_LOW_MEMORY ON CACHE BOOL "" FORCE)
set(MNN_USE_LOGCAT ON CACHE BOOL "" FORCE)
set(MNN_USE_THREAD_POOL ON CACHE BOOL "" FORCE)

if(NOT EXISTS "${MNN_ROOT}/CMakeLists.txt")
    message(FATAL_ERROR "MNN submodule missing at ${MNN_ROOT}. Run `git submodule update --init --depth 1 third_party/MNN`.")
endif()

# MNN 3.6.2 resolves its own sources through CMAKE_CURRENT_LIST_DIR, so it is
# safe to build it as a subdirectory of this project.
add_subdirectory("${MNN_ROOT}" mnn EXCLUDE_FROM_ALL)

# MNN 3.6.2 ships the transformer-fused GroupNorm and SplitGeLU executions only
# for OpenCL/CUDA. The `-opencl` SD 1.5 bundle contains those ops, so a CPU
# retry needs CPU executions. The source lives here (not in third_party/) and
# is compiled into the pinned MNN static target; upstream semantics are ported
# from source/backend/opencl/execution/cl/{groupnorm_buf,splitgelu_buf}.cl.
target_sources(MNN PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/mnn_cpu_sd_ops.cpp")

add_library(sd_jni SHARED
    sd_jni.cpp
    mnn_engine.cpp
    mnn_cpu_sd_ops.h
    mnn_diagnostics.cpp
    mnn_tokenizer.cpp)
target_compile_features(sd_jni PRIVATE cxx_std_17)
target_include_directories(sd_jni PRIVATE
    "${MNN_ROOT}/include"
    "${MNN_ROOT}/3rd_party/OpenCLHeaders")
target_link_libraries(sd_jni PRIVATE MNN android log)
# Android 15+ runs on 16 KiB-page devices; every shipped arm64 library must
# carry 16 KiB ELF LOAD alignment even when the NDK default changes.
target_link_options(sd_jni PRIVATE
    "-Wl,--wrap=__android_log_print"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
    "-Wl,--exclude-libs,ALL"
    "-Wl,-Bsymbolic"
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
