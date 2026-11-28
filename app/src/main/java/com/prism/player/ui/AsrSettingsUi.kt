package com.prism.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.prism.player.lyrics.asr.AsrLanguage
import com.prism.player.lyrics.asr.Transcriber
import com.prism.player.lyrics.asr.WhisperModel
import com.prism.player.lyrics.asr.WhisperModels

/** 設定画面の「AIで歌詞・文字起こし」 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AsrSettings(transcriber: Transcriber) {
    val ctx = LocalContext.current
    val model by transcriber.model.collectAsState()
    val lang by transcriber.language.collectAsState()
    val auto by transcriber.auto.collectAsState()
    val download by transcriber.download.collectAsState()
    // ダウンロード・削除後に表示を更新するためのカウンター
    var refresh by remember { mutableIntStateOf(0) }
    val dl = download

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "歌詞がファイルにもネットにも無いとき、曲の音声からAI(Whisper)で直接読み取ります。" +
                "講演・ラジオなどは話している内容を時刻つきの文章にします。すべて端末内で処理し、音声は外部に送りません。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!transcriber.isSupported) {
            Text("この端末はAIでの読み取りに対応していません", color = MaterialTheme.colorScheme.error)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("見つからないとき自動で読み取る", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "AIモデルをダウンロード済みのときだけ動きます。12分以上のファイルは講演・ラジオとして文字起こしします",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = auto, onCheckedChange = { transcriber.setAuto(it) })
        }

        Text("話している言語", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (l in AsrLanguage.entries) FilterChip(selected = lang == l, onClick = { transcriber.setLanguage(l) }, label = { Text(l.label) })
        }

        Text("AIモデル(精度と速さ)", style = MaterialTheme.typography.bodyMedium)
        for (m in WhisperModel.entries) {
            val downloaded = remember(refresh, dl) { WhisperModels.isDownloaded(ctx, m) }
            Card(
                colors = CardDefaults.cardColors(containerColor = if (m == model) Accent.copy(alpha = 0.18f) else Surface2),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = m == model, onClick = { transcriber.setModel(m) })
                    Column(Modifier.weight(1f)) {
                        Text("${m.label}(約${m.sizeMb}MB)" + if (downloaded) " ✓" else "", style = MaterialTheme.typography.bodyMedium)
                        Text(m.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (dl != null && dl.first == m) LinearProgressIndicator(
                            progress = { dl.second },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                    when {
                        dl != null && dl.first == m -> Text("${(dl.second * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                        downloaded -> TextButton(onClick = { WhisperModels.delete(ctx, m); refresh++ }) { Text("削除") }
                        else -> OutlinedButton(onClick = { transcriber.setModel(m); transcriber.downloadModel(m) }, enabled = dl == null) {
                            Text("ダウンロード")
                        }
                    }
                }
            }
        }
        Text(
            "目安:4分の曲で「標準」なら1〜3分ほど(機種によって大きく変わります)。1時間のラジオは数十分かかることがあります。" +
                "読み取り中は電池を多く使うので、長いファイルは充電しながらがおすすめです。伴奏が大きい歌は聞き間違いが多くなります。",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
