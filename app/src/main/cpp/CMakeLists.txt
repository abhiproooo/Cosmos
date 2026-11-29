cmake_minimum_required(VERSION 3.22.1)
project(cosmos CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(cosmos SHARED native.cpp)

target_link_libraries(cosmos log)
