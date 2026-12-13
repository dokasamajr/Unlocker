cmake_minimum_required(VERSION 3.22.1)

project(unlocker_byedpi C)

file(GLOB BYEDPI_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/byedpi/*.c")
list(REMOVE_ITEM BYEDPI_SOURCES "${CMAKE_CURRENT_SOURCE_DIR}/byedpi/win_service.c")

set_source_files_properties(
    "${CMAKE_CURRENT_SOURCE_DIR}/byedpi/main.c"
    PROPERTIES COMPILE_DEFINITIONS "main=byedpi_cli_main"
)

add_library(byedpi SHARED ${BYEDPI_SOURCES} native-dpi.c)

target_include_directories(byedpi PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/byedpi")

target_compile_options(byedpi PRIVATE -std=gnu99 -O2 -D_GNU_SOURCE)
target_compile_definitions(byedpi PRIVATE ANDROID_APP)
target_link_options(byedpi PRIVATE "-Wl,-z,max-page-size=16384")

target_link_libraries(byedpi PRIVATE android log)
