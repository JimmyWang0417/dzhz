package com.xjtu.toolbox.game.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.LocalGameRecord
import com.xjtu.toolbox.ui.components.showReplacing
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult

@Composable
internal fun rememberBestScoreReset(): BestScoreReset {
    val scope = rememberCoroutineScope()
    return remember(scope) { BestScoreReset(scope) }
}

internal class BestScoreReset(private val scope: CoroutineScope) {
    val snackbar = SnackbarHostState()
    var undoAvailable by mutableStateOf(false)
        private set

    fun clear(record: LocalGameRecord, onScoreChanged: () -> Unit) {
        if (undoAvailable) return
        val previous = GameStore.bestScoreSnapshot(record)
        if (previous.isEmpty()) return
        undoAvailable = true
        val cleared = runCatching { GameStore.clearRecord(record) }.isSuccess
        onScoreChanged()
        scope.launch {
            try {
                var message = if (cleared) "最高分已清除" else "最高分清除未完成"
                var action = "撤销"
                while (snackbar.showReplacing(message, action, SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                    val restored = runCatching { GameStore.restoreBestScores(previous) }.isSuccess
                    onScoreChanged()
                    if (restored) break
                    message = "最高分恢复未完成"
                    action = "重试"
                }
            } finally {
                undoAvailable = false
            }
        }
    }
}

@Composable
internal fun ClearBestScoreButton(
    record: LocalGameRecord,
    reset: BestScoreReset,
    enabled: Boolean = true,
    button: @Composable (enabled: Boolean, onClick: () -> Unit) -> Unit = { canClear, onClick ->
        CouiToolbarActionButton(enabled = canClear, onClick = onClick) {
            Icon(Icons.Default.DeleteOutline, contentDescription = "清除最高分")
        }
    },
    onScoreChanged: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val hasRecord = remember(record, GameStore.version) { GameStore.hasRecord(record) }
    button(enabled && hasRecord && !reset.undoAvailable) { confirming = true }
    if (confirming) {
        val scope = if (record == LocalGameRecord.BLOCKS) "所有玩法的" else ""
        ConfirmGameRecordClear(
            title = "清除本机最高分",
            summary = "清除「${record.label}」的${scope}本机最高分？清除后可短时间内撤销。",
            onDismiss = { confirming = false },
            onClear = {
                confirming = false
                if (enabled) reset.clear(record, onScoreChanged)
            },
        )
    }
}
