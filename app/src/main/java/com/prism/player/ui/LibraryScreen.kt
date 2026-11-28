package com.prism.player.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prism.player.library.Song
import com.prism.player.playback.PlayerViewModel
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(vm: PlayerViewModel, perms: PermissionState, requestAudio: () -> Unit) {
    val songs by vm.library.songs.collectAsState()
    val scanning by vm.library.scanning.collectAsState()
    val now by vm.now.collectAsState()
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val added = vm.library.addFiles(uris, persist = true)
            vm.play(added, 0)
        }
    }

    BackHandler(enabled = group != null) { group = null }

    val filtered = remember(songs, query) {
        if (query.isBlank()) songs else {
            val q = query.trim().lowercase()
            songs.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() || q in it.fileName.lowercase() }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (group != null) IconButton(onClick = { group = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "戻る") }
            Text(group ?: "ライブラリ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { pickFiles.launch(arrayOf("audio/*", "application/ogg", "application/x-flac", "video/x-matroska", "video/webm", "video/mp4")) }) {
                Icon(Icons.Default.LibraryAdd, "ファイルを選んで再生")
            }
            IconButton(onClick = { scope.launch { vm.library.refresh() } }) { Icon(Icons.Default.Refresh, "再読み込み") }
        }
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (!perms.audio) {
            EmptyMessage("端末内の音楽を表示するには、音楽ファイルへのアクセスを許可してください") {
                Button(onClick = requestAudio) { Text("許可する") }
            }
            return@Column
        }

        OutlinedTextField(
            value = query, onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("曲名・アーティスト・アルバムで検索") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        )

        if (group == null) {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                listOf("曲", "アルバム", "アーティスト").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
        }

        if (songs.isEmpty() && !scanning) {
            EmptyMessage("曲が見つかりません。\n「フォルダ」タブからSDカードなどのフォルダを開くか、右上のボタンでファイルを選んでください。")
            return@Column
        }

        val currentGroup = group
        when {
            currentGroup != null -> {
                val list = filtered.filter { if (tab == 1) it.album.ifEmpty { "(アルバム不明)" } == currentGroup else it.artist == currentGroup }
                    .sortedWith(compareBy<Song> { it.album }.thenBy { it.trackNo }.thenBy { it.title })
                SongList(vm, list, now.id)
            }
            tab == 0 -> SongList(vm, filtered, now.id)
            else -> {
                val groups = remember(filtered, tab) {
                    filtered.groupBy { if (tab == 1) it.album.ifEmpty { "(アルバム不明)" } else it.artist }
                        .toList().sortedBy { it.first.lowercase() }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(groups, key = { _, g -> g.first }) { _, (name, list) ->
                        TrackRow(
                            title = name,
                            subtitle = if (tab == 1) "${list.first().artist}・${list.size}曲" else "${list.size}曲",
                            leadingKey = name,
                            playing = list.any { it.id == now.id },
                            leadingIcon = if (tab == 1) Icons.Default.Album else Icons.Default.Person,
                            onClick = { group = name },
                            menu = listOf(
                                MenuAction("再生", Icons.Default.PlayArrow) {
                                    vm.play(list.sortedWith(compareBy<Song> { it.album }.thenBy { it.trackNo }), 0, shuffle = false)
                                },
                                MenuAction("シャッフル再生", Icons.Default.Shuffle) { vm.play(list, list.indices.random(), shuffle = true) },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SongList(vm: PlayerViewModel, list: List<Song>, currentId: String?) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.play(list, 0, shuffle = false) }, enabled = list.isNotEmpty()) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("すべて再生")
                }
                FilledTonalButton(onClick = { if (list.isNotEmpty()) vm.play(list, list.indices.random(), shuffle = true) }, enabled = list.isNotEmpty()) {
                    Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(4.dp)); Text("シャッフル")
                }
                Spacer(Modifier.weight(1f))
                Text("${list.size}曲", modifier = Modifier.align(Alignment.CenterVertically), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        itemsIndexed(list, key = { _, s -> s.id }) { i, s ->
            TrackRow(
                title = s.title,
                subtitle = listOf(s.artist, s.album).filter { it.isNotBlank() }.joinToString("・"),
                leadingKey = s.album.ifEmpty { s.title },
                playing = s.id == currentId,
                trailing = if (s.durationMs > 0) formatTime(s.durationMs) else s.extension.uppercase(),
                onClick = { vm.play(list, i, shuffle = false) },
                menu = queueMenu({ vm.addToQueue(s, true) }, { vm.addToQueue(s, false) }),
            )
        }
    }
}
