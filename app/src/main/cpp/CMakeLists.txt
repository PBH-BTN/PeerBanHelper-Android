cmake_minimum_required(VERSION 3.22.1)
project("pbh_launcher" C)

add_library(pbh_launcher SHARED
    pbh_launcher.c
)

find_library(log-lib log)

target_link_libraries(pbh_launcher
    ${log-lib}
    dl
)
