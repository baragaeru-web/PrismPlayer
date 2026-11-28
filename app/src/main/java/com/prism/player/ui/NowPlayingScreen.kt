package com.prism.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.prism.player.playback.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    vm: PlayerViewModel,
    settings: AppSettings,
    perms: PermissionState,
    requestMic: () -> Unit,
    onFullscreen: () -> Unit,
) {
    val now by vm.now.collectAsState()
    val mode by settings.nowMode.collectAsState()
    var showQueue by remember { mutableStateOf(false) }

    if (now.id == null) {
        EmptyMessage("再生中の曲はありません。\n「ライブラリ」か「フォルダ」から曲を選んでください。")
        return
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        // 表示切り替え
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val opts = listOf(
                "ジャケット" to Icons.Default.Album,
                "歌詞" to Icons.Default.Subtitles,
                "ビジュアライザー" to Icons.Default.GraphicEq,
            )
            opts.forEachIndexed { i, (label, icon) ->
                SegmentedButton(
                    selected = mode == i,
                    onClick = { settings.setNowMode(i) },
                    shape = SegmentedButtonDefaults.itemShape(i, opts.size),
                    icon = { Icon(icon, null, Modifier.size(18.dp)) },
                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp)) {
            when (mode) {
                0 -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Artwork(now.artwork, now.album.ifEmpty { now.title }, Modifier.fillMaxWidth(0.86f).aspectRatio(1f), RoundedCornerShape(20.dp))
                    Spacer(Modifier.height(16.dp))
                    LyricLineOverlay(vm, big = false)
                }
                1 -> LyricsPanel(vm, Modifier.fillMaxSize())
                else -> VisualizerPanel(vm, settings, perms, requestMic, onFullscreen, Modifier.fillMaxSize())
            }
        }

        // 曲情報
        Text(now.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(now.artist, now.album).filter { it.isNotBlank() }.joinToString(" — "),
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        SeekBar(vm)
        Controls(vm, onQueue = { showQueue = true })
        Spacer(Modifier.height(8.dp))
    }

    if (showQueue) {
        val sheet = rememberModalBottomSheetState()
        ModalBottomSheet(onDismissRequest = { showQueue = false }, sheetState = sheet, containerColor = Surface1) {
            QueueList(vm)
        }
    }
}

@Composable
private fun SeekBar(vm: PlayerViewModel) {
    val now by vm.now.collectAsState()
    val pos by vm.position.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = now.durationMs.coerceAtLeast(1L)
    val value = dragging ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    Slider(
        value = value,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { vm.seekTo((it * dur).toLong()) }
            dragging = null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(formatTime((value * dur).toLong()), style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.weight(1f))
        Text(formatTime(now.durationMs), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Controls(vm: PlayerViewModel, onQueue: () -> Unit) {
    val now by vm.now.collectAsState()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.toggleShuffle() }) {
            Icon(Icons.Default.Shuffle, "シャッフル", tint = if (now.shuffle) Accent else Color.White.copy(alpha = 0.6f))
        }
        IconButton(onClick = { vm.previous() }, modifier = Modifier.size(52.dp)) {
            Icon(Icons.Default.SkipPrevious, "前へ", Modifier.size(34.dp))
        }
        FilledIconButton(
            onClick = { vm.togglePlay() },
            modifier = Modifier.size(68.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent),
        ) {
            Icon(if (now.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "再生/一時停止", Modifier.size(38.dp))
        }
        IconButton(onClick = { vm.next() }, modifier = Modifier.size(52.dp)) {
            Icon(Icons.Default.SkipNext, "次へ", Modifier.size(34.dp))
        }
        IconButton(onClick = { vm.cycleRepeat() }) {
            Icon(
                if (now.repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                "リピート",
                tint = if (now.repeatMode != Player.REPEAT_MODE_OFF) Accent else Color.White.copy(alpha = 0.6f),
            )
        }
        IconButton(onClick = onQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "再生キュー") }
    }
}

@Composable
private fun QueueList(vm: PlayerViewModel) {
    val queue by vm.queue.collectAsState()
    val now by vm.now.collectAsState()
    val state = rememberLazyListState()
    LaunchedEffect(Unit) { if (now.queueIndex in queue.indices) state.scrollToItem(now.queueIndex) }
    Text(
        "再生キュー(${queue.size}曲)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
    LazyColumn(state = state, modifier = Modifier.fillMaxWidth().height(480.dp)) {
        itemsIndexed(queue) { i, s ->
            val playing = i == now.queueIndex
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.jumpTo(i) }
                    .background(if (playing) Accent.copy(alpha = 0.15f) else Color.Transparent)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}", modifier = Modifier.width(36.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) Accent else Color.White, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal)
                    Text(s.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
