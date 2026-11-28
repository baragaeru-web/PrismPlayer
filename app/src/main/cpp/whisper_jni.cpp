// whisper.cpp を Kotlin から使うための JNI ラッパー
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>
#include "whisper.h"

#define TAG "PrismWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

namespace {

std::atomic<bool> g_abort{false};

struct CallbackData {
    JNIEnv *env;
    jobject listener;
    jmethodID onProgress;
    jmethodID onSegment;
};

jbyteArray toBytes(JNIEnv *env, const char *s) {
    const auto len = static_cast<jsize>(s ? std::strlen(s) : 0);
    jbyteArray arr = env->NewByteArray(len);
    if (len > 0) env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte *>(s));
    return arr;
}

void onNewSegment(struct whisper_context *ctx, struct whisper_state * /*state*/, int n_new, void *user) {
    auto *cb = static_cast<CallbackData *>(user);
    const int n = whisper_full_n_segments(ctx);
    for (int i = n - n_new; i < n; ++i) {
        if (i < 0) continue;
        const char *text = whisper_full_get_segment_text(ctx, i);
        // t0/t1 は 10ms 単位
        const jlong t0 = static_cast<jlong>(whisper_full_get_segment_t0(ctx, i)) * 10;
        const jlong t1 = static_cast<jlong>(whisper_full_get_segment_t1(ctx, i)) * 10;
        const jfloat noSpeech = whisper_full_get_segment_no_speech_prob(ctx, i);
        // 日本語などを安全に渡すため UTF-8 のバイト列で渡し、Kotlin 側で文字列にする
        jbyteArray bytes = toBytes(cb->env, text);
        cb->env->CallVoidMethod(cb->listener, cb->onSegment, t0, t1, bytes, noSpeech);
        cb->env->DeleteLocalRef(bytes);
    }
}

void onProgress(struct whisper_context * /*ctx*/, struct whisper_state * /*state*/, int progress, void *user) {
    auto *cb = static_cast<CallbackData *>(user);
    cb->env->CallVoidMethod(cb->listener, cb->onProgress, static_cast<jint>(progress));
}

bool onAbort(void * /*user*/) {
    return g_abort.load();
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_prism_player_lyrics_asr_WhisperNative_initContext(JNIEnv *env, jclass, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_prism_player_lyrics_asr_WhisperNative_freeContext(JNIEnv *, jclass, jlong ptr) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (ctx) whisper_free(ctx);
}

JNIEXPORT void JNICALL
Java_com_prism_player_lyrics_asr_WhisperNative_cancel(JNIEnv *, jclass) {
    g_abort.store(true);
}

/**
 * 16kHz モノラルの float PCM を文字起こしする。
 * listener: onProgress(int) / onSegment(long t0Ms, long t1Ms, byte[] utf8, float noSpeechProb)
 * 戻り値: 0 = 成功
 */
JNIEXPORT jint JNICALL
Java_com_prism_player_lyrics_asr_WhisperNative_transcribe(
        JNIEnv *env, jclass, jlong ptr, jfloatArray samples, jstring language,
        jstring prompt, jint threads, jobject listener) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (!ctx) return -100;
    g_abort.store(false);

    const jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(static_cast<size_t>(n));
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    const char *lang = env->GetStringUTFChars(language, nullptr);
    const char *init = env->GetStringUTFChars(prompt, nullptr);
    std::string langStr(lang);
    std::string promptStr(init);
    env->ReleaseStringUTFChars(language, lang);
    env->ReleaseStringUTFChars(prompt, init);

    jclass cls = env->GetObjectClass(listener);
    CallbackData cb{
        env, listener,
        env->GetMethodID(cls, "onProgress", "(I)V"),
        env->GetMethodID(cls, "onSegment", "(JJ[BF)V"),
    };

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = langStr.c_str();
    p.detect_language = false;
    p.translate = false;
    p.no_context = true;          // 前の区間の文脈で幻聴が連鎖しにくくする
    p.single_segment = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;        // (音楽) のような非発話トークンを抑制
    p.initial_prompt = promptStr.empty() ? nullptr : promptStr.c_str();
    p.new_segment_callback = onNewSegment;
    p.new_segment_callback_user_data = &cb;
    p.progress_callback = onProgress;
    p.progress_callback_user_data = &cb;
    p.abort_callback = onAbort;
    p.abort_callback_user_data = nullptr;

    LOGI("transcribe: %d samples, lang=%s, threads=%d", static_cast<int>(n), langStr.c_str(), threads);
    const int ret = whisper_full(ctx, p, pcm.data(), static_cast<int>(pcm.size()));
    if (g_abort.load()) return -1;
    return ret;
}

} // extern "C"
