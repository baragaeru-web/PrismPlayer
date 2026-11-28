package com.prism.player.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.player.lyrics.Lyrics
import com.prism.player.lyrics.asr.AsrJob
import com.prism.player.lyrics.asr.AsrMode
import com.prism.player.playback.LyricsState
import com.prism.player.playback.PlayerViewModel
import kotlin.math.max

/**
 * 今表示すべき歌詞。AIで読み取り中ならその途中結果、そうでなければ読み込んだ歌詞。
 */
@Composable
fun displayLyrics(vm: PlayerViewModel): Lyrics? {
    val state by vm.lyrics.collectAsState()
    val job by vm.transcriber.state.collectAsState()
    val now by vm.now.collectAsState()
    val j = job
    if (j != null && j.active && j.key == now.id && j.lines.isNotEmpty()) {
        return vm.transcriber.toLyrics(j.lines, j.mode, partial = true)
    }
    return (state as? LyricsState.Loaded)?.lyrics
}

/** 歌詞パネル(同期歌詞はカラオケ風に塗り、自動スクロール。行タップでその位置へ移動) */
@Composable
fun LyricsPanel(vm: PlayerViewModel, modifier: Modifier = Modifier) {
    val state by vm.lyrics.collectAsState()
    val now by vm.now.collectAsState()
    val job by vm.transcriber.state.collectAsState()
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }

    val pickLrc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.loadLrcFile(uri)
    }

    val activeJob = job?.takeIf { it.active && it.key == now.id }
    val shown = displayLyrics(vm)

    Column(modifier) {
        if (activeJob != null) TranscribeProgress(vm, activeJob)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                shown != null -> LyricsList(vm, shown, now.durationMs)
                activeJob != null -> EmptyMessage(
                    if (activeJob.mode == AsrMode.SONG) "読み取れた歌詞から順に表示されます" else "読み取れた部分から順に表示されます"
                )
                state == LyricsState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state is LyricsState.NotFound -> NotFoundView(vm, (state as LyricsState.NotFound).message, job?.takeIf { it.key == now.id })
                else -> EmptyMessage("曲を再生すると歌詞が表示されます")
            }
        }

        // ---- 下のバー
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                shown?.source ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                maxLines = 2,
            )
            if (shown != null && shown.synced && shown.kind == Lyrics.Kind.LYRICS && !shown.partial) {
                TextButton(onClick = { vm.shiftLyrics(-300) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("遅く") }
                Text("%+.1f秒".format(shown.offsetMs / 1000f), style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = { vm.shiftLyrics(300) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("早く") }
            }
            if (shown != null && shown.partial && activeJob == null) {
                TextButton(onClick = { vm.startTranscribe(if (shown.kind == Lyrics.Kind.TRANSCRIPT) AsrMode.SPEECH else AsrMode.SONG) }) {
                    Text("続きを読み取る")
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "歌詞のメニュー") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("ネットで歌詞を探す") }, leadingIcon = { Icon(Icons.Default.CloudDownload, null) },
                        onClick = { menu = false; vm.searchLyricsOnline() },
                    )
                    DropdownMenuItem(
                        text = { Text("LRCファイルを選ぶ") }, leadingIcon = { Icon(Icons.Default.LibraryAdd, null) },
                        onClick = { menu = false; pickLrc.launch(arrayOf("*/*")) },
                    )
                    DropdownMenuItem(
                        text = { Text("AIで歌詞を読み取る(最初から)") }, leadingIcon = { Icon(Icons.Default.MusicNote, null) },
                        onClick = { menu = false; vm.startTranscribe(AsrMode.SONG, restart = true) },
                    )
                    DropdownMenuItem(
                        text = { Text("AIで話を文字起こし(最初から)") }, leadingIcon = { Icon(Icons.Default.Mic, null) },
                        onClick = { menu = false; vm.startTranscribe(AsrMode.SPEECH, restart = true) },
                    )
                    if (shown != null) DropdownMenuItem(
                        text = { Text("テキストを共有・コピー") }, leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = {
                            menu = false
                            val body = shown.lines.joinToString("\n") { l ->
                                if (shown.synced) "[${formatTime(l.timeMs)}] ${l.text}" else l.text
                            }
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, now.title)
                                .putExtra(Intent.EXTRA_TEXT, now.title + "\n\n" + body)
                            ctx.startActivity(Intent.createChooser(send, "テキストを共有"))
                        },
                    )
                }
            }
        }
    }
}

/** AIで読み取り中の進み具合 */
@Composable
private fun TranscribeProgress(vm: PlayerViewModel, job: AsrJob) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.GraphicEq, null, tint = Accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(job.detail, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2)
            TextButton(onClick = { vm.cancelTranscribe() }) { Text("中止") }
        }
        if (job.stage == AsrJob.Stage.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
        Text(
            "端末内で処理しています。画面を消しても続きます(電池を使います)",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 歌詞が見つからないとき:AIでの読み取りを案内 */
@Composable
private fun NotFoundView(vm: PlayerViewModel, message: String, lastJob: AsrJob?) {
    val rec = vm.guessAsrMode()
    val model by vm.transcriber.model.collectAsState()
    val ready = vm.transcriber.modelReady()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text(message, style = MaterialTheme.typography.titleMedium)
        if (lastJob != null && (lastJob.stage == AsrJob.Stage.FAILED || lastJob.stage == AsrJob.Stage.DONE)) {
            Text(lastJob.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        if (!vm.transcriber.isSupported) {
            Text("この端末はAIでの読み取りに対応していません", style = MaterialTheme.typography.bodySmall)
        } else {
            Text(
                "曲の音声から、AIで直接文字を読み取れます。",
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
            val songBtn: @Composable () -> Unit = {
                Button(onClick = { vm.startTranscribe(AsrMode.SONG) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.MusicNote, null); Spacer(Modifier.width(6.dp)); Text("曲から歌詞を読み取る")
                }
            }
            val talkBtn: @Composable () -> Unit = {
                Button(onClick = { vm.startTranscribe(AsrMode.SPEECH) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Mic, null); Spacer(Modifier.width(6.dp)); Text("話している内容を文字起こし")
                }
            }
            // 長さから推測したほうを上に
            if (rec == AsrMode.SPEECH) { talkBtn(); songBtn() } else { songBtn(); talkBtn() }
            Text(
                (if (rec == AsrMode.SPEECH) "長いファイルなので、講演・ラジオとして文字起こしするのがおすすめです。" else "歌の場合は「曲から歌詞を読み取る」、講演・ラジオは「文字起こし」を選んでください。") +
                    (if (!ready) "\n初回のみAIモデル(${model.label}・約${model.sizeMb}MB)をダウンロードします。" else "") +
                    "\n処理はすべて端末内で行い、音声を外部に送りません。伴奏が大きい歌は聞き間違いが多くなります。",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        OutlinedButton(onClick = { vm.searchLyricsOnline() }) {
            Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(6.dp)); Text("もう一度ネットで探す")
        }
        Text(
            "曲と同じフォルダに同じ名前の .lrc を置いても表示できます",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun LyricsList(vm: PlayerViewModel, lyrics: Lyrics, durationMs: Long) {
    val pos by vm.position.collectAsState()
    val listState = rememberLazyListState()
    var manualUntil by remember { mutableLongStateOf(0L) }
    val userScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) manualUntil = System.currentTimeMillis() + 3500
                return Offset.Zero
            }
        }
    }
    val transcript = lyrics.kind == Lyrics.Kind.TRANSCRIPT
    val idx = lyrics.indexAt(pos)

    if (lyrics.synced) {
        LaunchedEffect(idx) {
            if (idx >= 0 && System.currentTimeMillis() > manualUntil) {
                val vh = listState.layoutInfo.viewportSize.height
                listState.animateScrollToItem(idx + 1, -(vh * (if (transcript) 0.3f else 0.38f)).toInt())
            }
        }
    } else {
        // 同期なし歌詞: 再生位置に合わせてゆっくりスクロール
        val frac = if (durationMs > 0) (pos.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val target = (frac * lyrics.lines.size).toInt()
        LaunchedEffect(target) {
            if (System.currentTimeMillis() > manualUntil) listState.animateScrollToItem(max(0, target - 3))
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(userScroll),
        horizontalAlignment = if (transcript) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        item { Spacer(Modifier.height(if (transcript) 60.dp else 160.dp)) }
        itemsIndexed(lyrics.lines) { i, line ->
            val active = i == idx
            val seek = Modifier.clickable(enabled = lyrics.synced) {
                manualUntil = 0L
                vm.seekTo(max(0L, line.timeMs - lyrics.offsetMs))
            }
            if (transcript) {
                // 講演・ラジオ:時刻つきの文章
                Row(Modifier.fillMaxWidth().then(seek).padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        formatTime(line.timeMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(56.dp).padding(top = 3.dp),
                    )
                    Text(
                        line.text,
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                        color = if (active) Color.White else Color.White.copy(alpha = if (i < idx) 0.55f else 0.75f),
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            } else {
                val passed = lyrics.synced && i < idx
                val baseStyle = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    fontSize = if (active) 24.sp else 20.sp,
                    lineHeight = 32.sp,
                )
                val style = if (active) {
                    val p = lyrics.progressInLine(i, pos)
                    baseStyle.copy(
                        brush = Brush.horizontalGradient(
                            0f to Accent, p to Accent, (p + 0.001f).coerceAtMost(1f) to Color.White.copy(alpha = 0.6f), 1f to Color.White.copy(alpha = 0.6f)
                        )
                    )
                } else baseStyle.copy(color = if (!lyrics.synced) Color.White.copy(alpha = 0.85f) else if (passed) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.5f))

                Text(
                    text = line.text.ifBlank { "♪" },
                    style = style,
                    modifier = Modifier.fillMaxWidth().then(seek).padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
        item { Spacer(Modifier.height(240.dp)) }
    }
}

/** ビジュアライザーやジャケットの上に重ねる「今の1行」(文字起こしなら字幕のように) */
@Composable
fun LyricLineOverlay(vm: PlayerViewModel, modifier: Modifier = Modifier, big: Boolean = true) {
    val pos by vm.position.collectAsState()
    val lyrics = displayLyrics(vm) ?: return
    if (!lyrics.synced) return
    val idx = lyrics.indexAt(pos)
    val cur = lyrics.lines.getOrNull(idx)?.text.orEmpty()
    val next = lyrics.lines.getOrNull(idx + 1)?.text.orEmpty()
    val shadow = Shadow(Color.Black, Offset(0f, 2f), 12f)
    val transcript = lyrics.kind == Lyrics.Kind.TRANSCRIPT
    Column(modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (cur.isNotBlank()) {
            val p = if (transcript) 1f else lyrics.progressInLine(idx, pos)
            Text(
                cur,
                textAlign = TextAlign.Center,
                style = if (transcript) TextStyle(
                    color = Color.White,
                    fontSize = if (big) 20.sp else 15.sp,
                    fontWeight = FontWeight.Bold, shadow = shadow,
                ) else TextStyle(
                    brush = Brush.horizontalGradient(
                        0f to Accent, p to Accent, (p + 0.001f).coerceAtMost(1f) to Color.White, 1f to Color.White
                    ),
                    fontSize = if (big) 26.sp else 18.sp,
                    fontWeight = FontWeight.Bold, shadow = shadow,
                ),
            )
        }
        if (next.isNotBlank() && !transcript) Text(
            next, textAlign = TextAlign.Center,
            style = TextStyle(fontSize = if (big) 16.sp else 13.sp, color = Color.White.copy(alpha = 0.6f), shadow = shadow),
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
