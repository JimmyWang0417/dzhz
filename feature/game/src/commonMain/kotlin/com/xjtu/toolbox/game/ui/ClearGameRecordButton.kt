package com.xjtu.toolbox.game.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.LocalGameRecord
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun ClearGameRecordButton(
    record: LocalGameRecord,
    enabled: Boolean = true,
    onCleared: () -> Unit = {},
) {
    var confirmedRecord by remember { mutableStateOf<LocalGameRecord?>(null) }
    val hasRecord = remember(record, GameStore.version) { GameStore.hasRecord(record) }
    CouiToolbarActionButton(enabled = hasRecord && enabled, onClick = { confirmedRecord = record }) {
        Icon(Icons.Default.DeleteOutline, contentDescription = "清除历史记录")
    }
    val target = confirmedRecord ?: return
    val kind = if (target.isScore) "本机最高分" else "本机历史战绩"
    val range = when (target) {
        LocalGameRecord.BLOCKS -> "所有玩法的"
        LocalGameRecord.GOMOKU_AI -> "全部难度的"
        else -> ""
    }
    WindowDialog(
        show = true,
        title = "清除$kind",
        summary = "清除「${target.label}」的$range${kind}后无法恢复。",
        onDismissRequest = { confirmedRecord = null },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = { confirmedRecord = null })
            TextButton(text = "清除", modifier = Modifier.weight(1f), onClick = {
                GameStore.clearRecord(target)
                confirmedRecord = null
                onCleared()
            })
        }
    }
}
