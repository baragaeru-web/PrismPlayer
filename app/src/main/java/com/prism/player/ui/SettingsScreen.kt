package com.prism.player.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.prism.player.library.Formats
import com.prism.player.playback.BackgroundPlayback
import com.prism.player.playback.PlayerViewModel

@Composable
fun SettingsScreen(
    vm: PlayerViewModel,
    settings: AppSettings,
    perms: PermissionState,
    requestMic: () -> Unit,
    requestAllFiles: () -> Unit,
) {
    val ctx = LocalContext.current
    val quality by settings.quality.collectAsState()
    val overlay by settings.lyricsOverlay.collectAsState()
    var online by remember { mutableStateOf(vm.lyricsRepo.onlineEnabled) }
    var batteryOk by remember { mutableStateOf(BackgroundPlayback.isIgnoringBatteryOptimizations(ctx)) }

    // 設定画面から戻ってきたときに状態を更新
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            batteryOk = BackgroundPlayback.isIgnoringBatteryOptimizations(ctx)
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("設定", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // ---------------------------------------------------------- バックグラウンド再生
        Header("画面オフ・バックグラウンド再生")
        Text(
            "画面を消しても、他のアプリを開いても再生は続きます。通知とロック画面から操作できます。" +
                "一部の機種(Xiaomi・OPPO・Huawei など)は省電力機能で止まることがあるので、下の設定をおすすめします。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (batteryOk) "✓ 電池の最適化:対象外(止まりにくい設定です)" else "電池の最適化:対象(画面オフで止まる機種があります)",
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!batteryOk) Button(onClick = { BackgroundPlayback.requestIgnoreBatteryOptimizations(ctx) }) { Text("電池の最適化を無効にする") }
            OutlinedButton(onClick = { BackgroundPlayback.openAppDetails(ctx) }) { Text("アプリ情報を開く") }
        }
        Text(
            "それでも止まる場合は、アプリ情報 →「電池」で「制限なし」、機種によっては「自動起動」をオンにしてください。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // ---------------------------------------------------------- 歌詞
        Header("歌詞")
        SwitchRow("ネットで歌詞を探す(LRCLIB)", "曲名・アーティスト名を lrclib.net に送って同期歌詞を検索します", online) {
            online = it; vm.lyricsRepo.onlineEnabled = it
        }
        SwitchRow("ビジュアライザーに歌詞を重ねる", null, overlay) { settings.setLyricsOverlay(it) }
        Text(
            "歌詞の探し方:①曲と同じフォルダの同名 .lrc ②曲ファイルに埋め込まれた歌詞(MP3・FLAC・OGG・M4A) ③ネット検索 ④それでも無ければ曲の音声からAIで読み取り。" +
                "再生画面の「LRC」ボタンで手動指定もできます。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // ---------------------------------------------------------- AI 読み取り
        Header("AIで歌詞を読み取る・講演/ラジオの文字起こし")
        AsrSettings(vm.transcriber)

        // ---------------------------------------------------------- ビジュアライザー
        Header("ビジュアライザー")
        Text("画質(低いほど軽く、電池にやさしい):${(quality * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
        Slider(value = quality, onValueChange = { settings.setQuality(it) }, valueRange = 0.4f..1f, steps = 5)
        Spacer(Modifier.height(4.dp))
        Text("自動切り替え", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        AutoSwitchControls(settings)
        Spacer(Modifier.height(4.dp))
        if (!perms.mic) {
            Text(
                "曲に合わせて動かすには「マイク」の許可が必要です。Androidの仕様で再生音の解析にこの権限が要るためで、録音はしません。",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = requestMic) { Text("マイクを許可") }
        } else {
            Text("✓ 再生音に合わせて動きます", style = MaterialTheme.typography.bodySmall)
        }

        // ---------------------------------------------------------- ファイル
        Header("ファイル・フォルダ")
        if (Build.VERSION.SDK_INT >= 30) {
            Text(
                if (perms.allFiles) "✓ 全ファイルへのアクセス:許可済み" else "全ファイルへのアクセス:未許可(.lrc の自動検出や一部フォルダの表示に使います)",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!perms.allFiles) OutlinedButton(onClick = requestAllFiles) { Text("許可する") }
        }
        Text("対応形式", style = MaterialTheme.typography.bodyMedium)
        Text(
            Formats.SUPPORTED_LABEL + "\n※ALAC は端末のデコーダーに依存します。WMA・APE・DSD は標準では再生できません。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        Text("Prism Player 1.0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Accent, modifier = Modifier.padding(top = 18.dp))
}

@Composable
private fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
