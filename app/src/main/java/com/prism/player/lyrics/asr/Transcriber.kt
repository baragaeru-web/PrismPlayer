package com.prism.player.lyrics.asr

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.prism.player.library.Song
import com.prism.player.lyrics.LrcParser
import com.prism.player.lyrics.LyricLine
import com.prism.player.lyrics.Lyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

/** 何として読み取るか */
enum class AsrMode(val label: String, val action: String) {
    SONG("歌詞", "曲から歌詞を読み取る"),
    SPEECH("文字起こし", "話している内容を文字起こし"),
}

enum class AsrLanguage(val label: String, val code: String) {
    JA("日本語", "ja"), EN("英語", "en"), AUTO("自動判定", "auto"), KO("韓国語", "ko"), ZH("中国語", "zh"),
}

data class AsrJob(
    val key: String,
    val title: String,
    val mode: AsrMode,
    val stage: Stage,
    /** 全体の進み具合 0..1 */
    val progress: Float = 0f,
    val detail: String = "",
    val lines: List<LyricLine> = emptyList(),
) {
    enum class Stage { DOWNLOADING, LOADING, RECOGNIZING, DONE, CANCELLED, FAILED }
    val active: Boolean get() = stage == Stage.DOWNLOADING || stage == Stage.LOADING || stage == Stage.RECOGNIZING
}

/**
 * 曲(講演・ラジオ)の音声を Whisper で文字にする。すべて端末内で処理(モデルの初回ダウンロードのみネット)。
 *  - 5分ずつ区切って処理するので、何時間もあるラジオでもメモリ不足にならない
 *  - 読み取れた部分から順に表示し、途中でやめても続きから再開できる
 *  - 画面を消しても処理が止まらないようウェイクロックを持つ
 */
class Transcriber private constructor(context: Context) {

    companion object {
        private const val TAG = "Transcriber"
        private const val CHUNK_SEC = 300
        @Volatile private var instance: Transcriber? = null
        fun get(context: Context): Transcriber =
            instance ?: synchronized(this) { instance ?: Transcriber(context.applicationContext).also { instance = it } }

        private val HALLUCINATIONS = listOf(
            "ご視聴ありがとうございました", "ご視聴ありがとうございます", "最後までご視聴", "チャンネル登録",
            "高評価", "字幕は", "字幕:", "提供:", "Thanks for watching", "Thank you for watching",
            "Subtitles by", "Please subscribe", "おやすみなさい。おやすみなさい",
        )
        private val ONLY_SYMBOLS = Regex("""^[\s\p{Punct}♪♫…・、。「」『』（）()\[\]【】-]*$""")
        private val BRACKET_ONLY = Regex("""^[\[(（【]\s*(音楽|拍手|笑|歓声|BGM|Music|music|Applause|applause|笑い声)\s*[\])）】]$""")
    }

    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("asr", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cacheDir = File(ctx.filesDir, "asr").apply { mkdirs() }
    private var job: Job? = null

    private val _state = MutableStateFlow<AsrJob?>(null)
    val state: StateFlow<AsrJob?> = _state.asStateFlow()

    /** 設定画面からのモデルダウンロードの進み具合(null = していない) */
    private val _download = MutableStateFlow<Pair<WhisperModel, Float>?>(null)
    val download: StateFlow<Pair<WhisperModel, Float>?> = _download.asStateFlow()

    // ------------------------------------------------------------ 設定

    private val _model = MutableStateFlow(WhisperModel.entries.getOrElse(prefs.getInt("model", WhisperModel.BASE.ordinal)) { WhisperModel.BASE })
    val model: StateFlow<WhisperModel> = _model.asStateFlow()

    private val _language = MutableStateFlow(AsrLanguage.entries.getOrElse(prefs.getInt("lang", 0)) { AsrLanguage.JA })
    val language: StateFlow<AsrLanguage> = _language.asStateFlow()

    /** 歌詞が見つからないとき自動で読み取る(モデルがダウンロード済みのときだけ) */
    private val _auto = MutableStateFlow(prefs.getBoolean("auto", true))
    val auto: StateFlow<Boolean> = _auto.asStateFlow()

    fun setModel(m: WhisperModel) { _model.value = m; prefs.edit().putInt("model", m.ordinal).apply() }
    fun setLanguage(l: AsrLanguage) { _language.value = l; prefs.edit().putInt("lang", l.ordinal).apply() }
    fun setAuto(b: Boolean) { _auto.value = b; prefs.edit().putBoolean("auto", b).apply() }

    val isSupported: Boolean get() = WhisperNative.available
    fun modelReady(): Boolean = WhisperModels.isDownloaded(ctx, _model.value)

    /** 長さから「歌」か「話」かを推測(12分以上なら講演・ラジオとみなす) */
    fun guessMode(song: Song?, durationMs: Long): AsrMode {
        val d = if (durationMs > 0) durationMs else song?.durationMs ?: 0L
        return if (d >= 12 * 60_000L) AsrMode.SPEECH else AsrMode.SONG
    }

    fun isRunning(): Boolean = _state.value?.active == true

    // ------------------------------------------------------------ モデル

    fun downloadModel(m: WhisperModel) {
        if (_download.value != null) return
        scope.launch {
            _download.value = m to 0f
            try {
                WhisperModels.download(ctx, m) { p -> _download.value = m to p }
            } catch (e: Throwable) {
                Log.w(TAG, "モデルのダウンロード失敗", e)
            } finally {
                _download.value = null
            }
        }
    }

    // ------------------------------------------------------------ キャッシュ

    private fun cacheFile(key: String): File {
        val md = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(cacheDir, md.joinToString("") { "%02x".format(it) } + ".lrc")
    }

    private class Cached(val mode: AsrMode, val doneMs: Long, val complete: Boolean, val lines: List<LyricLine>)

    private fun readCache(key: String): Cached? {
        val f = cacheFile(key)
        if (!f.exists()) return null
        return runCatching {
            val text = f.readText()
            val mode = if (text.contains("[asr-mode:SPEECH]")) AsrMode.SPEECH else AsrMode.SONG
            val done = Regex("""\[asr-done:(\d+)]""").find(text)?.groupValues?.get(1)?.toLong() ?: 0L
            val complete = text.contains("[asr-complete]")
            val lines = LrcParser.parse(text, "")?.takeIf { it.synced }?.lines ?: emptyList()
            Cached(mode, done, complete, lines)
        }.getOrNull()
    }

    private fun writeCache(key: String, mode: AsrMode, doneMs: Long, complete: Boolean, lines: List<LyricLine>) {
        val sb = StringBuilder()
        sb.append("[asr-mode:").append(mode.name).append("]\n")
        sb.append("[asr-done:").append(doneMs).append("]\n")
        if (complete) sb.append("[asr-complete]\n")
        for (l in lines) {
            val m = l.timeMs / 60_000
            val s = (l.timeMs % 60_000) / 1000
            val cs = (l.timeMs % 1000) / 10
            sb.append("[").append(m).append(':').append("%02d.%02d".format(s, cs)).append("]").append(l.text).append('\n')
        }
        runCatching { cacheFile(key).writeText(sb.toString()) }
    }

    /** 保存済みの読み取り結果(途中までのものも含む) */
    fun cached(key: String): Lyrics? {
        val c = readCache(key) ?: return null
        if (c.lines.isEmpty() && c.complete) return null
        if (c.lines.isEmpty()) return null
        return toLyrics(c.lines, c.mode, partial = !c.complete)
    }

    fun clear(key: String) { cacheFile(key).delete() }

    fun toLyrics(lines: List<LyricLine>, mode: AsrMode, partial: Boolean) = Lyrics(
        lines = lines,
        synced = true,
        source = (if (mode == AsrMode.SONG) "AIで読み取った歌詞" else "AI文字起こし") + (if (partial) "(途中まで)" else "") + "・誤りを含むことがあります",
        kind = if (mode == AsrMode.SONG) Lyrics.Kind.LYRICS else Lyrics.Kind.TRANSCRIPT,
        partial = partial,
    )

    // ------------------------------------------------------------ 実行

    fun cancel() {
        WhisperNative.takeIf { it.available }?.cancel()
        job?.cancel()
    }

    /**
     * 読み取りを開始する。別の曲を処理中ならそれを止めて(途中結果は保存して)こちらを始める。
     * @param restart true なら保存済みの結果を捨てて最初から
     */
    fun start(song: Song, mode: AsrMode, restart: Boolean = false) {
        val key = song.id
        if (_state.value?.let { it.active && it.key == key } == true) return
        cancel()
        if (restart) clear(key)
        val previous = job
        job = scope.launch {
            previous?.join()
            run(song, key, mode)
        }
    }

    private suspend fun run(song: Song, key: String, mode0: AsrMode) {
        val title = song.title
        fun emit(stage: AsrJob.Stage, mode: AsrMode, progress: Float = 0f, detail: String = "", lines: List<LyricLine> = emptyList()) {
            _state.value = AsrJob(key, title, mode, stage, progress, detail, lines)
        }

        val pm = ctx.getSystemService(PowerManager::class.java)
        val wake = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PrismPlayer:transcribe")
        wake?.setReferenceCounted(false)
        wake?.acquire(4 * 60 * 60 * 1000L)

        // 途中までの結果があれば続きから
        val prev = readCache(key)?.takeIf { !it.complete && it.mode == mode0 }
        val lines = ArrayList<LyricLine>(prev?.lines ?: emptyList())
        val mode = mode0
        var doneMs = prev?.doneMs ?: 0L
        var nativeCtx = 0L

        try {
            if (!WhisperNative.available) throw IllegalStateException("この端末では文字起こし機能を使えません")

            val model = _model.value
            if (!WhisperModels.isDownloaded(ctx, model)) {
                emit(AsrJob.Stage.DOWNLOADING, mode, 0f, "AIモデル(${model.label}・約${model.sizeMb}MB)をダウンロード中…", lines.toList())
                WhisperModels.download(ctx, model) { p ->
                    emit(AsrJob.Stage.DOWNLOADING, mode, p, "AIモデル(${model.label}・約${model.sizeMb}MB)をダウンロード中… ${(p * 100).toInt()}%", lines.toList())
                }
            }

            emit(AsrJob.Stage.LOADING, mode, 0f, "AIモデルを読み込み中…", lines.toList())
            nativeCtx = WhisperNative.initContext(WhisperModels.file(ctx, model).absolutePath)
            if (nativeCtx == 0L) {
                WhisperModels.delete(ctx, model) // 壊れている可能性があるので消して次回取り直す
                throw IllegalStateException("AIモデルを読み込めませんでした。もう一度お試しください")
            }

            val lang = _language.value
            val prompt = promptFor(mode, lang)
            val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)

            AudioDecoder(ctx, song.uri, doneMs, voiceFilter = mode == AsrMode.SONG).use { dec ->
                val total = (if (dec.durationMs > 0) dec.durationMs else song.durationMs).coerceAtLeast(1L)
                var offset = dec.actualStartMs
                var repeatCount = 0

                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val label = if (mode == AsrMode.SONG) "歌詞を読み取り中" else "文字起こし中"
                    emit(AsrJob.Stage.RECOGNIZING, mode, offset.toFloat() / total, "$label…(音声を準備中)", lines.toList())
                    val chunk = dec.readChunk(CHUNK_SEC * AudioDecoder.RATE) ?: break
                    val chunkMs = chunk.size * 1000L / AudioDecoder.RATE
                    val chunkStart = offset

                    if (rms(chunk) > 0.002f) {
                        val listener = object : WhisperNative.Listener {
                            override fun onProgress(percent: Int) {
                                val p = (chunkStart + chunkMs * percent / 100f) / total
                                emit(AsrJob.Stage.RECOGNIZING, mode, p.coerceIn(0f, 1f), "$label… ${(p * 100).toInt().coerceIn(0, 100)}%", lines.toList())
                            }

                            override fun onSegment(t0Ms: Long, t1Ms: Long, utf8: ByteArray, noSpeechProb: Float) {
                                val text = clean(String(utf8, Charsets.UTF_8)) ?: return
                                if (noSpeechProb > 0.85f) return
                                if (lines.isNotEmpty() && lines.last().text == text) {
                                    if (++repeatCount >= 2) return // 同じ文の繰り返し(幻聴)を抑える
                                } else repeatCount = 0
                                lines += LyricLine(chunkStart + t0Ms, text)
                                emit(AsrJob.Stage.RECOGNIZING, mode, ((chunkStart + t1Ms).toFloat() / total).coerceIn(0f, 1f),
                                    "$label… ${(((chunkStart + t1Ms).toFloat() / total) * 100).toInt().coerceIn(0, 100)}%", lines.toList())
                            }
                        }
                        val ret = WhisperNative.transcribe(nativeCtx, chunk, lang.code, prompt, threads, listener)
                        kotlin.coroutines.coroutineContext.ensureActive()
                        if (ret != 0) Log.w(TAG, "whisper_full が $ret を返しました")
                    }
                    offset = chunkStart + chunkMs
                    doneMs = offset
                    writeCache(key, mode, doneMs, complete = false, lines = lines)
                }
            }
            lines.sortBy { it.timeMs }
            writeCache(key, mode, doneMs, complete = true, lines = lines)
            emit(AsrJob.Stage.DONE, mode, 1f, if (lines.isEmpty()) "声を読み取れませんでした" else "完了(${lines.size}行)", lines.toList())
        } catch (e: CancellationException) {
            writeCache(key, mode, doneMs, complete = false, lines = lines)
            emit(AsrJob.Stage.CANCELLED, mode, 0f, "中止しました(続きから再開できます)", lines.toList())
        } catch (e: Throwable) {
            Log.w(TAG, "文字起こし失敗", e)
            if (lines.isNotEmpty()) writeCache(key, mode, doneMs, complete = false, lines = lines)
            emit(AsrJob.Stage.FAILED, mode, 0f, "読み取りに失敗しました:${e.message ?: e.javaClass.simpleName}", lines.toList())
        } finally {
            if (nativeCtx != 0L) WhisperNative.freeContext(nativeCtx)
            runCatching { wake?.let { if (it.isHeld) it.release() } }
        }
    }

    private fun promptFor(mode: AsrMode, lang: AsrLanguage): String = when {
        lang == AsrLanguage.AUTO -> ""
        mode == AsrMode.SONG && lang == AsrLanguage.JA -> "これは日本語の歌の歌詞です。"
        mode == AsrMode.SONG && lang == AsrLanguage.EN -> "These are the lyrics of a song."
        mode == AsrMode.SPEECH && lang == AsrLanguage.JA -> "こんにちは。今日は、よろしくお願いします。それでは、始めましょう。"
        mode == AsrMode.SPEECH && lang == AsrLanguage.EN -> "Hello, and welcome. Today, we will talk about this topic."
        else -> ""
    }

    private fun rms(a: FloatArray): Float {
        var s = 0.0
        val stepN = 4
        var i = 0
        while (i < a.size) { s += a[i] * a[i]; i += stepN }
        return sqrt(s / (a.size / stepN).coerceAtLeast(1)).toFloat()
    }

    /** 幻聴(「ご視聴ありがとうございました」など)や記号だけの行を除く */
    private fun clean(raw: String): String? {
        var t = raw.replace("�", "").replace("♪", "").replace("♫", "").trim()
        if (t.startsWith("- ")) t = t.substring(2).trim()
        if (t.isEmpty() || ONLY_SYMBOLS.matches(t) || BRACKET_ONLY.matches(t)) return null
        if (HALLUCINATIONS.any { t.contains(it, ignoreCase = true) }) return null
        return t
    }
}
