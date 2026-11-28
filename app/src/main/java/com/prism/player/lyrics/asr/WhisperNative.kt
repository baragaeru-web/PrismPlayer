package com.prism.player.lyrics.asr

import android.util.Log

/** whisper.cpp(C++)の呼び出し口。実体は app/src/main/cpp/whisper_jni.cpp */
object WhisperNative {

    /** ネイティブライブラリを読み込めたか(非対応CPUなどでは false) */
    val available: Boolean = try {
        System.loadLibrary("prismwhisper")
        true
    } catch (e: Throwable) {
        Log.w("WhisperNative", "文字起こしライブラリを読み込めません", e)
        false
    }

    /** Kotlin 側で受け取るコールバック(C++ から呼ばれるのでメソッド名・引数を変えないこと) */
    interface Listener {
        fun onProgress(percent: Int)
        fun onSegment(t0Ms: Long, t1Ms: Long, utf8: ByteArray, noSpeechProb: Float)
    }

    @JvmStatic external fun initContext(modelPath: String): Long
    @JvmStatic external fun freeContext(ctx: Long)
    @JvmStatic external fun cancel()
    @JvmStatic external fun transcribe(
        ctx: Long,
        samples: FloatArray,
        language: String,
        prompt: String,
        threads: Int,
        listener: Listener,
    ): Int
}
