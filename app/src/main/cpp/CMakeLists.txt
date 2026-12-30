cmake_minimum_required(VERSION 3.22.1)
project("realesrgan_ncnn")

set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fopenmp")
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -fopenmp")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -fopenmp")

set(NCNN_DIR ${CMAKE_SOURCE_DIR}/ncnn/ncnn-20240410-android-vulkan/${ANDROID_ABI})
include_directories(${NCNN_DIR}/include/ncnn)
include_directories(${CMAKE_SOURCE_DIR})

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)
find_library(vulkan-lib vulkan)
find_library(android-lib android)

add_library(realesrgan_ncnn SHARED
    realesrgan.cpp
    realesrgan_jni.cpp
    realcugan.cpp
    realcugan_jni.cpp
)

# Link the NDK's OpenMP runtime directly; do not rely on another AAR to package libomp.so.
target_link_options(realesrgan_ncnn PRIVATE -static-openmp)

target_link_directories(realesrgan_ncnn PRIVATE ${NCNN_DIR}/lib)

target_link_libraries(realesrgan_ncnn
    ncnn
    glslang
    SPIRV
    MachineIndependent
    OGLCompiler
    OSDependent
    GenericCodeGen
    glslang-default-resource-limits
    ${log-lib}
    ${jnigraphics-lib}
    ${vulkan-lib}
    ${android-lib}
)

# Image steps of the text detectors, on top of a trimmed static OpenCV. They share this library on purpose: a second
# library with its own static OpenMP runtime would make the runtime abort the process when both are used.
set(OPENCV_MOBILE_DIR ${CMAKE_SOURCE_DIR}/opencv-mobile)
set(OPENCV_MOBILE_LIB_DIR ${OPENCV_MOBILE_DIR}/lib/${ANDROID_ABI})
set(OPENCV_MOBILE_LIBS ${OPENCV_MOBILE_LIB_DIR}/libopencv_imgproc.a ${OPENCV_MOBILE_LIB_DIR}/libopencv_core.a)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    list(APPEND OPENCV_MOBILE_LIBS
        ${OPENCV_MOBILE_LIB_DIR}/libkleidicv_hal.a
        ${OPENCV_MOBILE_LIB_DIR}/libkleidicv_thread.a
        ${OPENCV_MOBILE_LIB_DIR}/libkleidicv.a)
endif()

target_sources(realesrgan_ncnn PRIVATE
    textdetector/text_detector.cpp
    textdetector/text_detector_jni.cpp
)
set_source_files_properties(textdetector/text_detector.cpp textdetector/text_detector_jni.cpp PROPERTIES
    INCLUDE_DIRECTORIES ${OPENCV_MOBILE_DIR}/include
    COMPILE_OPTIONS "-O2;-ffunction-sections;-fdata-sections")
target_link_options(realesrgan_ncnn PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
target_link_libraries(realesrgan_ncnn -Wl,--start-group ${OPENCV_MOBILE_LIBS} -Wl,--end-group)

# Pure's engine for the smart zoom detector, with nothing but the C++ library inside. The flags at the top ask for OpenMP,
# which it does not use.
add_library(smart_zoom SHARED smartzoom/smart_zoom.cpp smartzoom/smart_zoom_jni.cpp)
target_compile_options(smart_zoom PRIVATE -O3 -fno-openmp -fvisibility=hidden)
target_link_options(smart_zoom PRIVATE -fno-openmp -Wl,--gc-sections -Wl,--exclude-libs,ALL)

# llama.cpp runs the PLaMo translation models. The prebuilt libraries are packaged from llama/jniLibs, so they are linked
# by name here: Gradle would add an imported library a second time.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_library(kototoro_llama SHARED llama/llama_jni.cpp)
    target_include_directories(kototoro_llama PRIVATE llama/include)
    target_compile_options(kototoro_llama PRIVATE -O2 -fvisibility=hidden)
    target_link_directories(kototoro_llama PRIVATE llama/jniLibs/${ANDROID_ABI})
    target_link_options(kototoro_llama PRIVATE -static-openmp -Wl,--gc-sections -Wl,--exclude-libs,ALL)
    target_link_libraries(kototoro_llama llama ggml ggml-base ${log-lib})
endif()
