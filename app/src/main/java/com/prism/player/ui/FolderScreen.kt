package com.prism.player.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.player.library.BrowserEntry
import com.prism.player.library.Place
import com.prism.player.library.StorageRoot
import com.prism.player.playback.PlayerViewModel
import kotlinx.coroutines.launch

/**
 * フォルダ再生 / ファイル再生の画面。
 * 内部ストレージ・SDカード・USBメモリを選んでフォルダを辿り、
 * 「フォルダごと再生」か「そのファイルだけ再生」かを選べる。
 */
@Composable
fun FolderScreen(
    vm: PlayerViewModel,
    perms: PermissionState,
    requestAudio: () -> Unit,
    requestAllFiles: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var place by remember { mutableStateOf<Place?>(null) }

    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            vm.library.addFolder(uri)
            place = vm.browser.treeRoot(uri)
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val added = vm.library.addFiles(uris, persist = true)
            vm.play(added, 0, shuffle = false)
        }
    }

    BackHandler(enabled = place != null) { place = parentOf(place) }

    val current = place
    if (current == null) {
        RootList(
            vm, perms, requestAudio, requestAllFiles,
            onOpen = { place = it },
            onPickTree = { pickTree.launch(null) },
            onPickFiles = { pickFiles.launch(arrayOf("audio/*", "application/ogg", "application/x-flac", "video/x-matroska", "video/webm", "video/mp4")) },
        )
    } else {
        FolderView(vm, current, perms, requestAllFiles, onOpen = { place = it }, onUp = { place = parentOf(current) }, onPickTree = { pickTree.launch(null) })
    }
}

private fun parentOf(p: Place?): Place? = when (p) {
    null -> null
    is Place.Dir -> if (p.isRoot) null else p.file.parentFile?.let { Place.Dir(it, p.root) }
    is Place.Tree -> p.parent
}

// ======================================================================= 入口(ストレージ選択)

@Composable
private fun RootList(
    vm: PlayerViewModel,
    perms: PermissionState,
    requestAudio: () -> Unit,
    requestAllFiles: () -> Unit,
    onOpen: (Place) -> Unit,
    onPickTree: () -> Unit,
    onPickFiles: () -> Unit,
) {
    val folders by vm.library.folders.collectAsState()
    val scope = rememberCoroutineScope()
    // 挿抜されたSDカードやUSBを反映するため、表示のたびに取り直す
    val roots = remember(perms) { vm.browser.storageRoots() }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding()) {
        item {
            Text(
                "フォルダ・ファイルから再生", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
            )
            Text(
                "場所を選んでフォルダを開き、「フォルダ再生」または「このファイルだけ再生」を選べます。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        item { SectionTitle("ストレージ") }
        if (!perms.audio) item {
            NoticeCard("ストレージを見るには、音楽ファイルへのアクセスを許可してください。") {
                Button(onClick = requestAudio) { Text("許可する") }
            }
        }
        items(roots, key = { it.dir.absolutePath }) { root ->
            PlaceRow(
                icon = when (root.kind) {
                    StorageRoot.Kind.INTERNAL -> Icons.Default.PhoneAndroid
                    StorageRoot.Kind.SD_CARD -> Icons.Default.SdCard
                    StorageRoot.Kind.USB -> Icons.Default.Usb
                },
                title = root.label,
                subtitle = root.dir.absolutePath,
                onClick = { onOpen(Place.Dir(root.dir, root)) },
            )
        }
        if (roots.none { it.kind != StorageRoot.Kind.INTERNAL }) item {
            Text(
                "SDカード・USBメモリが表示されないときは、下の「フォルダを選ぶ」から選んでください。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (Build.VERSION.SDK_INT >= 30 && !perms.allFiles) item {
            NoticeCard(
                "フォルダ内の歌詞ファイル(.lrc)も読み込んだり、すべてのフォルダを表示したりするには「全ファイルへのアクセス」を許可してください(任意)。"
            ) { OutlinedButton(onClick = requestAllFiles) { Text("全ファイルへのアクセスを許可") } }
        }

        item { SectionTitle("Android標準の画面で選ぶ(SDカード・USB・クラウドも可)") }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickTree) { Icon(Icons.Default.CreateNewFolder, null); Spacer(Modifier.width(6.dp)); Text("フォルダを選ぶ") }
                OutlinedButton(onClick = onPickFiles) { Icon(Icons.Default.LibraryAdd, null); Spacer(Modifier.width(6.dp)); Text("ファイルを選ぶ") }
            }
        }
        items(folders, key = { it.toString() }) { tree ->
            val p = remember(tree) { vm.browser.treeRoot(tree) }
            PlaceRow(
                icon = Icons.Default.FolderOpen,
                title = p.name,
                subtitle = p.rootLabel,
                onClick = { onOpen(p) },
                trailing = {
                    IconButton(onClick = { scope.launch { vm.library.removeFolder(tree) } }) {
                        Icon(Icons.Default.Delete, "一覧から外す")
                    }
                },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ======================================================================= フォルダの中

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderView(
    vm: PlayerViewModel,
    place: Place,
    perms: PermissionState,
    requestAllFiles: () -> Unit,
    onOpen: (Place) -> Unit,
    onUp: () -> Unit,
    onPickTree: () -> Unit,
) {
    val now by vm.now.collectAsState()
    var entries by remember(place) { mutableStateOf<List<BrowserEntry>?>(null) }
    var loading by remember(place) { mutableStateOf(true) }
    // タップしたときの動作: 0 = フォルダ再生(その曲から) / 1 = その1曲だけ再生
    var tapMode by rememberSaveable { mutableIntStateOf(0) }
    var recursive by rememberSaveable { mutableStateOf(false) }
    var shuffle by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(place) {
        loading = true
        entries = vm.browser.list(place)
        loading = false
    }

    val list = entries
    val files = list?.filter { !it.isDir }.orEmpty()
    val dirs = list?.filter { it.isDir }.orEmpty()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---- ヘッダー
        Row(Modifier.padding(end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onUp) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "上のフォルダへ") }
            Column(Modifier.weight(1f)) {
                Text(place.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when (place) {
                    is Place.Dir -> place.root.label + (if (place.isRoot) "" else " / " + place.relativePath)
                    is Place.Tree -> place.rootLabel
                }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // ---- 再生ボタン類
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { vm.playFolder(place, recursive, shuffle) }) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("フォルダ再生")
            }
            FilterChip(selected = recursive, onClick = { recursive = !recursive }, label = { Text("サブフォルダも含む") })
            FilterChip(
                selected = shuffle, onClick = { shuffle = !shuffle }, label = { Text("シャッフル") },
                leadingIcon = { Icon(Icons.Default.Shuffle, null, Modifier.size(18.dp)) },
            )
            TextButton(onClick = { vm.enqueueFolder(place, recursive) }) { Text("キューに追加") }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("曲をタップしたら:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                listOf("フォルダ再生", "1曲だけ再生").forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = tapMode == i, onClick = { tapMode = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(label, maxLines = 1) }
                }
            }
        }
        HorizontalDivider()
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        when {
            list == null && !loading -> EmptyMessage(
                if (place is Place.Dir) "このフォルダを開けません。\n全ファイルへのアクセスを許可するか、Android標準の画面からフォルダを選んでください。"
                else "このフォルダを開けません(アクセス許可が切れた可能性があります)。"
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (place is Place.Dir && !perms.allFiles) OutlinedButton(onClick = requestAllFiles) { Text("アクセスを許可") }
                    Button(onClick = onPickTree) { Text("フォルダを選ぶ") }
                }
            }
            list != null && list.isEmpty() -> EmptyMessage("フォルダや音楽ファイルがありません")
            list != null -> LazyColumn(Modifier.fillMaxSize()) {
                items(dirs, key = { "d:" + it.name }) { d ->
                    val target = d.place!!
                    TrackRow(
                        title = d.name, subtitle = "", leadingKey = d.name, playing = false,
                        leadingIcon = Icons.Default.Folder,
                        onClick = { onOpen(target) },
                        menu = listOf(
                            MenuAction("このフォルダを再生", Icons.Default.PlayArrow) { vm.playFolder(target, recursive = false, shuffle = false) },
                            MenuAction("サブフォルダも含めて再生", Icons.Default.PlayArrow) { vm.playFolder(target, recursive = true, shuffle = false) },
                            MenuAction("シャッフル再生", Icons.Default.Shuffle) { vm.playFolder(target, recursive = true, shuffle = true) },
                            MenuAction("キューに追加", Icons.AutoMirrored.Filled.PlaylistAdd) { vm.enqueueFolder(target, recursive = true) },
                        ),
                    )
                }
                items(files, key = { "f:" + it.name }) { f ->
                    TrackRow(
                        title = f.name.substringBeforeLast('.'),
                        subtitle = f.name.substringAfterLast('.').uppercase() + if (f.lrc != null) "・歌詞あり" else "",
                        leadingKey = place.name,
                        playing = now.id == f.uri.toString(),
                        leadingIcon = Icons.Default.MusicNote,
                        onClick = { if (tapMode == 0) vm.playFolderFrom(files, f) else vm.playSingleFile(f) },
                        menu = listOf(
                            MenuAction("このフォルダをこの曲から再生", Icons.Default.PlayArrow) { vm.playFolderFrom(files, f) },
                            MenuAction("このファイルだけ再生", Icons.Default.MusicNote) { vm.playSingleFile(f) },
                            MenuAction("次に再生", Icons.Default.SkipNext) { vm.enqueueFile(f, playNext = true) },
                            MenuAction("キューに追加", Icons.AutoMirrored.Filled.PlaylistAdd) { vm.enqueueFile(f, playNext = false) },
                        ),
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

// ======================================================================= 部品

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = Accent,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp)
    )
}

@Composable
private fun PlaceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
fun NoticeCard(text: String, action: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = Surface2),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}
