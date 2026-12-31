cmake_minimum_required(VERSION 3.10)
project(morrow_ime)
set(CMAKE_CXX_STANDARD 17)

# Directory of this file
set(JNI_DIR ${CMAKE_CURRENT_SOURCE_DIR})
# AOSP native root: aosp-base/native/jni (one level up from whisper-jni)
set(AOSP_NATIVE_DIR ${JNI_DIR}/../native/jni)
message(STATUS "AOSP native: ${AOSP_NATIVE_DIR}")

find_library(LOG_LIB log)

# ---- libjni_latinime: all AOSP native .cpp except tests and host tools ----
# The JNI entry points (com_android_inputmethod_*.cpp, jni_common.cpp) live in
# the root of native/jni, while the core sources live in native/jni/src.
file(GLOB LATINIME_JNI_SRCS ${AOSP_NATIVE_DIR}/*.cpp)
# gti.dev: GLOB_RECURSE includes the open gesture policy implementation.
# gesture_traversal.cpp, gesture_weighting.cpp and gesture_scoring.cpp are new
# sources; touching this file forces CMake to re-run the GLOB on the next build.
file(GLOB_RECURSE LATINIME_CORE_SRCS ${AOSP_NATIVE_DIR}/src/*.cpp)
set(LATINIME_SRCS ${LATINIME_JNI_SRCS} ${LATINIME_CORE_SRCS})
# Exclude unit tests and host-only tool sources
list(FILTER LATINIME_SRCS EXCLUDE REGEX ".*_test\\.cpp$")
list(FILTER LATINIME_SRCS EXCLUDE REGEX ".*/tests/.*")
list(FILTER LATINIME_SRCS EXCLUDE REGEX ".*/dicttoolkit/.*")

add_library(jni_latinime SHARED ${LATINIME_SRCS})
target_include_directories(jni_latinime PRIVATE ${AOSP_NATIVE_DIR}/src)
target_compile_options(jni_latinime PRIVATE -Wno-everything -O2)
target_link_libraries(jni_latinime ${LOG_LIB} android dl)

# ---- libtinyasr_jni: on-device STT ----
include(${JNI_DIR}/../../../ai-model/tinyasr-jni/tinyasr.cmake)
add_tinyasr_jni(com_android_inputmethod_latin_LocalVoiceInput)

# gti.dev: the CI runner has little RAM; -O1 needs far less peak memory than
# -O3. Local builds keep -O3 for full speed.
if(DEFINED ENV{MORROW_CI_BUILD})
    set(MORROW_OPT -O1)
else()
    set(MORROW_OPT -O3)
endif()

# ---- libswipe: OpenSwipe neural gesture decoder (MIT) + JNI ----
set(SWIPE_ENGINE_DIR ${JNI_DIR}/../../../ai-model/openswipe-engine)
file(GLOB SWIPE_CORE_SRCS CONFIGURE_DEPENDS ${SWIPE_ENGINE_DIR}/src/*.cpp)
add_library(swipe SHARED ${SWIPE_CORE_SRCS} ${JNI_DIR}/SwipeJni.cpp)
target_include_directories(swipe PRIVATE ${SWIPE_ENGINE_DIR}/include)
target_compile_options(swipe PRIVATE ${MORROW_OPT} -std=c++17)
target_link_libraries(swipe ${LOG_LIB} android)
