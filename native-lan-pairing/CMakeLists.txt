cmake_minimum_required(VERSION 3.22)
project(kototoro_lan_pairing C)

# Supply the source of the verified upstream release explicitly; never download it silently.
set(KOTOTORO_MBEDTLS_SOURCE_DIR "" CACHE PATH "Verified Mbed TLS 4.1.2 source tree")
option(KOTOTORO_LAN_BUILD_JNI "Build the optional JVM/Android JNI bridge" OFF)
if(NOT EXISTS "${KOTOTORO_MBEDTLS_SOURCE_DIR}/include/mbedtls/ssl.h")
    message(FATAL_ERROR "Provide the checksum-verified Mbed TLS 4.1.2 source")
endif()

set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(USE_STATIC_MBEDTLS_LIBRARY ON CACHE BOOL "" FORCE)
set(USE_SHARED_MBEDTLS_LIBRARY OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(TF_PSA_CRYPTO_USER_CONFIG_FILE "${CMAKE_CURRENT_SOURCE_DIR}/kototoro_psa_config.h" CACHE FILEPATH "" FORCE)
set(MBEDTLS_USER_CONFIG_FILE "${CMAKE_CURRENT_SOURCE_DIR}/kototoro_mbedtls_config.h" CACHE FILEPATH "" FORCE)
set(THREADS_PREFER_PTHREAD_FLAG ON)
find_package(Threads REQUIRED)
add_subdirectory("${KOTOTORO_MBEDTLS_SOURCE_DIR}" mbedtls EXCLUDE_FROM_ALL)

add_library(kototoro_lan_pake STATIC kototoro_lan_pake.c)
target_include_directories(kototoro_lan_pake PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(kototoro_lan_pake PUBLIC mbedtls Threads::Threads)
if(MINGW)
    # The Windows artifact uses the POSIX MinGW toolchain; the DLL links this statically.
    target_link_libraries(kototoro_lan_pake PUBLIC winpthread)
endif()

if(KOTOTORO_LAN_BUILD_JNI)
    add_library(kototoro_lan_pairing SHARED kototoro_lan_jni.c)
    target_link_libraries(kototoro_lan_pairing PRIVATE kototoro_lan_pake)
    if(NOT ANDROID)
        # This bridge calls only the supplied JNIEnv and does not link AWT or libjvm.
        find_path(KOTO_JNI_INCLUDE jni.h HINTS "$ENV{JAVA_HOME}/include" REQUIRED)
        find_path(KOTO_JNI_PLATFORM_INCLUDE jni_md.h PATHS
            "${KOTO_JNI_INCLUDE}/linux" "${KOTO_JNI_INCLUDE}/darwin" "${KOTO_JNI_INCLUDE}/win32"
            NO_DEFAULT_PATH REQUIRED)
        target_include_directories(kototoro_lan_pairing PRIVATE "${KOTO_JNI_INCLUDE}" "${KOTO_JNI_PLATFORM_INCLUDE}")
    endif()
    set_target_properties(kototoro_lan_pairing PROPERTIES C_VISIBILITY_PRESET hidden)
    # Keep the linked static backend private. Only the JNI functions are public on ELF.
    if(ANDROID OR CMAKE_SYSTEM_NAME STREQUAL "Linux")
        target_link_options(kototoro_lan_pairing PRIVATE "-Wl,--exclude-libs,ALL")
    endif()
endif()

# Standalone loopback fixture; never part of the app or packaged native library.
option(KOTOTORO_LAN_BUILD_LOOPBACK_FIXTURE "Build the isolated POSIX test peer" OFF)
if(KOTOTORO_LAN_BUILD_LOOPBACK_FIXTURE AND UNIX)
    add_executable(kototoro_lan_loopback_fixture ../tools/lan-sync/jpake-consent-fixture.c)
    target_link_libraries(kototoro_lan_loopback_fixture PRIVATE kototoro_lan_pake)
endif()
