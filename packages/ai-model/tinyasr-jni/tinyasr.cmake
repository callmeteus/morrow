# Builds the vendored TinyASR Rust library for the current Android ABI and adds
# the shared library "tinyasr_jni" on top of it.
#
#   add_tinyasr_jni(JNI_CLASS)
#
# JNI_CLASS is the mangled Java class that declares the native methods, for
# example dev_gti_gboard_VoiceEngine.
# Needs cargo and the Rust Android targets:
#   rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
set(TINYASR_JNI_DIR ${CMAKE_CURRENT_LIST_DIR})

function(add_tinyasr_jni JNI_CLASS)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(RUST_TARGET aarch64-linux-android)
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(RUST_TARGET armv7-linux-androideabi)
        # The kernels use NEON, which Rust leaves off for this target. Every
        # phone the NDK still supports has it.
        set(RUST_ENV CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_RUSTFLAGS=-Ctarget-feature=+neon)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(RUST_TARGET x86_64-linux-android)
    else()
        message(FATAL_ERROR "TinyASR: unsupported ABI ${ANDROID_ABI}")
    endif()

    # The NDK toolchain file limits find_program to the sysroot, hence the flag.
    find_program(CARGO cargo HINTS $ENV{HOME}/.cargo/bin $ENV{USERPROFILE}/.cargo/bin
        NO_CMAKE_FIND_ROOT_PATH)
    if(NOT CARGO)
        message(FATAL_ERROR "TinyASR: cargo not found. Install Rust from https://rustup.rs")
    endif()

    set(CRATE ${TINYASR_JNI_DIR}/../tinyasr)
    set(TARGET_DIR ${CMAKE_CURRENT_BINARY_DIR}/tinyasr)
    set(LIB ${TARGET_DIR}/${RUST_TARGET}/release/libtinyasr.a)
    file(GLOB_RECURSE RUST_SRCS ${CRATE}/src/*.rs)

    # Always a release build: a debug build of the kernels is far too slow.
    add_custom_command(
        OUTPUT ${LIB}
        COMMAND ${CMAKE_COMMAND} -E env ${RUST_ENV} ${CARGO} build --release --features c-api --target ${RUST_TARGET}
                --manifest-path ${CRATE}/Cargo.toml --target-dir ${TARGET_DIR}
        DEPENDS ${RUST_SRCS} ${CRATE}/Cargo.toml
        COMMENT "Building TinyASR for ${RUST_TARGET}"
        VERBATIM)
    add_custom_target(tinyasr_rust DEPENDS ${LIB})

    find_library(LOG_LIB log)
    add_library(tinyasr_jni SHARED ${TINYASR_JNI_DIR}/tinyasr_jni.cpp)
    add_dependencies(tinyasr_jni tinyasr_rust)
    target_compile_features(tinyasr_jni PRIVATE cxx_std_17)
    target_compile_definitions(tinyasr_jni PRIVATE TINYASR_JNI_CLASS=${JNI_CLASS})
    target_include_directories(tinyasr_jni PRIVATE ${CRATE}/include)
    target_link_options(tinyasr_jni PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
    target_link_libraries(tinyasr_jni ${LIB} ${LOG_LIB} dl m)
endfunction()
