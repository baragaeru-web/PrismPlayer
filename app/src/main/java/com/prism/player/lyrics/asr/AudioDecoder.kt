package com.prism.player.lyrics.asr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.Closeable
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 音楽ファイルを少しずつデコードして、Whisper 用の「16kHz・モノラル・float」に変換する。
 * 長いラジオ番組でもメモリを使い切らないよう、readChunk() で区切って取り出す。
 *
 * @param startMs この位置からデコードを始める(続きから再開するとき)
 * @param voiceFilter true = 歌用(低音と高音を削って声を目立たせる) / false = 話し声用(低音だけ削る)
 */
class AudioDecoder(
    context: Context,
    uri: Uri,
    startMs: Long,
    voiceFilter: Boolean,
) : Closeable {

    companion object {
        const val RATE = 16_000
    }

    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()

    /** ファイル全体の長さ(ms)。不明なら 0 */
    val durationMs: Long

    /** 実際にデコードを始めた位置(ms)。シークはフレーム単位なので startMs と少しずれる */
    val actualStartMs: Long

    private var inputDone = false
    private var outputDone = false

    private var srcRate = 44100
    private var channels = 2
    private var floatPcm = false

    // リサンプラー状態
    private var step = srcRate.toDouble() / RATE
    private var t = 0.0
    private var n = 0L
    private var prev = 0f

    // フィルター(声の帯域を強調)
    private var hp = Biquad.highPass(srcRate, if (voiceFilter) 140.0 else 80.0)
    private var lp: Biquad? = if (voiceFilter) Biquad.lowPass(srcRate, 7000.0) else null
    private val useLowPass = voiceFilter
    private val hpCut = if (voiceFilter) 140.0 else 80.0

    private var out = FloatArray(RATE * 60)
    private var outLen = 0

    init {
        extractor.setDataSource(context, uri, null)
        var track = -1
        var fmt: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
        }
        if (track < 0 || fmt == null) {
            extractor.release()
            throw IOException("音声トラックが見つかりません")
        }
        extractor.selectTrack(track)
        durationMs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        configureRate(srcRate)

        if (startMs > 0) extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        actualStartMs = (extractor.sampleTime.takeIf { it >= 0 } ?: 0L) / 1000

        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()
    }

    private fun configureRate(rate: Int) {
        srcRate = rate
        step = srcRate.toDouble() / RATE
        hp = Biquad.highPass(srcRate, hpCut)
        lp = if (useLowPass) Biquad.lowPass(srcRate, 7000.0) else null
    }

    /**
     * 最大 maxSamples(16kHz)分を返す。ファイルの終わりなら null。
     */
    fun readChunk(maxSamples: Int): FloatArray? {
        while (outLen < maxSamples && !outputDone) pump()
        if (outLen == 0) return null
        val take = minOf(outLen, maxSamples)
        val chunk = out.copyOf(take)
        System.arraycopy(out, take, out, 0, outLen - take)
        outLen -= take
        return chunk
    }

    private fun pump() {
        if (!inputDone) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                val buf = codec.getInputBuffer(idx)!!
                val size = extractor.readSampleData(buf, 0)
                if (size < 0) {
                    codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(idx, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        when (val o = codec.dequeueOutputBuffer(info, 10_000)) {
            MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val f = codec.outputFormat
                if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (r != srcRate) configureRate(r)
                }
                floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }
            else -> if (o >= 0) {
                val buf = codec.getOutputBuffer(o)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.nativeOrder())
                    val ch = channels.coerceAtLeast(1)
                    if (floatPcm) {
                        val fb = buf.asFloatBuffer()
                        val frames = fb.remaining() / ch
                        for (i in 0 until frames) {
                            var s = 0f
                            for (c in 0 until ch) s += fb.get()
                            push(s / ch)
                        }
                    } else {
                        val sb = buf.asShortBuffer()
                        val frames = sb.remaining() / ch
                        for (i in 0 until frames) {
                            var s = 0f
                            for (c in 0 until ch) s += sb.get()
                            push(s / ch / 32768f)
                        }
                    }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
    }

    /** 元のサンプルレートの1サンプルを受け取り、16kHz に間引いて out に足す */
    private fun push(raw: Float) {
        var x = hp.process(raw)
        lp?.let { x = it.process(x) }
        while (t <= n) {
            val f = (t - (n - 1)).toFloat()
            add(prev + (x - prev) * f)
            t += step
        }
        prev = x
        n++
    }

    private fun add(v: Float) {
        if (outLen == out.size) out = out.copyOf(out.size * 2)
        out[outLen++] = v
    }

    override fun close() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { extractor.release() }
    }
}

/** 2次IIRフィルター(RBJ Audio EQ Cookbook) */
private class Biquad(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double,
) {
    private var x1 = 0.0; private var x2 = 0.0
    private var y1 = 0.0; private var y2 = 0.0

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x.toDouble()
        y2 = y1; y1 = y
        return y.toFloat()
    }

    companion object {
        private val Q = 1 / sqrt(2.0)

        fun lowPass(rate: Int, f: Double): Biquad {
            val w = 2 * PI * f.coerceAtMost(rate * 0.45) / rate
            val alpha = sin(w) / (2 * Q)
            val c = cos(w)
            val a0 = 1 + alpha
            return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
        }

        fun highPass(rate: Int, f: Double): Biquad {
            val w = 2 * PI * f / rate
            val alpha = sin(w) / (2 * Q)
            val c = cos(w)
            val a0 = 1 + alpha
            return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
        }
    }
}
