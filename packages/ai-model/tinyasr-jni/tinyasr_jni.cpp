// JNI bridge between the Android apps and the vendored TinyASR engine.
//
// The public surface is intentionally tiny: load the models from disk, run a
// full transcription over a 16 kHz float buffer, and free the models. Both the
// setup app and the IME build this file; TINYASR_JNI_CLASS names the Java class
// that declares the native methods.

#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <android/log.h>
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <mutex>
#include <string>

#include "tinyasr.h"

#define TAG "TinyAsr"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define JNI_NAME_(cls, method) Java_##cls##_##method
#define JNI_NAME(cls, method) JNI_NAME_(cls, method)

// A transcription that timed out on the Java side keeps running here, so every
// call that touches the models takes this lock.
static std::mutex g_mutex;

// Pins the calling thread to the fastest cores and returns how many there are
// (0 when the kernel does not tell). Steps wait for their slowest task, so
// mixing big and little cores is slower than using the big ones alone.
static int pin_to_big_cores() {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE* f = fopen(path, "r");
        if (f == nullptr) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    int big = 0;
    for (int i = 0; i < n; i++) {
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

// Appends the "text" values of one TinyASR JSON piece to out, separated by
// spaces. The library writes the format itself: [{"text":"Oi,","start":0.52,
// "end":0.90}, ...], and escapes only quotes, backslashes and control characters.
static void append_words(const char* json, std::string& out) {
    static const std::string KEY = "{\"text\":\"";
    const std::string s(json);
    size_t p = 0;
    while ((p = s.find(KEY, p)) != std::string::npos) {
        p += KEY.size();
        std::string word;
        for (; p < s.size() && s[p] != '"'; p++) {
            if (s[p] != '\\') {
                word += s[p];
                continue;
            }
            p++;
            if (s[p] == 'n') {
                word += ' ';
            } else if (s[p] == 'u') {
                p += 4;  // control character: drop it
            } else {
                word += s[p];
            }
        }
        if (word.empty()) continue;
        if (!out.empty() && out.back() != ' ') out += ' ';
        out += word;
    }
}

extern "C" {

JNIEXPORT jlong JNICALL
JNI_NAME(TINYASR_JNI_CLASS, nativeInit)(JNIEnv* env, jclass /*clazz*/, jstring modelPath, jstring vadPath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const char* model = env->GetStringUTFChars(modelPath, nullptr);
    const char* vad = env->GetStringUTFChars(vadPath, nullptr);
    char err[512] = "";
    tinyasr_models* m = tinyasr_load_file(model, vad, err, sizeof err);
    if (m == nullptr) LOGE("could not load %s: %s", model, err);
    env->ReleaseStringUTFChars(modelPath, model);
    env->ReleaseStringUTFChars(vadPath, vad);
    return reinterpret_cast<jlong>(m);
}

JNIEXPORT void JNICALL
JNI_NAME(TINYASR_JNI_CLASS, nativeFree)(JNIEnv* /*env*/, jclass /*clazz*/, jlong ptr) {
    std::lock_guard<std::mutex> lock(g_mutex);
    tinyasr_free(reinterpret_cast<tinyasr_models*>(ptr));
}

JNIEXPORT jstring JNICALL
JNI_NAME(TINYASR_JNI_CLASS, nativeTranscribe)(JNIEnv* env, jclass /*clazz*/, jlong ptr, jfloatArray audio,
                                              jstring language) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto* m = reinterpret_cast<tinyasr_models*>(ptr);
    const jsize len = env->GetArrayLength(audio);
    if (m == nullptr || len == 0) return env->NewStringUTF("");

    const auto t0 = std::chrono::steady_clock::now();
    // The library's worker threads inherit the affinity of the calling thread.
    const int big = pin_to_big_cores();
    // Older kernels do not report capacities: half the cores, at most four, is a
    // safe guess for the number of big ones.
    const int half = static_cast<int>(sysconf(_SC_NPROCESSORS_ONLN) / 2);
    const int threads = big > 0 ? big : std::max(1, std::min(4, half));
    tinyasr_set_threads(m, threads);

    char err[512] = "";
    const char* lang = env->GetStringUTFChars(language, nullptr);
    tinyasr_file* f = tinyasr_file_new(m, lang, 0, err, sizeof err);
    env->ReleaseStringUTFChars(language, lang);
    if (f == nullptr) {
        LOGE("could not start a transcription: %s", err);
        return env->NewStringUTF("");
    }

    jfloat* samples = env->GetFloatArrayElements(audio, nullptr);
    tinyasr_file_push(f, samples, len);
    env->ReleaseFloatArrayElements(audio, samples, JNI_ABORT);
    tinyasr_file_finish(f);

    std::string text;
    while (const char* piece = tinyasr_file_next(f)) append_words(piece, text);
    tinyasr_file_free(f);

    const double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    LOGI("transcribed %.1fs of audio in %.2fs (threads=%d)", len / 16000.0, secs, threads);
    return env->NewStringUTF(text.c_str());
}

}  // extern "C"
