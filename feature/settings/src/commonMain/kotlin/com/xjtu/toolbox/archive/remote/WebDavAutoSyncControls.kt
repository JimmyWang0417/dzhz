package com.xjtu.toolbox.archive.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.ui.components.Switch
import com.xjtu.toolbox.ui.components.appDangerTextButtonColors
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AutoSyncActionBlock(
    formFactor: DeviceFormFactor,
    hasPendingConfirm: Boolean,
    canOperate: Boolean,
    isBusy: Boolean,
    canUndo: Boolean,
    remoteProfiles: Map<String, SyncProfileRef> = emptyMap(),
    onSyncNow: (Boolean) -> Unit,
    onUndoLastSync: () -> Unit,
    onCopyProfileFrom: (DeviceFormFactor) -> Unit,
) {
    val otherSlots = remember(formFactor) { DeviceFormFactor.entries.filter { it != formFactor } }
    val availableHint = remember(otherSlots, remoteProfiles) {
        otherSlots.mapNotNull { slot ->
            remoteProfiles[slot.slotId]?.let { ref ->
                if (ref.updatedAt > 0L) "${formFactorLabel(slot)}（${formatBackupTime(ref.updatedAt)}）"
                else formFactorLabel(slot)
            }
        }.joinToString(" · ")
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(
            text = "立即同步",
            onClick = { onSyncNow(false) },
            modifier = Modifier.fillMaxWidth(),
            enabled = canOperate,
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
        if (hasPendingConfirm) {
            TextButton(
                text = "确认并继续同步",
                onClick = { onSyncNow(true) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                colors = appDangerTextButtonColors(),
            )
        }
        TextButton(
            text = "撤销上次自动同步",
            onClick = onUndoLastSync,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isBusy && canUndo,
            colors = appTonalTextButtonColors(),
        )
        Text(
            text = "从其他形态复制布局",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (availableHint.isNotEmpty()) {
            Text(
                text = "远端已有：$availableHint",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            otherSlots.forEach { slot ->
                TextButton(
                    text = formFactorLabel(slot),
                    onClick = { onCopyProfileFrom(slot) },
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = appTonalTextButtonColors(),
                )
            }
        }
    }
}

@Composable
internal fun AutoSyncSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.footnote1,
            color = if (enabled) MiuixTheme.colorScheme.onSurface
            else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f),
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onCheckedChange else null,
            enabled = enabled,
        )
    }
}

@Composable
internal fun AutoSyncStatusBanner(state: AutoSyncState) {
    val colors = SemanticColors.current
    when {
        state.pausedAuth -> NoticeBanner(
            state.lastStatus.ifBlank { "鉴权失败，已暂停自动同步；请更新密码或重新测试连接" },
            colors.danger,
        )
        state.pendingConfirmReason.isNotBlank() -> NoticeBanner(state.pendingConfirmReason, colors.warning)
        state.lastAtMs > 0L || state.lastStatus.isNotBlank() -> {
            val detail = listOfNotNull(
                state.lastAtMs.takeIf { it > 0L }?.let(::formatBackupTime),
                state.lastRev.takeIf { it > 0L }?.let { "rev $it" },
                state.lastStatus.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) NoticeBanner(detail, colors.info)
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
