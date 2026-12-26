cmake_minimum_required(VERSION 3.22.1)
project(refengine LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# CoolProp static library build flags
set(COOLPROP_STATIC_LIBRARY ON CACHE BOOL "" FORCE)
set(COOLPROP_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
set(COOLPROP_OBJECT_LIBRARY OFF CACHE BOOL "" FORCE)
set(COOLPROP_NO_TESTS ON CACHE BOOL "" FORCE)
set(COOLPROP_NO_MODULES ON CACHE BOOL "" FORCE)
set(COOLPROP_INSTALL OFF CACHE BOOL "" FORCE)
set(COOLPROP_FPIC ON CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/CoolProp ${CMAKE_CURRENT_BINARY_DIR}/coolprop_build)

add_library(refengine SHARED native_engine.cpp)

target_include_directories(refengine PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/CoolProp/include
    ${CMAKE_CURRENT_SOURCE_DIR}/CoolProp/src
    ${CMAKE_CURRENT_SOURCE_DIR}/CoolProp/externals/fmtlib/include
)

find_library(log-lib log)

if(TARGET CoolProp::Static)
    target_link_libraries(refengine PRIVATE CoolProp::Static ${log-lib})
else()
    target_link_libraries(refengine PRIVATE CoolProp ${log-lib})
endif()
