cmake_minimum_required(VERSION 3.16)
project(HorizonMicrocontrollerProtocolTests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_executable(frame_codec_test
    FrameCodecTest.cpp
    ../../esp32-horizon-coprocessor/protocol/FrameCodec.cpp
)

target_include_directories(frame_codec_test PRIVATE
    ../../esp32-horizon-coprocessor/protocol
)

if(MSVC)
    target_compile_options(frame_codec_test PRIVATE /W4 /WX)
else()
    target_compile_options(frame_codec_test PRIVATE -Wall -Wextra -Wpedantic -Werror)
endif()

enable_testing()
add_test(NAME frame_codec_test COMMAND frame_codec_test)
