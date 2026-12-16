cmake_minimum_required(VERSION 3.22)

project("aurora_jni")

if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    set(RUST_TARGET "aarch64-linux-android")
elseif(CMAKE_ANDROID_ARCH_ABI STREQUAL "x86_64")
    set(RUST_TARGET "x86_64-linux-android")
else()
    message(FATAL_ERROR "Unsupported ABI for aurora_jni: ${CMAKE_ANDROID_ARCH_ABI}")
endif()

set(RUST_LIB_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../rust-jni/target/${RUST_TARGET}/release")
set(RUST_LIB_PATH "${RUST_LIB_DIR}/libaurora_jni.so")

add_library(aurora_bridge SHARED aurora_jni_bridge.cpp)

target_link_directories(aurora_bridge PRIVATE "${RUST_LIB_DIR}")

find_library(LOG_LIB log)
if(LOG_LIB)
    target_link_libraries(aurora_bridge aurora_jni ${LOG_LIB})
else()
    target_link_libraries(aurora_bridge aurora_jni)
endif()

add_custom_command(TARGET aurora_bridge POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_if_different
        "${RUST_LIB_PATH}"
        "$<TARGET_FILE_DIR:aurora_bridge>/libaurora_jni.so"
)
