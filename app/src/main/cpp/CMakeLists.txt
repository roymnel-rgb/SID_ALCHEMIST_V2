cmake_minimum_required(VERSION 3.22.1)
project(sidv2 C CXX)

set(R ${CMAKE_CURRENT_SOURCE_DIR}/libresidfp)
file(GLOB SID_SOURCES ${R}/src/*.cpp)
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/*.c)

add_library(sidv2 SHARED jni.cpp ${SID_SOURCES} ${R}/src/resample/SincResampler.cpp
            ${R}/src/residfp/residfp.cpp ${LAME_SOURCES})
target_include_directories(sidv2 PRIVATE ${R}/config ${R}/src ${CMAKE_CURRENT_SOURCE_DIR}/lame)
target_compile_features(sidv2 PRIVATE cxx_std_17)
target_compile_definitions(sidv2 PRIVATE HAVE_CXX17 HAVE_CONFIG_H)
# The emulation is far too slow unoptimised, so optimise debug builds too.
target_compile_options(sidv2 PRIVATE -O3)
