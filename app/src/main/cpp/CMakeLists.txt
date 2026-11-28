cmake_minimum_required(VERSION 3.22.1)
project(prismwhisper C CXX)

# デバッグビルドでも最適化する(-O0 だと文字起こしが数十倍遅くなるため)
add_compile_options(-O3 -DNDEBUG)

# whisper.cpp をビルド時に取得(GitHub Actions / Android Studio のビルド時にダウンロード)
include(FetchContent)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_CURL OFF CACHE BOOL "" FORCE)
set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    whisper
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG        v1.9.3
    GIT_SHALLOW    TRUE
)
FetchContent_MakeAvailable(whisper)

add_library(prismwhisper SHARED whisper_jni.cpp)
target_link_libraries(prismwhisper PRIVATE whisper android log)
