package com.xjtu.toolbox.archive.remote

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncProfileRef

@Composable
internal fun AutoSyncActionBlock(
    formFactor: DeviceFormFactor,
    canOperate: Boolean,
    isBusy: Boolean,
    canUndo: Boolean,
    remoteProfiles: Map<String, SyncProfileRef> = emptyMap(),
    onUndoLastSync: () -> Unit,
    onCopyProfileFrom: (DeviceFormFactor) -> Unit,
) {
    val otherSlots = remember(formFactor) { DeviceFormFactor.entries.filter { it != formFactor } }
    fun slotLabel(slot: DeviceFormFactor): String {
        val at = remoteProfiles[slot.slotId]?.updatedAt ?: return formFactorLabel(slot)
        return if (at > 0L) "${formFactorLabel(slot)}（${formatBackupTime(at)}）" else formFactorLabel(slot)
    }
    var asking by remember { mutableStateOf<DeviceFormFactor?>(null) }
    Column {
        PreferenceItem("撤销上次自动同步", enabled = !isBusy && canUndo, onClick = onUndoLastSync)
        AppDropdownPreference(
            "从其他形态复制布局", otherSlots.map { slotLabel(it) }, -1, { asking = otherSlots[it] }, summary = "用另一种设备上的布局替换这里的", enabled = canOperate,
        )
    }
    RoundDialog(asking, { asking = null }, title = { "复制${formFactorLabel(it)}的布局？" }, summary = { "这里现有的布局会被替换。" }) { slot ->
        DialogButtons("复制", { asking = null; onCopyProfileFrom(slot) }, cancel = "取消", onCancel = { asking = null })
    }
}

@Composable
internal fun AutoSyncStatusBanner(state: AutoSyncState) {
    when {
        state.pausedAuth -> NoticeBar(
            state.lastStatus.ifBlank { "鉴权失败，已暂停自动同步；请更新密码或重新测试连接" },
            tone = NoticeTone.Danger,
        )
        state.pendingConfirmReason.isNotBlank() -> NoticeBar(state.pendingConfirmReason, tone = NoticeTone.Warning)
        state.lastAtMs > 0L || state.lastStatus.isNotBlank() -> {
            val detail = listOfNotNull(
                state.lastAtMs.takeIf { it > 0L }?.let(::formatBackupTime),
                state.lastRev.takeIf { it > 0L }?.let { "rev $it" },
                state.lastStatus.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) NoticeBar(detail, tone = NoticeTone.Info)
        }
    }
}

internal fun autoSyncHeaderSummary(state: AutoSyncState): String = when {
    state.pausedAuth -> "已暂停 · 鉴权失败"
    state.pendingConfirmReason.isNotBlank() -> "待确认 · 存在较多删除"
    state.options.enabled -> {
        val label = SYNC_INTERVAL_CHOICES.firstOrNull { it.first == state.options.intervalMinutes }?.second
            ?: "每 ${state.options.intervalMinutes} 分钟"
        "已开启 · $label"
    }
    else -> "已关闭（默认）"
}
