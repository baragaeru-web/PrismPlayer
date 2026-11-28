package com.prism.player.lyrics

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.prism.player.library.MusicLibrary
import com.prism.player.library.Song
import com.prism.player.lyrics.asr.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 歌詞を探す順番:
 *  1. 手動で指定した .lrc
 *  2. 曲と同じフォルダにある同名の .lrc(フォルダ再生・追加フォルダ・全ファイルアクセス時)
 *  3. 追加フォルダ内の同名 .lrc
 *  4. ファイルに埋め込まれた歌詞(ID3 / FLAC / OGG / M4A)
 *  5. 以前ネットから取得したキャッシュ
 *  6. 以前AIで読み取った結果
 *  7. オンライン検索(LRCLIB、設定でオフにできる)
 *  (それでも無ければ PlayerViewModel が AI での読み取りを始める)
 */
class LyricsRepository(context: Context) {

    companion object { private const val TAG = "Lyrics" }

    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
    private val library = MusicLibrary.get(ctx)
    private val cacheDir = File(ctx.filesDir, "lyrics").apply { mkdirs() }

    var onlineEnabled: Boolean
        get() = prefs.getBoolean("online", true)
        set(v) { prefs.edit().putBoolean("online", v).apply() }

    suspend fun find(
        song: Song?,
        uri: Uri?,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        forceOnline: Boolean = false,
    ): Lyrics? = withContext(Dispatchers.IO) {
        val key = song?.id ?: uri?.toString() ?: "$artist/$title"

        if (forceOnline) {
            fetchOnline(title, artist, album, durationMs)?.let { (text, l) ->
                saveCache(key, text); return@withContext l
            }
        }

        // 1. 手動指定
        prefs.getString("manual:$key", null)?.let { loadFromUriBlocking(Uri.parse(it), "指定した歌詞ファイル") }
            ?.let { return@withContext it }

        // 2. 同じフォルダ
        song?.siblingLrc?.let { loadFromUriBlocking(it, "LRCファイル") }?.let { return@withContext it }
        song?.path?.let { path ->
            val f = File(path)
            val base = f.nameWithoutExtension
            listOf("$base.lrc", "$base.LRC", "$base.txt")
                .map { File(f.parentFile, it) }
                .firstOrNull { runCatching { it.canRead() }.getOrDefault(false) }
                ?.let { runCatching { LrcParser.parse(TextDecoder.decodeAuto(it.readBytes()), "LRCファイル") }.getOrNull() }
        }?.let { return@withContext it }

        // 3. 追加フォルダの .lrc 索引
        song?.let { library.findLrcByName(it.baseName) }
            ?.let { loadFromUriBlocking(it, "LRCファイル") }
            ?.let { return@withContext it }

        // 4. 埋め込み
        val target = song?.uri ?: uri
        target?.let { EmbeddedLyricsReader.read(ctx, it) }?.let { return@withContext it }

        // 5. キャッシュ
        loadCache(key)?.let { return@withContext it }

        // 6. 以前AIで読み取った結果(歌詞・文字起こし)
        Transcriber.get(ctx).cached(key)?.let { return@withContext it }

        // 7. オンライン
        if (onlineEnabled && !forceOnline && title.isNotBlank()) {
            fetchOnline(title, artist, album, durationMs)?.let { (text, l) ->
                saveCache(key, text); return@withContext l
            }
        }
        null
    }

    suspend fun loadFromUri(uri: Uri): Lyrics? = withContext(Dispatchers.IO) {
        loadFromUriBlocking(uri, "指定した歌詞ファイル")
    }

    private fun loadFromUriBlocking(uri: Uri, label: String): Lyrics? = runCatching {
        val bytes = if (uri.scheme == "file") File(uri.path!!).readBytes()
        else ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        LrcParser.parse(TextDecoder.decodeAuto(bytes), label)
    }.onFailure { Log.w(TAG, "歌詞を読めません: $uri", it) }.getOrNull()

    /** 手動で選んだ .lrc を曲に紐付けて記憶 */
    fun remember(song: Song, lrc: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(lrc, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.edit().putString("manual:${song.id}", lrc.toString()).apply()
    }

    // ------------------------------------------------------------------ キャッシュ

    private fun cacheFile(key: String): File {
        val md = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return File(cacheDir, md.joinToString("") { "%02x".format(it) } + ".lrc")
    }

    private fun saveCache(key: String, text: String) = runCatching { cacheFile(key).writeText(text) }

    private fun loadCache(key: String): Lyrics? {
        val f = cacheFile(key)
        if (!f.exists()) return null
        return LrcParser.parse(f.readText(), "LRCLIB(保存済み)")
    }

    // ------------------------------------------------------------------ LRCLIB

    /** @return (保存用テキスト, 歌詞) */
    private fun fetchOnline(title: String, artist: String, album: String, durationMs: Long): Pair<String, Lyrics>? {
        val cleanTitle = cleanup(title)
        val cleanArtist = if (artist.startsWith("不明")) "" else artist
        val sec = (durationMs / 1000).toInt()

        // まず完全一致 API
        if (cleanArtist.isNotEmpty() && sec > 0) {
            val q = "track_name=${enc(cleanTitle)}&artist_name=${enc(cleanArtist)}" +
                (if (album.isNotBlank()) "&album_name=${enc(album)}" else "") + "&duration=$sec"
            httpGet("https://lrclib.net/api/get?$q")?.let { body ->
                pick(JSONObject(body))?.let { return it }
            }
        }

        // 見つからなければ検索 API で一番近いものを選ぶ
        val q = if (cleanArtist.isNotEmpty())
            "track_name=${enc(cleanTitle)}&artist_name=${enc(cleanArtist)}"
        else "q=${enc(cleanTitle)}"
        val body = httpGet("https://lrclib.net/api/search?$q") ?: return null
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return null
        val candidates = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { !it.optBoolean("instrumental", false) }
            .sortedWith(
                compareByDescending<JSONObject> { !it.isNull("syncedLyrics") && it.optString("syncedLyrics").isNotBlank() }
                    .thenBy { if (sec > 0) kotlin.math.abs(it.optDouble("duration", 0.0) - sec) else 0.0 }
            )
        for (c in candidates) {
            if (sec > 0 && kotlin.math.abs(c.optDouble("duration", sec.toDouble()) - sec) > 8) continue
            pick(c)?.let { return it }
        }
        return null
    }

    private fun pick(o: JSONObject): Pair<String, Lyrics>? {
        val synced = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics")
        if (synced.isNotBlank()) LrcParser.parse(synced, "LRCLIB")?.let { return synced to it }
        val plain = if (o.isNull("plainLyrics")) "" else o.optString("plainLyrics")
        if (plain.isNotBlank()) LrcParser.parse(plain, "LRCLIB")?.let { return plain to it }
        return null
    }

    /** 「曲名 (Remastered 2011)」「曲名 [Live]」などの付加情報を外す */
    private fun cleanup(t: String): String =
        t.replace(Regex("""\s*[(\[（【](?:[^)\]）】]*(?:remaster|live|ver\.?|version|edit|mix|instrumental|off vocal|tv size)[^)\]）】]*)[)\]）】]""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { t }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String): String? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "PrismPlayer/1.0 (Android music player)")
        try {
            if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }.onFailure { Log.i(TAG, "LRCLIB 取得失敗: ${it.message}") }.getOrNull()
}
