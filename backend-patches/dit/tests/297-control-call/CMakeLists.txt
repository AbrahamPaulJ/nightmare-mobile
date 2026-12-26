# The engine's own call on the host's CPU: DitEngine.cpp with the tree under it, and call.cpp as the caller. -DLD=<local-dream's cpp folder> -DSD=<stable-diffusion.cpp>
cmake_minimum_required(VERSION 3.18)
project(call C CXX)
set(CMAKE_CXX_STANDARD 17)
add_subdirectory("${SD}" sdcpp EXCLUDE_FROM_ALL)
add_executable(call call.cpp "${LD}/dit/DitEngine.cpp")
target_include_directories(call PRIVATE "${LD}/include" "${SD}/include")
target_link_libraries(call PRIVATE stable-diffusion)
