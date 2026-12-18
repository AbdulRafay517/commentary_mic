cmake_minimum_required(VERSION 3.22.1)
project(commentarymic LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(commentarymic SHARED jni_bridge.cpp AudioEngine.cpp)
target_link_libraries(commentarymic oboe::oboe log android)
