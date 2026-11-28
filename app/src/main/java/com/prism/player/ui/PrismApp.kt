package com.prism.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.player.playback.PlayerViewModel

data class PermissionState(
    val audio: Boolean = false,
    val mic: Boolean = false,
    val allFiles: Boolean = false,
)

@Composable
fun PrismApp(
    vm: PlayerViewModel,
    settings: AppSettings,
    perms: PermissionState,
    requestAudio: () -> Unit,
    requestMic: () -> Unit,
    requestAllFiles: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var fullscreenVis by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val now by vm.now.collectAsState()
    val busy by vm.busy.collectAsState()

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    if (fullscreenVis) {
        BackHandler { fullscreenVis = false }
        FullscreenVisualizer(vm, settings, perms, requestMic, onExit = { fullscreenVis = false })
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                if (tab != 2 && now.id != null) MiniPlayer(vm) { tab = 2 }
                NavigationBar(containerColor = Surface1) {
                    val items = listOf(
                        Triple("ライブラリ", Icons.Default.LibraryMusic, 0),
                        Triple("フォルダ", Icons.Default.Folder, 1),
                        Triple("再生中", Icons.Default.GraphicEq, 2),
                        Triple("設定", Icons.Default.Settings, 3),
                    )
                    for ((label, icon, idx) in items) {
                        NavigationBarItem(
                            selected = tab == idx,
                            onClick = { tab = idx },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            when (tab) {
                0 -> LibraryScreen(vm, perms, requestAudio)
                1 -> FolderScreen(vm, perms, requestAudio, requestAllFiles)
                2 -> NowPlayingScreen(vm, settings, perms, requestMic, onFullscreen = { fullscreenVis = true })
                else -> SettingsScreen(vm, settings, perms, requestMic, requestAllFiles)
            }
            busy?.let { msg ->
                Card(
                    Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Surface2),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(msg, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniPlayer(vm: PlayerViewModel, onOpen: () -> Unit) {
    val now by vm.now.collectAsState()
    val pos by vm.position.collectAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .background(Surface2)
            .clickable(onClick = onOpen)
    ) {
        LinearProgressIndicator(
            progress = { if (now.durationMs > 0) (pos.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp),
        )
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(now.artwork, now.title, Modifier.size(42.dp), RoundedCornerShape(8.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(now.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { vm.togglePlay() }) {
                Icon(if (now.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "再生/一時停止")
            }
            IconButton(onClick = { vm.next() }) { Icon(Icons.Default.SkipNext, contentDescription = "次へ") }
        }
    }
}
