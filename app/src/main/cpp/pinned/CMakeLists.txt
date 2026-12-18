cmake_minimum_required(VERSION 3.18)
project(c2pinned CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(c2pinned SHARED pinned_jni.cpp)
target_include_directories(c2pinned PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/..)
set_target_properties(c2pinned PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON)
target_link_options(c2pinned PRIVATE -Wl,-z,max-page-size=16384 -Wl,--build-id=none)
