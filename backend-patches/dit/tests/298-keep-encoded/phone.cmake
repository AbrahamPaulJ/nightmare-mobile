# Adds story.cpp to the engine's own Android build: dit-engine.yml with
#   extra_target=story  cmake_args=-DCMAKE_PROJECT_INCLUDE=$GITHUB_WORKSPACE/nightmare/backend-patches/dit/tests/298-keep-encoded/phone.cmake
if(PROJECT_NAME STREQUAL "dit_engine")
    set(NM_STORY "${CMAKE_CURRENT_LIST_DIR}/story.cpp")
    function(nm_add_story)
        add_executable(story EXCLUDE_FROM_ALL "${NM_STORY}")
        target_include_directories(story PRIVATE "${SDCPP_DIR}/include")
        target_link_libraries(story PRIVATE stable-diffusion log)
    endfunction()
    cmake_language(DEFER DIRECTORY "${CMAKE_SOURCE_DIR}" CALL nm_add_story)
endif()
