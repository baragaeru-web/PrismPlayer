package com.prism.player.visualizer

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** レンダラーに渡す1フレーム分の音声情報(すべて 0..1 に正規化済み) */
class AudioFrame {
    val bands = FloatArray(BANDS)        // 低音→高音 64本(対数スケール)
    val peaks = FloatArray(BANDS)        // ゆっくり落ちるピーク
    val wave = FloatArray(WAVE)          // 波形 -1..1
    var bass = 0f
    var mid = 0f
    var treble = 0f
    var level = 0f
    /** ビートを検出した瞬間 1 になり、だんだん 0 に戻る */
    var beat = 0f
    /** ビートの回数(パーティクル発生などのトリガー) */
    var beatCount = 0
    /** 実際の再生音か(false なら権限なしのデモ信号) */
    var live = false

    /** n 本に間引いた/補間したバンド値 */
    fun band(i: Int, n: Int): Float {
        if (n <= 0) return 0f
        val x = i.toFloat() / n * (BANDS - 1)
        val a = x.toInt().coerceIn(0, BANDS - 1)
        val b = min(a + 1, BANDS - 1)
        val f = x - a
        return bands[a] * (1 - f) + bands[b] * f
    }

    fun waveAt(i: Int, n: Int): Float {
        val x = i.toFloat() / max(1, n - 1) * (WAVE - 1)
        val a = x.toInt().coerceIn(0, WAVE - 1)
        val b = min(a + 1, WAVE - 1)
        val f = x - a
        return wave[a] * (1 - f) + wave[b] * f
    }

    companion object {
        const val BANDS = 64
        const val WAVE = 256
    }
}

/**
 * android.media.audiofx.Visualizer を使って、再生中の音を FFT と波形で取得する。
 * RECORD_AUDIO 権限が無い/端末が非対応の場合は、テンポのあるデモ信号で動く。
 */
class AudioAnalyzer {

    private var visualizer: Visualizer? = null
    private var sessionId = -1
    private var sampleRate = 44100

    private val rawBands = FloatArray(AudioFrame.BANDS)
    private val rawWave = FloatArray(AudioFrame.WAVE)
    @Volatile private var hasFft = false
    @Volatile private var lastCaptureNs = 0L
    private var agc = 0.35f

    private var bassAvg = 0.2f
    private var lastBeatNs = 0L

    val frame = AudioFrame()
    private val target = FloatArray(AudioFrame.BANDS)

    var isLive = false
        private set

    fun attach(audioSessionId: Int, permitted: Boolean) {
        if (audioSessionId == sessionId && (visualizer != null || !permitted)) return
        release()
        sessionId = audioSessionId
        if (!permitted || audioSessionId <= 0) { isLive = false; return }
        try {
            val v = Visualizer(audioSessionId)
            val range = Visualizer.getCaptureSizeRange()
            v.captureSize = min(max(1024, range[0]), range[1])
            v.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            sampleRate = (v.samplingRate / 1000).takeIf { it > 0 } ?: 44100
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(vis: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                    waveform ?: return
                    onWave(waveform)
                }

                override fun onFftDataCapture(vis: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                    fft ?: return
                    onFft(fft)
                }
            }, Visualizer.getMaxCaptureRate(), true, true)
            v.enabled = true
            visualizer = v
            isLive = true
        } catch (e: Throwable) {
            Log.w("AudioAnalyzer", "Visualizer を開始できません(デモ信号で表示します)", e)
            isLive = false
            visualizer = null
        }
    }

    fun release() {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
        sessionId = -1
        isLive = false
    }

    private fun onWave(w: ByteArray) {
        val n = AudioFrame.WAVE
        synchronized(rawWave) {
            for (i in 0 until n) {
                val idx = (i.toLong() * w.size / n).toInt()
                rawWave[i] = ((w[idx].toInt() and 0xFF) - 128) / 128f
            }
        }
        lastCaptureNs = System.nanoTime()
    }

    private fun onFft(fft: ByteArray) {
        val bins = fft.size / 2
        val nyquist = sampleRate / 2f
        val fMin = 35f
        val fMax = min(16000f, nyquist)
        var frameMax = 0f
        synchronized(rawBands) {
            for (b in 0 until AudioFrame.BANDS) {
                val f0 = fMin * (fMax / fMin).pow(b / AudioFrame.BANDS.toFloat())
                val f1 = fMin * (fMax / fMin).pow((b + 1) / AudioFrame.BANDS.toFloat())
                val k0 = max(1, (f0 / nyquist * bins).toInt())
                val k1 = max(k0 + 1, (f1 / nyquist * bins).toInt()).coerceAtMost(bins)
                var m = 0f
                for (k in k0 until k1) {
                    val re = fft[2 * k].toFloat()
                    val im = fft[2 * k + 1].toFloat()
                    m = max(m, hypot(re, im))
                }
                // 対数圧縮 + 高音域を少し持ち上げる
                var v = (ln(1f + m) / ln(129f)) * (1f + 0.7f * b / AudioFrame.BANDS)
                v = v.coerceAtLeast(0f)
                rawBands[b] = v
                frameMax = max(frameMax, v)
            }
            // オートゲイン(小さい音量でもよく動くように)
            agc = max(agc * 0.996f, frameMax)
            val g = 1f / max(agc, 0.3f)
            for (b in 0 until AudioFrame.BANDS) rawBands[b] = (rawBands[b] * g).coerceIn(0f, 1f)
        }
        hasFft = true
        lastCaptureNs = System.nanoTime()
    }

    /** 描画の直前に毎フレーム呼ぶ。平滑化・ビート検出を行う */
    fun tick(timeSec: Float, dt: Float) {
        val f = frame
        val now = System.nanoTime()
        val fresh = isLive && hasFft && now - lastCaptureNs < 500_000_000L
        f.live = isLive

        val targetBands = target
        targetBands.fill(0f)
        if (fresh) {
            synchronized(rawBands) { rawBands.copyInto(targetBands) }
            synchronized(rawWave) { rawWave.copyInto(f.wave) }
        } else if (!isLive) {
            demo(timeSec, targetBands, f.wave)
        } else {
            // 一時停止中など:ゆっくり静かに
            for (i in f.wave.indices) f.wave[i] *= 0.85f
        }

        val k = (dt * 60f).coerceIn(0.2f, 3f)
        for (i in 0 until AudioFrame.BANDS) {
            val cur = f.bands[i]
            val t = targetBands[i]
            f.bands[i] = if (t > cur) cur + (t - cur) * min(1f, 0.55f * k) else cur + (t - cur) * min(1f, 0.12f * k)
            f.peaks[i] = max(f.bands[i], f.peaks[i] - 0.012f * k)
        }
        f.bass = avg(f.bands, 0, 8)
        f.mid = avg(f.bands, 8, 36)
        f.treble = avg(f.bands, 36, 64)
        f.level = (f.bass * 0.5f + f.mid * 0.35f + f.treble * 0.15f).coerceIn(0f, 1f)

        // ビート検出:低音が平均より急に大きくなった瞬間
        bassAvg += (f.bass - bassAvg) * 0.04f * k
        if (f.bass > bassAvg * 1.3f && f.bass > 0.25f && now - lastBeatNs > 260_000_000L) {
            f.beat = 1f
            f.beatCount++
            lastBeatNs = now
        } else {
            f.beat = max(0f, f.beat - 0.06f * k)
        }
    }

    private fun avg(a: FloatArray, from: Int, to: Int): Float {
        var s = 0f
        for (i in from until to) s += a[i]
        return s / (to - from)
    }

    /** 権限が無いとき用の「それっぽい」信号(120BPM) */
    private fun demo(t: Float, bands: FloatArray, wave: FloatArray) {
        val beatPhase = (t * 2f) % 1f
        val kick = (1f - beatPhase).pow(3)
        for (i in bands.indices) {
            val x = i / bands.size.toFloat()
            val n = 0.5f + 0.5f * sin(t * (1.3f + x * 4f) + i * 0.7f) * sin(t * 0.7f + i * 0.31f)
            bands[i] = ((1 - x) * kick * 0.9f + n * (0.55f - x * 0.25f)).coerceIn(0f, 1f)
        }
        for (i in wave.indices) {
            val p = i / wave.size.toFloat() * 2f * PI.toFloat()
            wave[i] = (sin(p * 3 + t * 6) * 0.4f * (0.4f + kick) + sin(p * 11 + t * 9) * 0.15f).coerceIn(-1f, 1f)
        }
    }
}
