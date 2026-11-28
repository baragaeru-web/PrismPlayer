package com.prism.player.library

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 音楽ライブラリ。3つの入手経路をまとめる。
 *  1. MediaStore(端末内の音楽を自動検出)
 *  2. ユーザーが追加したフォルダ(SAFで再帰スキャン。同じフォルダの .lrc も拾う)
 *  3. 個別に選んだファイル
 */
class MusicLibrary private constructor(context: Context) {

    companion object {
        private const val TAG = "MusicLibrary"
        @Volatile private var instance: MusicLibrary? = null
        fun get(context: Context): MusicLibrary =
            instance ?: synchronized(this) {
                instance ?: MusicLibrary(context.applicationContext).also { instance = it }
            }
    }

    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _folders = MutableStateFlow(loadFolders())
    val folders: StateFlow<List<Uri>> = _folders.asStateFlow()

    /** ファイル名(拡張子なし・小文字) → .lrc の Uri。追加フォルダ内の全 .lrc */
    private val lrcIndex = ConcurrentHashMap<String, Uri>()
    private val byId = ConcurrentHashMap<String, Song>()

    fun find(id: String?): Song? = id?.let { byId[it] }

    fun findLrcByName(baseName: String): Uri? = lrcIndex[baseName.lowercase()]

    // ---------------------------------------------------------------- 公開API

    suspend fun refresh(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            _scanning.value = true
            try {
                val store = queryMediaStore()
                val byFileName = HashMap<String, Int>()
                val result = store.toMutableList()
                result.forEachIndexed { i, s -> byFileName[s.fileName.lowercase()] = i }

                lrcIndex.clear()
                for (tree in _folders.value) {
                    val found = runCatching { scanTree(tree) }.getOrElse {
                        Log.w(TAG, "フォルダをスキャンできません: $tree", it); emptyList()
                    }
                    for (s in found) {
                        val idx = byFileName[s.fileName.lowercase()]
                        if (idx != null) {
                            // MediaStore にもある曲 → 重複させず、歌詞ファイルだけ紐付け
                            if (s.siblingLrc != null) result[idx] = result[idx].copy(siblingLrc = s.siblingLrc)
                        } else {
                            byFileName[s.fileName.lowercase()] = result.size
                            result += s
                        }
                    }
                }

                val picked = loadPickedUris().mapNotNull { uri ->
                    runCatching { readSingle(uri, Song.Source.PICKED) }.getOrNull()
                }
                result += picked.filter { p -> result.none { it.id == p.id } }

                byId.clear()
                result.forEach { byId[it.id] = it }
                _songs.value = result.sortedBy { it.title.lowercase() }
            } finally {
                _scanning.value = false
            }
        }
    }

    suspend fun addFolder(tree: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (tree !in _folders.value) {
            _folders.value = _folders.value + tree
            saveFolders()
        }
        refresh()
    }

    suspend fun removeFolder(tree: Uri) {
        _folders.value = _folders.value - tree
        saveFolders()
        runCatching {
            ctx.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        refresh()
    }

    /** 個別に選んだファイル(またはファイルマネージャーから「開く」)を追加 */
    suspend fun addFiles(uris: List<Uri>, persist: Boolean = true): List<Song> = withContext(Dispatchers.IO) {
        val added = uris.mapNotNull { uri ->
            if (persist) runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            byId[uri.toString()] ?: runCatching { readSingle(uri, Song.Source.PICKED) }.getOrNull()
        }
        if (persist) {
            val set = loadPickedUris().map { it.toString() }.toMutableSet()
            added.forEach { set += it.id }
            prefs.edit().putStringSet("picked", set).apply()
        }
        added.forEach { byId[it.id] = it }
        val current = _songs.value
        _songs.value = (current + added.filter { a -> current.none { it.id == a.id } })
            .sortedBy { it.title.lowercase() }
        added
    }

    // ---------------------------------------------------------------- MediaStore

    @Suppress("DEPRECATION")
    private fun queryMediaStore(): List<Song> {
        val collection = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val proj = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.TRACK,
        )
        // 着信音・通知音・アラームは除外。IS_MUSIC が立っていない曲も30秒以上なら拾う
        val sel = "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= 30000)" +
            " AND ${MediaStore.Audio.Media.IS_RINGTONE} = 0" +
            " AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0" +
            " AND ${MediaStore.Audio.Media.IS_ALARM} = 0"

        val out = ArrayList<Song>()
        try {
            ctx.contentResolver.query(collection, proj, sel, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iAlbumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iData = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val iTrack = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: ""
                    val artist = c.getString(iArtist)
                    out += Song(
                        uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                        title = c.getString(iTitle)?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.'),
                        artist = if (artist.isNullOrBlank() || artist == MediaStore.UNKNOWN_STRING) "不明なアーティスト" else artist,
                        album = c.getString(iAlbum) ?: "",
                        durationMs = c.getLong(iDur),
                        path = c.getString(iData),
                        fileName = name,
                        mimeType = c.getString(iMime),
                        albumId = c.getLong(iAlbumId),
                        trackNo = c.getInt(iTrack) % 1000,
                        source = Song.Source.MEDIA_STORE,
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "音楽へのアクセス権限がありません", e)
        }
        return out
    }

    // ---------------------------------------------------------------- フォルダ (SAF)

    private fun scanTree(tree: Uri): List<Song> {
        val cr = ctx.contentResolver
        val out = ArrayList<Song>()
        val stack = ArrayDeque<String>()
        stack.add(DocumentsContract.getTreeDocumentId(tree))
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        while (stack.isNotEmpty()) {
            val parentId = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val audio = ArrayList<Pair<String, Uri>>()
            val lrcHere = HashMap<String, Uri>()
            // (inline ラムダ内で continue を使えない Kotlin バージョンに配慮して use{} を使わない)
            val c = cr.query(children, proj, null, null, null)
            if (c != null) {
                try {
                    while (c.moveToNext()) {
                        val docId = c.getString(0)
                        val name = c.getString(1) ?: ""
                        val mime = c.getString(2)
                        if (name.isEmpty()) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (!name.startsWith(".")) stack.add(docId)
                            continue
                        }
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                        val lower = name.lowercase()
                        if (lower.endsWith(".lrc")) {
                            val base = name.substringBeforeLast('.').lowercase()
                            lrcHere[base] = docUri
                            lrcIndex[base] = docUri
                        } else if (Formats.isAudio(name)) {
                            audio.add(name to docUri)
                        }
                    }
                } finally {
                    c.close()
                }
            }
            for ((name, uri) in audio) {
                val base = name.substringBeforeLast('.').lowercase()
                val s = readSingle(uri, Song.Source.FOLDER, knownName = name)
                out += s.copy(siblingLrc = lrcHere[base])
            }
        }
        return out
    }

    // ---------------------------------------------------------------- 単体ファイル

    fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment ?: "audio"
        return runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
    }

    /** 一覧には加えず、ID検索用にだけ登録する(フォルダ再生・ファイル再生の曲で歌詞を引けるように) */
    fun register(songs: List<Song>) { songs.forEach { byId[it.id] = it } }

    fun readSingle(
        uri: Uri,
        source: Song.Source,
        knownName: String? = null,
        path: String? = null,
        siblingLrc: Uri? = null,
    ): Song {
        val name = knownName ?: displayName(uri)
        val base = name.substringBeforeLast('.')
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var duration = 0L
        var mime: String? = null
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            mime = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        } catch (_: Exception) {
            // 端末のリトリーバーが読めない形式でも ExoPlayer なら再生できることがある
        } finally {
            runCatching { mmr.release() }
        }
        // タグが無いとき「アーティスト - 曲名.mp3」形式ならそこから推測
        if (title.isNullOrBlank() && base.contains(" - ")) {
            artist = artist ?: base.substringBefore(" - ").trim()
            title = base.substringAfter(" - ").trim()
        }
        return Song(
            uri = uri,
            title = title?.takeIf { it.isNotBlank() } ?: base,
            artist = artist?.takeIf { it.isNotBlank() } ?: "不明なアーティスト",
            album = album ?: "",
            durationMs = duration,
            fileName = name,
            mimeType = mime,
            path = path,
            siblingLrc = siblingLrc,
            source = source,
        )
    }

    // ---------------------------------------------------------------- 永続化

    private fun loadFolders(): List<Uri> =
        (prefs.getStringSet("folders", emptySet()) ?: emptySet()).map(Uri::parse)

    private fun saveFolders() {
        prefs.edit().putStringSet("folders", _folders.value.map { it.toString() }.toSet()).apply()
    }

    private fun loadPickedUris(): List<Uri> =
        (prefs.getStringSet("picked", emptySet()) ?: emptySet()).map(Uri::parse)
}
