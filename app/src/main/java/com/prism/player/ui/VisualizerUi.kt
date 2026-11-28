package com.prism.player.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.prism.player.playback.AudioSessionHolder
import com.prism.player.playback.PlayerViewModel
import com.prism.player.visualizer.Presets
import com.prism.player.visualizer.VisualizerView
import kotlinx.coroutines.delay

/** VisualizerView を Compose に埋め込む */
@Composable
fun VisualizerHost(presetId: Int, quality: Float, micGranted: Boolean, modifier: Modifier = Modifier) {
    val sessionId by AudioSessionHolder.id.collectAsState()
    AndroidView(
        factory = { VisualizerView(it) },
        update = { v ->
            v.quality = quality
            v.setPreset(Presets.byId(presetId))
            v.setAudioSession(sessionId, micGranted)
        },
        modifier = modifier.background(Color.Black),
    )
}

/**
 * 設定した時間が過ぎたら次のビジュアライザーへ切り替える(順番 or ランダム)。
 * 手動で切り替えたときはタイマーが最初からやり直しになる。
 * @return 次の切り替えまでの進み具合 0..1(オフのときは -1)
 */
@Composable
fun AutoCycleEffect(settings: AppSettings): Float {
    val enabled by settings.autoEnabled.collectAsState()
    val sec by settings.autoSeconds.collectAsState()
    val id by settings.presetId.collectAsState()
    var progress by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(enabled, sec, id) {
        if (!enabled) { progress = -1f; return@LaunchedEffect }
        val total = sec * 1000L
        val start = SystemClock.uptimeMillis()
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - start
            progress = (elapsed.toFloat() / total).coerceIn(0f, 1f)
            if (elapsed >= total) break
            delay(minOf(250L, total - elapsed))
        }
        settings.switchToNext()
    }
    return progress
}

/** 「30秒ごと・ランダム」のような短い説明 */
@Composable
fun autoSwitchLabel(settings: AppSettings): String {
    val sec by settings.autoSeconds.collectAsState()
    val order by settings.autoOrder.collectAsState()
    return "${formatSeconds(sec)}ごと・${order.label}"
}

fun formatSeconds(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return when {
        m == 0 -> "${s}秒"
        s == 0 -> "${m}分"
        else -> "${m}分${s}秒"
    }
}

private fun step(settings: AppSettings, delta: Int) {
    val n = Presets.all.size
    settings.setPreset(((settings.presetId.value + delta) % n + n) % n)
}

/** 左右スワイプでプリセット切り替え、タップでコールバック */
private fun Modifier.visualizerGestures(settings: AppSettings, onTap: () -> Unit): Modifier = this
    .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
    .pointerInput(Unit) {
        var acc = 0f
        detectHorizontalDragGestures(
            onDragStart = { acc = 0f },
            onDragEnd = {
                if (acc < -80f) step(settings, 1) else if (acc > 80f) step(settings, -1)
                acc = 0f
            },
        ) { _, d -> acc += d }
    }

/** 再生画面に埋め込むビジュアライザー */
@Composable
fun VisualizerPanel(
    vm: PlayerViewModel,
    settings: AppSettings,
    perms: PermissionState,
    requestMic: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presetId by settings.presetId.collectAsState()
    val quality by settings.quality.collectAsState()
    val overlay by settings.lyricsOverlay.collectAsState()
    var picker by remember { mutableStateOf(false) }
    var autoSheet by remember { mutableStateOf(false) }
    val preset = Presets.byId(presetId)
    val autoProgress = AutoCycleEffect(settings)
    val autoLabel = autoSwitchLabel(settings)

    Box(modifier.clip(RoundedCornerShape(18.dp))) {
        VisualizerHost(presetId, quality, perms.mic, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().visualizerGestures(settings) { picker = true })

        if (overlay) LyricLineOverlay(vm, Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp), big = false)

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.35f))) {
            if (autoProgress >= 0f) LinearProgressIndicator(
                progress = { autoProgress },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Accent, trackColor = Color.Transparent,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { step(settings, -1) }) { Icon(Icons.Default.ChevronLeft, "前のビジュアライザー") }
                Column(Modifier.weight(1f).clickable { picker = true }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${preset.id + 1}. ${preset.name}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (autoProgress >= 0f) "${preset.category}・自動 $autoLabel" else preset.category,
                        style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f), maxLines = 1,
                    )
                }
                IconButton(onClick = { step(settings, 1) }) { Icon(Icons.Default.ChevronRight, "次のビジュアライザー") }
                IconButton(onClick = { autoSheet = true }) {
                    Icon(Icons.Default.Timer, "自動切り替え", tint = if (autoProgress >= 0f) Accent else Color.White)
                }
                IconButton(onClick = { picker = true }) { Icon(Icons.Default.Apps, "一覧から選ぶ") }
                IconButton(onClick = onFullscreen) { Icon(Icons.Default.Fullscreen, "全画面") }
            }
        }

        if (!perms.mic) MicBanner(requestMic, Modifier.align(Alignment.TopCenter))
    }
    if (picker) PresetPicker(settings) { picker = false }
    if (autoSheet) AutoSwitchSheet(settings) { autoSheet = false }
}

@Composable
private fun MicBanner(requestMic: () -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "今はデモ表示です。曲に合わせて動かすには「マイク」の許可が必要です(録音はしません。再生音の解析だけに使います)",
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f),
        )
        Button(onClick = requestMic, modifier = Modifier.padding(start = 8.dp)) { Text("許可") }
    }
}

/** 全画面ビジュアライザー。タップで操作ボタンを表示/非表示 */
@Composable
fun FullscreenVisualizer(
    vm: PlayerViewModel,
    settings: AppSettings,
    perms: PermissionState,
    requestMic: () -> Unit,
    onExit: () -> Unit,
) {
    val presetId by settings.presetId.collectAsState()
    val quality by settings.quality.collectAsState()
    val overlay by settings.lyricsOverlay.collectAsState()
    val now by vm.now.collectAsState()
    var controls by remember { mutableStateOf(true) }
    var picker by remember { mutableStateOf(false) }
    var autoSheet by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableFloatStateOf(0f) }
    val preset = Presets.byId(presetId)
    val autoProgress = AutoCycleEffect(settings)
    val autoLabel = autoSwitchLabel(settings)

    LaunchedEffect(controls, lastTouch) {
        if (controls) { delay(4000); controls = false }
    }
    // 切り替わったとき、操作ボタンが隠れていても名前を少しだけ表示
    var flashName by remember { mutableStateOf(false) }
    LaunchedEffect(presetId) { flashName = true; delay(2500); flashName = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VisualizerHost(presetId, quality, perms.mic, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().visualizerGestures(settings) { controls = !controls; lastTouch += 1f })

        if (overlay) LyricLineOverlay(vm, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (controls) 120.dp else 40.dp))

        if (!controls && flashName) Text(
            "${preset.id + 1}. ${preset.name}",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp)
                .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 6.dp),
        )

        if (controls) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).statusBarsPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit) { Icon(Icons.Default.Close, "閉じる") }
                Column(Modifier.weight(1f)) {
                    Text(now.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(now.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                IconButton(onClick = { autoSheet = true }) {
                    Icon(Icons.Default.Timer, "自動切り替え", tint = if (autoProgress >= 0f) Accent else Color.White)
                }
                IconButton(onClick = { picker = true }) { Icon(Icons.Default.Apps, "一覧") }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).navigationBarsPadding().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { step(settings, -1); lastTouch += 1f }) { Icon(Icons.Default.ChevronLeft, null) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${preset.id + 1}/100  ${preset.name}", textAlign = TextAlign.Center, maxLines = 1)
                        if (autoProgress >= 0f) Text("自動 $autoLabel", style = MaterialTheme.typography.labelSmall, color = Accent)
                    }
                    IconButton(onClick = { step(settings, 1); lastTouch += 1f }) { Icon(Icons.Default.ChevronRight, null) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    IconButton(onClick = { vm.previous() }) { Icon(Icons.Default.SkipPrevious, "前の曲") }
                    IconButton(onClick = { vm.togglePlay() }) { Icon(if (now.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "再生/一時停止") }
                    IconButton(onClick = { vm.next() }) { Icon(Icons.Default.SkipNext, "次の曲") }
                }
            }
            if (!perms.mic) MicBanner(requestMic, Modifier.align(Alignment.Center))
        }
    }
    if (picker) PresetPicker(settings) { picker = false }
    if (autoSheet) AutoSwitchSheet(settings) { autoSheet = false }
}

/** 100種類から選ぶシート(カテゴリ・お気に入りで絞り込み) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetPicker(settings: AppSettings, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val current by settings.presetId.collectAsState()
    val favs by settings.favorites.collectAsState()
    var cat by remember { mutableStateOf<String?>(null) }
    var favOnly by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Surface1) {
        Text(
            "ビジュアライザー(100種類)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(selected = cat == null && !favOnly, onClick = { cat = null; favOnly = false }, label = { Text("すべて") })
            FilterChip(selected = favOnly, onClick = { favOnly = !favOnly; cat = null }, label = { Text("★お気に入り") })
            for (c in Presets.categories) {
                FilterChip(selected = cat == c, onClick = { cat = c; favOnly = false }, label = { Text(c) })
            }
        }
        val list = Presets.all.filter { (cat == null || it.category == cat) && (!favOnly || it.id in favs) }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxWidth().height(520.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(list, key = { it.id }) { p ->
                val selected = p.id == current
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Accent.copy(alpha = 0.3f) else Surface2)
                        .clickable { settings.setPreset(p.id) }
                        .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(p.style.palette.color(0.3f))))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text("${p.id + 1}. ${p.name}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        Text(p.category + "・" + p.style.palette.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { settings.toggleFavorite(p.id) }, modifier = Modifier.size(36.dp)) {
                        Icon(if (p.id in favs) Icons.Default.Star else Icons.Default.StarBorder, "お気に入り", tint = if (p.id in favs) Accent else Color.Gray)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
