# story.cpp for the host's CPU: -DSD=<stable-diffusion.cpp>
cmake_minimum_required(VERSION 3.18)
project(story C CXX)
set(CMAKE_CXX_STANDARD 17)
add_subdirectory("${SD}" sdcpp EXCLUDE_FROM_ALL)
add_executable(story story.cpp)
target_include_directories(story PRIVATE "${SD}/include")
target_link_libraries(story PRIVATE stable-diffusion)
