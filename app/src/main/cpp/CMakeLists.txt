cmake_minimum_required(VERSION 3.22.1)
project(cosmos CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(cosmos SHARED
    jni_bridge.cpp
    canvas_view.cpp
    document.cpp
    stroke_mesh.cpp
    egl_core.cpp
    renderer.cpp
    gif_encoder.cpp)

target_include_directories(cosmos PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_link_libraries(cosmos
    android
    EGL
    GLESv3
    log)
