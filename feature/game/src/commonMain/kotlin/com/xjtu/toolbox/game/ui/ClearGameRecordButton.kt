package com.xjtu.toolbox.game.ui

import com.xjtu.toolbox.ui.components.appDangerTextButtonColors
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
) {
    var confirmedRecord by remember { mutableStateOf<LocalGameRecord?>(null) }
    val hasRecord = remember(record, GameStore.version) { GameStore.hasRecord(record) }
    CouiToolbarActionButton(enabled = hasRecord, onClick = { confirmedRecord = record }) {
        Icon(Icons.Default.DeleteOutline, contentDescription = "清除历史记录")
    }
    val target = confirmedRecord ?: return
    val range = if (target == LocalGameRecord.GOMOKU_AI) "全部难度的" else ""
    ConfirmGameRecordClear(
        title = "清除本机历史战绩",
        summary = "清除「${target.label}」的${range}本机历史战绩后无法恢复。",
        onDismiss = { confirmedRecord = null },
        onClear = {
            GameStore.clearRecord(target)
            confirmedRecord = null
        },
    )
}

@Composable
internal fun ConfirmGameRecordClear(title: String, summary: String, onDismiss: () -> Unit, onClear: () -> Unit) {
    WindowDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", modifier = Modifier.weight(1f), onClick = onDismiss)
            TextButton(text = "清除", modifier = Modifier.weight(1f), colors = appDangerTextButtonColors(), onClick = onClear)
        }
    }
}
