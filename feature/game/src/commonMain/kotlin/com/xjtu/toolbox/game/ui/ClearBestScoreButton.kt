package com.xjtu.toolbox.game.ui

import io.github.dzhz.ui.controls.Icon
import com.xjtu.toolbox.platform.showUndo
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

/** 清掉最高分，几秒内能撤销；没恢复成就再给一次「重试」。 */
private fun clearBestScore(record: LocalGameRecord, onScoreChanged: () -> Unit) {
    val previous = GameStore.bestScoreSnapshot(record)
    if (previous.isEmpty()) return
    val cleared = runCatching { GameStore.clearRecord(record) }.isSuccess
    onScoreChanged()
    fun restore() {
        val restored = runCatching { GameStore.restoreBestScores(previous) }.isSuccess
        onScoreChanged()
        if (!restored) showUndo("最高分恢复未完成", "重试", ::restore)
    }
    showUndo(if (cleared) "最高分已清除" else "最高分清除未完成", onUndo = ::restore)
}

@Composable
internal fun ClearBestScoreButton(
    record: LocalGameRecord,
    enabled: Boolean = true,
    button: @Composable (enabled: Boolean, onClick: () -> Unit) -> Unit = { canClear, onClick ->
        GlassToolbarActionButton(enabled = canClear, onClick = onClick) {
            Icon(Icons.Default.DeleteOutline, contentDescription = "清除最高分")
        }
    },
    onScoreChanged: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val hasRecord = remember(record, GameStore.version) { GameStore.hasRecord(record) }
    button(enabled && hasRecord) { confirming = true }
    if (confirming) {
        val scope = if (record == LocalGameRecord.BLOCKS) "所有玩法的" else ""
        ConfirmGameRecordClear(
            title = "清除本机最高分",
            summary = "清除「${record.label}」的${scope}本机最高分？清除后可短时间内撤销。",
            onDismiss = { confirming = false },
            onClear = {
                confirming = false
                if (enabled) clearBestScore(record, onScoreChanged)
            },
        )
    }
}
