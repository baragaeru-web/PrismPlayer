package com.prism.player.library

import android.net.Uri

data class Song(
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    /** 実ファイルパス(MediaStore経由のときのみ。取れない場合は null) */
    val path: String? = null,
    /** 表示名(拡張子つきファイル名) */
    val fileName: String = "",
    val mimeType: String? = null,
    val albumId: Long = -1,
    val trackNo: Int = 0,
    /** フォルダ追加で見つかった、同じフォルダ内の .lrc */
    val siblingLrc: Uri? = null,
    val source: Source = Source.MEDIA_STORE,
) {
    enum class Source { MEDIA_STORE, FOLDER, PICKED }

    val id: String get() = uri.toString()

    val extension: String
        get() = fileName.substringAfterLast('.', "").lowercase()

    /** 拡張子を除いたファイル名(歌詞ファイル照合用) */
    val baseName: String
        get() = fileName.substringBeforeLast('.').ifEmpty { title }
}

object Formats {
    /** ExoPlayer(Media3)が標準で再生できる拡張子 */
    val AUDIO_EXTENSIONS = setOf(
        "mp3", "mp2", "m4a", "m4b", "aac", "adts", "mp4", "3gp", "3ga",
        "flac", "ogg", "oga", "opus", "wav", "wave", "amr", "awb",
        "mka", "webm", "mkv", "ts"
    )

    const val SUPPORTED_LABEL =
        "MP3 / AAC / M4A / ALAC※ / FLAC / OGG Vorbis / Opus / WAV / AMR / MKA / WebM / MPEG-TS"

    fun isAudio(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS
}
