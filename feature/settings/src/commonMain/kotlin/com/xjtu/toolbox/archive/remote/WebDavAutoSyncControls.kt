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
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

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
    val strings = SettingsStrings.current
    val commonStrings = CommonStrings.current
    val otherSlots = remember(formFactor) { DeviceFormFactor.entries.filter { it != formFactor } }
    fun slotLabel(slot: DeviceFormFactor): String {
        val at = remoteProfiles[slot.slotId]?.updatedAt ?: return formFactorLabel(slot)
        return if (at > 0L) strings.autoSyncSlotWithTime(formFactorLabel(slot), formatBackupTime(at)) else formFactorLabel(slot)
    }
    var asking by remember { mutableStateOf<DeviceFormFactor?>(null) }
    Column {
        PreferenceItem(strings.autoSyncUndo, enabled = !isBusy && canUndo, onClick = onUndoLastSync)
        AppDropdownPreference(
            strings.autoSyncCopyProfile, otherSlots.map { slotLabel(it) }, -1, { asking = otherSlots[it] }, summary = strings.autoSyncCopyProfileSummary, enabled = canOperate,
        )
    }
    RoundDialog(asking, { asking = null }, title = { strings.autoSyncCopyDialogTitle(formFactorLabel(it)) }, summary = { strings.autoSyncCopyDialogSummary }) { slot ->
        DialogButtons(strings.autoSyncCopyConfirm, { asking = null; onCopyProfileFrom(slot) }, cancel = commonStrings.cancel, onCancel = { asking = null })
    }
}

@Composable
internal fun AutoSyncStatusBanner(state: AutoSyncState) {
    when {
        state.pausedAuth -> NoticeBar(
            state.lastStatus.ifBlank { SettingsStrings.current.autoSyncPausedBanner },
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

internal fun autoSyncHeaderSummary(state: AutoSyncState): String {
    val strings = SettingsStrings.current
    return when {
        state.pausedAuth -> strings.autoSyncHeaderPaused
        state.pendingConfirmReason.isNotBlank() -> strings.autoSyncHeaderConfirm
        state.options.enabled -> {
            val label = syncIntervalChoices().firstOrNull { it.first == state.options.intervalMinutes }?.second
                ?: strings.autoSyncIntervalCustom(state.options.intervalMinutes)
            strings.autoSyncHeaderEnabled(label)
        }
        else -> strings.autoSyncHeaderDisabled
    }
}
