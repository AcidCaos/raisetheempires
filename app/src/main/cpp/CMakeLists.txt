cmake_minimum_required(VERSION 3.22.1)
project(flashhost C CXX ASM)

if(NOT ANDROID_ABI STREQUAL "armeabi-v7a")
  message(FATAL_ERROR "FlashHost must be built for armeabi-v7a only (Flash Player is 32-bit ARM). Got ${ANDROID_ABI}.")
endif()

add_library(flashhost SHARED
  jni_bridge.cpp
  plugin_thread.cpp
  host.cpp
  npruntime.cpp
  anp.cpp
  anp_graphics.cpp
  elf_loader.cpp
  symbol_resolver.cpp
  compat_shims.cpp
  crash_handler.cpp
  flash_patches.cpp
  flash_tls.cpp
  flash_threads.cpp
  aeabi_div0.S
)

target_include_directories(flashhost PRIVATE
  ${CMAKE_CURRENT_SOURCE_DIR}
  ${CMAKE_CURRENT_SOURCE_DIR}/third_party/npapi
  ${CMAKE_CURRENT_SOURCE_DIR}/third_party/android_npapi
)

# npapi.h / npfunctions.h select the Android flavour (NP_Initialize takes a JNIEnv*).
target_compile_definitions(flashhost PRIVATE XP_UNIX=1 MOZ_WIDGET_ANDROID=1)
target_compile_options(flashhost PRIVATE -Wall -Wno-unused-parameter -Wno-unused-function)

target_link_libraries(flashhost PRIVATE android log EGL GLESv2 dl jnigraphics)
