cmake_minimum_required(VERSION 3.22.1)
project(wayncyper_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

if(EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Building real llama.cpp JNI engine from ${LLAMA_CPP_DIR}")
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

    add_subdirectory("${LLAMA_CPP_DIR}" llama_build EXCLUDE_FROM_ALL)

    add_library(wayncyper_llama SHARED llama_jni.cpp)
    target_compile_definitions(wayncyper_llama PRIVATE WAYNCYPER_HAS_LLAMA=1)
    target_include_directories(wayncyper_llama PRIVATE
        "${LLAMA_CPP_DIR}/include"
        "${LLAMA_CPP_DIR}/ggml/include"
    )
    target_link_libraries(wayncyper_llama PRIVATE llama ggml log android)
else()
    message(WARNING "llama.cpp source folder missing; building stub library. Clone ggml-org/llama.cpp or build on GitHub Actions for full AI 2 inference.")
    add_library(wayncyper_llama SHARED llama_jni.cpp)
    target_compile_definitions(wayncyper_llama PRIVATE WAYNCYPER_HAS_LLAMA=0)
    target_link_libraries(wayncyper_llama PRIVATE log android)
endif()
