package com.prism.player.lyrics.asr

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** 文字起こしに使う Whisper モデル(初回だけダウンロード。端末内で動くのでその後はネット不要) */
enum class WhisperModel(
    val label: String,
    val fileName: String,
    val sizeMb: Int,
    val note: String,
) {
    TINY("軽量", "ggml-tiny-q5_1.bin", 31, "とても速いが精度は低め"),
    BASE("標準", "ggml-base-q5_1.bin", 57, "速さと精度のバランス型"),
    SMALL("高精度", "ggml-small-q5_1.bin", 181, "日本語ならおすすめ。時間はかかる"),
    TURBO("最高精度", "ggml-large-v3-turbo-q5_0.bin", 547, "とても重い。新しい高性能スマホ向け");

    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"
}

object WhisperModels {

    private fun dir(ctx: Context) = File(ctx.filesDir, "whisper").apply { mkdirs() }

    fun file(ctx: Context, m: WhisperModel) = File(dir(ctx), m.fileName)

    fun isDownloaded(ctx: Context, m: WhisperModel): Boolean = file(ctx, m).let { it.exists() && it.length() > 1_000_000 }

    fun delete(ctx: Context, m: WhisperModel) { file(ctx, m).delete() }

    /** リダイレクト(Hugging Face → CDN)をたどって接続する */
    private fun open(start: URL): HttpURLConnection {
        var url = start
        repeat(8) {
            val conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "PrismPlayer/1.0")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IOException("リダイレクト先がありません")
                conn.disconnect()
                url = URL(url, loc)
            } else if (code == 200) {
                return conn
            } else {
                conn.disconnect()
                throw IOException("ダウンロードに失敗しました(HTTP $code)")
            }
        }
        throw IOException("リダイレクトが多すぎます")
    }

    /** ダウンロード(onProgress は 0..1)。中断した場合は途中のファイルを消す */
    suspend fun download(ctx: Context, m: WhisperModel, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val target = file(ctx, m)
        if (isDownloaded(ctx, m)) return@withContext target
        val part = File(target.path + ".part")
        try {
            val conn = open(URL(m.url))
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: (m.sizeMb * 1024L * 1024L)
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val r = input.read(buf)
                        if (r < 0) break
                        output.write(buf, 0, r)
                        done += r
                        if (done - last > 512 * 1024) { last = done; onProgress((done.toFloat() / total).coerceIn(0f, 1f)) }
                    }
                }
            }
            conn.disconnect()
            if (!part.renameTo(target)) throw IOException("モデルを保存できません")
            onProgress(1f)
            target
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }
}
