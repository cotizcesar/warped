cmake_minimum_required(VERSION 3.22.1)

project("warped_llama" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 16 KB ELF page alignment for all shared libraries (Android 15+ Play Store requirement)
# plus dead-code elimination to keep native .so and AAB size lean for Play Store.
add_compile_options(-ffunction-sections -fdata-sections)
add_link_options("-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")

# Stable Diffusion GGUF checkpoints contain tensor names > 64 chars; define
# GGML_MAX_NAME=160 globally before adding llama.cpp/ggml so all shared libs
# (ggml, llama, stable-diffusion) agree on the exact ggml_tensor struct ABI.
add_compile_definitions(GGML_MAX_NAME=160)

# Disable unused llama.cpp targets for fast builds & minimal APK size
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)

if(DEFINED ANDROID_ABI)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
        set(GGML_CPU_ARM_ARCH "" CACHE STRING "" FORCE)
        set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_SYSTEM_ARCH "x86" CACHE STRING "" FORCE)
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
    endif()
endif()

set(LOCAL_LLAMA_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp")
if(EXISTS "${LOCAL_LLAMA_SRC}/CMakeLists.txt")
    set(LLAMA_SRC "${LOCAL_LLAMA_SRC}")
    add_subdirectory("${LLAMA_SRC}" build-llama)
else()
    include(FetchContent)
    FetchContent_Declare(
        llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG f6d944f6d5d3fd08e21414811d592a68d1f2c558
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_SRC "${llama_cpp_SOURCE_DIR}")
endif()

add_library(warped_llama SHARED
    warped_llama_jni.cpp
)

target_include_directories(warped_llama PRIVATE
    "${LLAMA_SRC}"
    "${LLAMA_SRC}/common"
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
    "${LLAMA_SRC}/ggml/src"
)

target_link_libraries(warped_llama PRIVATE
    llama
    llama-common
    android
    log
)

# ---------------------------------------------------------------------------
# stable-diffusion.cpp (GGUF on-device image generation, sharing llama.cpp's ggml)
# ---------------------------------------------------------------------------
set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(SD_WEBP OFF CACHE BOOL "" FORCE)
set(SD_WEBM OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_GGML_LIB ON CACHE BOOL "" FORCE)
set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)
set(SD_GGML_SOURCE_DIR "${LLAMA_SRC}/ggml" CACHE PATH "" FORCE)

set(LOCAL_SD_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/stable-diffusion.cpp")
if(EXISTS "${LOCAL_SD_SRC}/CMakeLists.txt")
    set(SD_SRC "${LOCAL_SD_SRC}")
    add_subdirectory("${SD_SRC}" build-sd)
else()
    include(FetchContent)
    FetchContent_Declare(
        stable_diffusion_cpp
        GIT_REPOSITORY https://github.com/leejet/stable-diffusion.cpp.git
        GIT_TAG b3319c02f7a7cd724fb17aa4463f03ce981aa886
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(stable_diffusion_cpp)
    set(SD_SRC "${stable_diffusion_cpp_SOURCE_DIR}")
endif()

add_library(warped_sd SHARED
    warped_sd_jni.cpp
)

target_include_directories(warped_sd PRIVATE
    "${SD_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
)

target_link_libraries(warped_sd PRIVATE
    stable-diffusion
    ggml
    android
    log
)
