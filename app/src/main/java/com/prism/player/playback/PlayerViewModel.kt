package com.prism.player.playback

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.prism.player.library.BrowserEntry
import com.prism.player.library.FileBrowser
import com.prism.player.library.MusicLibrary
import com.prism.player.library.Place
import com.prism.player.library.Song
import com.prism.player.lyrics.Lyrics
import com.prism.player.lyrics.LyricsRepository
import com.prism.player.lyrics.asr.AsrJob
import com.prism.player.lyrics.asr.AsrMode
import com.prism.player.lyrics.asr.Transcriber
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class NowPlaying(
    val id: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artwork: ByteArray? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queueIndex: Int = 0,
    val queueSize: Int = 0,
)

sealed interface LyricsState {
    data object None : LyricsState
    data object Loading : LyricsState
    data class Loaded(val lyrics: Lyrics) : LyricsState
    data class NotFound(val message: String) : LyricsState
}

class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    val library = MusicLibrary.get(app)
    val lyricsRepo = LyricsRepository(app)
    val browser = FileBrowser(app)
    /** 曲の音声から歌詞・話の内容を読み取る(Whisper) */
    val transcriber = Transcriber.get(app)

    /** フォルダ読み込み中の表示("読み込み中 12/80" など)。null なら非表示 */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _lyrics = MutableStateFlow<LyricsState>(LyricsState.None)
    val lyrics: StateFlow<LyricsState> = _lyrics.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var lyricsJob: Job? = null
    /** ユーザーが中止した曲(自動では再開しない) */
    private val userCancelled = mutableSetOf<String>()
    private var lyricsFor: String? = null
    private var pendingPlay: (() -> Unit)? = null

    init {
        connect()
        // AIの読み取りが終わったら、その曲を再生中なら歌詞を読み込み直す
        viewModelScope.launch {
            transcriber.state.filterNotNull()
                .distinctUntilChangedBy { it.key to it.stage }
                .collect { job ->
                    val finished = job.stage == AsrJob.Stage.DONE || job.stage == AsrJob.Stage.CANCELLED
                    if (job.stage == AsrJob.Stage.CANCELLED) userCancelled += job.key
                    if (finished && job.key == _now.value.id) {
                        lyricsFor = null
                        loadLyrics(job.key)
                        if (job.stage == AsrJob.Stage.DONE && job.lines.isEmpty()) _messages.tryEmit("声を読み取れませんでした")
                    }
                    if (job.stage == AsrJob.Stage.FAILED) _messages.tryEmit(job.detail)
                }
        }
        viewModelScope.launch {
            while (isActive) {
                controller?.let { _position.value = it.currentPosition.coerceAtLeast(0L) }
                delay(80)
            }
        }
    }

    private fun connect() {
        val ctx = getApplication<Application>()
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            syncState()
            pendingPlay?.invoke()
            pendingPlay = null
        }, ContextCompat.getMainExecutor(ctx))
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = syncState()

        override fun onPlayerError(error: PlaybackException) {
            val name = _now.value.title.ifEmpty { "この曲" }
            _messages.tryEmit("「$name」を再生できません(${error.errorCodeName})。この端末が対応していない形式の可能性があります。")
            controller?.let {
                if (it.hasNextMediaItem()) {
                    it.seekToNextMediaItem(); it.prepare(); it.play()
                }
            }
        }
    }

    private fun syncState() {
        val c = controller ?: return
        val md = c.mediaMetadata
        val id = c.currentMediaItem?.mediaId
        val song = library.find(id) ?: _queue.value.firstOrNull { it.id == id }
        _now.value = NowPlaying(
            id = id,
            title = md.title?.toString() ?: song?.title ?: "",
            artist = md.artist?.toString() ?: song?.artist ?: "",
            album = md.albumTitle?.toString() ?: song?.album ?: "",
            artwork = md.artworkData,
            isPlaying = c.isPlaying,
            durationMs = c.duration.takeIf { it > 0 } ?: song?.durationMs ?: 0L,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queueIndex = c.currentMediaItemIndex,
            queueSize = c.mediaItemCount,
        )
        if (id != null && id != lyricsFor) loadLyrics(id)
    }

    // ------------------------------------------------------------------ 操作

    private fun Song.toMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album.ifEmpty { null })
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .build()
            )
            .build()

    fun play(songs: List<Song>, startIndex: Int, shuffle: Boolean? = null) {
        if (songs.isEmpty()) return
        _queue.value = songs
        val action = {
            val c = controller!!
            if (shuffle != null) c.shuffleModeEnabled = shuffle
            c.setMediaItems(songs.map { it.toMediaItem() }, startIndex.coerceIn(0, songs.lastIndex), 0L)
            c.prepare()
            c.play()
        }
        if (controller == null) pendingPlay = action else action()
    }

    fun playUris(uris: List<Uri>) {
        viewModelScope.launch {
            val songs = library.addFiles(uris, persist = false)
            play(songs, 0)
        }
    }

    // ------------------------------------------------------------------ フォルダ再生 / ファイル再生

    /** フォルダを丸ごと再生 */
    fun playFolder(place: Place, recursive: Boolean, shuffle: Boolean) {
        viewModelScope.launch {
            _busy.value = "「${place.name}」を読み込み中…"
            val songs = browser.collectSongs(place, recursive) { done, total ->
                _busy.value = "「${place.name}」を読み込み中… $done/$total"
            }
            _busy.value = null
            if (songs.isEmpty()) {
                _messages.tryEmit(if (recursive) "このフォルダ(サブフォルダ含む)に音楽ファイルがありません" else "このフォルダに音楽ファイルがありません")
                return@launch
            }
            val start = if (shuffle) songs.indices.random() else 0
            play(songs, start, shuffle)
            _messages.tryEmit("フォルダ再生:${place.name}(${songs.size}曲)")
        }
    }

    /** フォルダ内のファイルをタップ → そのフォルダの曲を、タップした曲から再生 */
    fun playFolderFrom(entries: List<BrowserEntry>, tapped: BrowserEntry) {
        val files = entries.filter { !it.isDir }
        viewModelScope.launch {
            _busy.value = "読み込み中…"
            val songs = browser.entriesToSongs(files) { d, t -> _busy.value = "読み込み中… $d/$t" }
            _busy.value = null
            val idx = songs.indexOfFirst { it.uri == tapped.uri }.coerceAtLeast(0)
            play(songs, idx, shuffle = false)
        }
    }

    /** このファイルだけを再生(キューを置き換える) */
    fun playSingleFile(entry: BrowserEntry) {
        viewModelScope.launch {
            val songs = browser.entriesToSongs(listOf(entry))
            play(songs, 0, shuffle = false)
        }
    }

    fun enqueueFile(entry: BrowserEntry, playNext: Boolean) {
        viewModelScope.launch {
            browser.entriesToSongs(listOf(entry)).firstOrNull()?.let { addToQueue(it, playNext) }
        }
    }

    fun enqueueFolder(place: Place, recursive: Boolean) {
        viewModelScope.launch {
            _busy.value = "「${place.name}」を読み込み中…"
            val songs = browser.collectSongs(place, recursive)
            _busy.value = null
            if (controller?.mediaItemCount == 0) { play(songs, 0); return@launch }
            songs.forEach { addToQueue(it, playNext = false, quiet = true) }
            _messages.tryEmit("キューに${songs.size}曲追加しました")
        }
    }

    fun addToQueue(song: Song, playNext: Boolean, quiet: Boolean = false) {
        val c = controller ?: return
        val item = song.toMediaItem()
        val q = _queue.value.toMutableList()
        if (playNext && c.mediaItemCount > 0) {
            val at = c.currentMediaItemIndex + 1
            c.addMediaItem(at, item)
            q.add(at.coerceAtMost(q.size), song)
        } else {
            c.addMediaItem(item)
            q += song
        }
        _queue.value = q
        if (c.mediaItemCount == 1) { c.prepare(); c.play() }
        if (!quiet) _messages.tryEmit(if (playNext) "次に再生:${song.title}" else "キューに追加:${song.title}")
    }

    fun jumpTo(index: Int) = controller?.let { it.seekTo(index, 0L); it.play() }
    fun togglePlay() = controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
    fun next() = controller?.seekToNext()
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) = controller?.seekTo(ms)
    fun toggleShuffle() = controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = controller?.let {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // ------------------------------------------------------------------ 歌詞

    private fun currentSong(): Song? {
        val id = _now.value.id ?: return null
        return library.find(id) ?: _queue.value.firstOrNull { it.id == id }
    }

    private fun loadLyrics(id: String, forceOnline: Boolean = false) {
        lyricsFor = id
        lyricsJob?.cancel()
        val song = library.find(id) ?: _queue.value.firstOrNull { it.id == id }
        val n = _now.value
        lyricsJob = viewModelScope.launch {
            _lyrics.value = LyricsState.Loading
            val result = lyricsRepo.find(
                song = song,
                uri = song?.uri,
                title = n.title,
                artist = n.artist,
                album = n.album,
                durationMs = n.durationMs,
                forceOnline = forceOnline,
            )
            if (lyricsFor != id) return@launch
            _lyrics.value = if (result != null) LyricsState.Loaded(result)
            else LyricsState.NotFound(
                if (lyricsRepo.onlineEnabled) "歌詞が見つかりませんでした" else "歌詞が見つかりません(オンライン検索はオフ)"
            )
            // 見つからない(または途中まで)なら、曲の音声からAIで自動的に読み取る
            if (song != null && (result == null || result.partial) && canAutoTranscribe() && id !in userCancelled) {
                val mode = transcriber.guessMode(song, n.durationMs)
                transcriber.start(song, mode)
            }
        }
    }

    private fun canAutoTranscribe(): Boolean =
        transcriber.auto.value && transcriber.isSupported && transcriber.modelReady() && !transcriber.isRunning()

    /** 再生中の曲の推定モード(長い = 講演・ラジオ) */
    fun guessAsrMode(): AsrMode = transcriber.guessMode(currentSong(), _now.value.durationMs)

    /** AIで読み取りを始める。restart = true なら保存済みの結果を捨てて最初から */
    fun startTranscribe(mode: AsrMode, restart: Boolean = false) {
        val song = currentSong() ?: return
        if (!transcriber.isSupported) {
            _messages.tryEmit("この端末では文字起こし機能を使えません"); return
        }
        userCancelled -= song.id
        transcriber.start(song, mode, restart)
    }

    fun cancelTranscribe() = transcriber.cancel()

    fun searchLyricsOnline() {
        _now.value.id?.let { loadLyrics(it, forceOnline = true) }
    }

    fun loadLrcFile(uri: Uri) {
        val song = currentSong() ?: return
        viewModelScope.launch {
            val l = lyricsRepo.loadFromUri(uri)
            if (l == null) {
                _messages.tryEmit("歌詞ファイルを読み込めませんでした")
            } else {
                lyricsRepo.remember(song, uri)
                _lyrics.value = LyricsState.Loaded(l)
            }
        }
    }

    /** 歌詞のタイミングを前後にずらす(ms) */
    fun shiftLyrics(deltaMs: Long) {
        val s = _lyrics.value as? LyricsState.Loaded ?: return
        _lyrics.value = LyricsState.Loaded(s.lyrics.copy(offsetMs = s.lyrics.offsetMs + deltaMs))
    }

    override fun onCleared() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onCleared()
    }
}
