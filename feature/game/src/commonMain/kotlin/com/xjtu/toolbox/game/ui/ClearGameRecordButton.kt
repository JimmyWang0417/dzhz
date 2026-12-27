package com.xjtu.toolbox.game.ui

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.controls.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.LocalGameRecord
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.overlay.RoundDialog

@Composable
internal fun ClearGameRecordButton(
    record: LocalGameRecord,
) {
    var confirmedRecord by remember { mutableStateOf<LocalGameRecord?>(null) }
    val hasRecord = remember(record, GameStore.version) { GameStore.hasRecord(record) }
    GlassToolbarActionButton(enabled = hasRecord, onClick = { confirmedRecord = record }) {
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
    RoundDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        DialogButtons("清除", onClear, cancel = "取消", onCancel = onDismiss, danger = true)
    }
}
