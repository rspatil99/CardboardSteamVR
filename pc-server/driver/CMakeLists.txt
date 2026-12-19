cmake_minimum_required(VERSION 3.16)
project(driver_cardboardvr LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(OPENVR_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/openvr/headers" CACHE PATH "Path to OpenVR headers")

add_library(driver_cardboardvr SHARED driver_cardboardvr.cpp)
target_include_directories(driver_cardboardvr PRIVATE "${OPENVR_INCLUDE_DIR}")
if (WIN32)
    target_link_libraries(driver_cardboardvr PRIVATE ws2_32)
endif()
set_target_properties(driver_cardboardvr PROPERTIES PREFIX "")
