cmake_minimum_required(VERSION 3.10)
project(morrow_setup)

include(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../ai-model/tinyasr-jni/tinyasr.cmake)
add_tinyasr_jni(dev_gti_gboard_VoiceEngine)
