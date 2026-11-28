package com.prism.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** ビジュアライザー画面から開く「自動切り替え」の設定シート */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoSwitchSheet(settings: AppSettings, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Surface1) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("ビジュアライザーの自動切り替え", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            AutoSwitchControls(settings)
        }
    }
}

/**
 * 自動切り替えの設定一式(設定画面とシートで共用)
 *  - オン/オフ
 *  - 切り替えまでの時間(よく使う時間 + 分・秒の自由入力)
 *  - 順番 / ランダム
 *  - 巡回する範囲(すべて / お気に入り / 今の系統)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoSwitchControls(settings: AppSettings) {
    val enabled by settings.autoEnabled.collectAsState()
    val sec by settings.autoSeconds.collectAsState()
    val order by settings.autoOrder.collectAsState()
    val scope by settings.autoScope.collectAsState()
    val favs by settings.favorites.collectAsState()
    val presetId by settings.presetId.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("自動で切り替える", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (enabled) "${formatSeconds(sec)}たったら${order.label}で次へ" else "オフ",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = { settings.setAutoEnabled(it) })
        }

        // ---- 時間
        Text("切り替えまでの時間", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in listOf(10, 20, 30, 60, 120, 180, 300, 600)) {
                FilterChip(selected = sec == s, onClick = { settings.setAutoSeconds(s) }, label = { Text(formatSeconds(s)) })
            }
        }
        DurationInput(sec) { settings.setAutoSeconds(it) }

        // ---- 順番
        Text("切り替わる順番", style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SwitchOrder.entries.forEachIndexed { i, o ->
                SegmentedButton(
                    selected = order == o,
                    onClick = { settings.setAutoOrder(o) },
                    shape = SegmentedButtonDefaults.itemShape(i, SwitchOrder.entries.size),
                ) { Text(o.label) }
            }
        }
        Text(
            when (order) {
                SwitchOrder.SEQUENTIAL -> "1 → 2 → 3 … と番号順に切り替わり、最後まで行ったら最初に戻ります"
                SwitchOrder.RANDOM -> "ランダムに切り替わります。全部を1回ずつ見せ終わるまで同じものは出ません"
            },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // ---- 範囲
        Text("切り替える範囲", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sc in SwitchScope.entries) {
                FilterChip(selected = scope == sc, onClick = { settings.setAutoScope(sc) }, label = { Text(sc.label) })
            }
        }
        val poolSize = remember(scope, favs, presetId) { settings.cyclePool(presetId).size }
        Text(
            when {
                scope == SwitchScope.FAVORITES && favs.size < 2 ->
                    "お気に入り(★)が2つ未満なので、今は100種類すべてから切り替えます。一覧の★で登録できます"
                scope == SwitchScope.CATEGORY -> "今の系統「${com.prism.player.visualizer.Presets.byId(presetId).category}」の${poolSize}種類から切り替えます"
                else -> "${poolSize}種類から切り替えます"
            },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedButton(onClick = { settings.switchToNext() }) {
            Icon(Icons.Default.SkipNext, null); Spacer(Modifier.width(4.dp)); Text("今すぐ次へ(この設定で)")
        }
    }
}

/** 分・秒を自由に入力する欄(5秒〜60分) */
@Composable
private fun DurationInput(seconds: Int, onChange: (Int) -> Unit) {
    var minText by remember { mutableStateOf((seconds / 60).toString()) }
    var secText by remember { mutableStateOf((seconds % 60).toString()) }
    var error by remember { mutableStateOf(false) }

    // チップで変えたときなど、外から値が変わったら入力欄にも反映
    LaunchedEffect(seconds) {
        val cur = (minText.toIntOrNull() ?: 0) * 60 + (secText.toIntOrNull() ?: 0)
        if (cur != seconds) {
            minText = (seconds / 60).toString()
            secText = (seconds % 60).toString()
        }
        error = false
    }

    fun commit(m: String, s: String) {
        val total = (m.toIntOrNull() ?: 0) * 60 + (s.toIntOrNull() ?: 0)
        val bad = total < AppSettings.MIN_SECONDS || total > AppSettings.MAX_SECONDS
        error = bad
        if (!bad) onChange(total)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("自由に指定:", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(
            value = minText,
            onValueChange = { v -> minText = v.filter(Char::isDigit).take(2); commit(minText, secText) },
            modifier = Modifier.width(76.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(" 分 ", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = secText,
            onValueChange = { v -> secText = v.filter(Char::isDigit).take(2); commit(minText, secText) },
            modifier = Modifier.width(76.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(" 秒", style = MaterialTheme.typography.bodyMedium)
    }
    if (error) Text(
        "5秒〜60分の間で指定してください",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error,
    )
}
