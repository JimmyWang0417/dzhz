package com.xjtu.toolbox.archive.remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val SYNC_INTERVAL_CHOICES = listOf(
    0 to "仅打开应用",
    30 to "每 30 分钟",
    120 to "每 2 小时",
)

@Composable
internal fun WebDavAutoSyncSection(
    state: AutoSyncState,
    destinationTested: Boolean,
    formFactor: DeviceFormFactor,
    supportsWifiOnly: Boolean,
    supportsSessionSync: Boolean = true,
    defaultExpanded: Boolean = false,
    canOperate: Boolean,
    isBusy: Boolean,
    canUndo: Boolean,
    remoteProfiles: Map<String, SyncProfileRef> = emptyMap(),
    onOptionsChange: (SyncOptions) -> Unit,
    onTestConnection: () -> Unit,
    onUndoLastSync: () -> Unit,
    onCopyProfileFrom: (DeviceFormFactor) -> Unit,
) {
    val initiallyExpanded = defaultExpanded ||
        state.options.enabled ||
        state.pausedAuth ||
        state.pendingConfirmReason.isNotBlank()
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    LaunchedEffect(defaultExpanded, state.pausedAuth, state.pendingConfirmReason) {
        if (defaultExpanded || state.pausedAuth || state.pendingConfirmReason.isNotBlank()) expanded = true
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AppCardColor)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "自动同步",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = autoSyncHeaderSummary(state),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AutoSyncOptionsBlock(
                    options = state.options,
                    destinationTested = destinationTested,
                    formFactor = formFactor,
                    supportsWifiOnly = supportsWifiOnly,
                    supportsSessionSync = supportsSessionSync,
                    canOperate = canOperate,
                    isBusy = isBusy,
                    onOptionsChange = onOptionsChange,
                    onTestConnection = onTestConnection,
                )
                AutoSyncStatusBanner(state)
                AutoSyncActionBlock(
                    formFactor = formFactor,
                    canOperate = canOperate,
                    isBusy = isBusy,
                    canUndo = canUndo,
                    remoteProfiles = remoteProfiles,
                    onUndoLastSync = onUndoLastSync,
                    onCopyProfileFrom = onCopyProfileFrom,
                )
            }
        }
    }
}

@Composable
private fun AutoSyncOptionsBlock(
    options: SyncOptions,
    destinationTested: Boolean,
    formFactor: DeviceFormFactor,
    supportsWifiOnly: Boolean,
    supportsSessionSync: Boolean,
    canOperate: Boolean,
    isBusy: Boolean,
    onOptionsChange: (SyncOptions) -> Unit,
    onTestConnection: () -> Unit,
) {
    val masterEnabled = !isBusy && (destinationTested || options.enabled)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AutoSyncSwitchRow(
            title = "自动同步（默认关闭）",
            checked = options.enabled,
            enabled = masterEnabled,
            onCheckedChange = { onOptionsChange(options.copy(enabled = it)) },
        )
        if (!destinationTested && !options.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "请先测试连接通过后再开启",
                    style = MiuixTheme.textStyles.footnote1,
                    color = SemanticColors.current.warning.foreground,
                    modifier = Modifier.weight(1f),
                )
                TextLink(
                    text = "测试连接",
                    onClick = onTestConnection,
                    enabled = canOperate,
                )
            }
        }
        Text(
            text = "同步频率",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SYNC_INTERVAL_CHOICES.forEach { (minutes, label) ->
                val selected = options.intervalMinutes == minutes
                TextButton(
                    text = label,
                    onClick = { onOptionsChange(options.copy(intervalMinutes = minutes)) },
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy,
                    colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                    else appTonalTextButtonColors(),
                )
            }
        }
        if (supportsWifiOnly) {
            AutoSyncSwitchRow(
                title = "仅 Wi-Fi 同步",
                checked = options.wifiOnly,
                enabled = !isBusy,
                onCheckedChange = { onOptionsChange(options.copy(wifiOnly = it)) },
            )
        }
        if (supportsSessionSync) {
            AutoSyncSwitchRow(
                title = "小岱对话记录",
                checked = options.syncSessions,
                enabled = !isBusy,
                onCheckedChange = { onOptionsChange(options.copy(syncSessions = it)) },
            )
        }
        AutoSyncSwitchRow(
            title = "头像与壁纸",
            checked = options.syncMedia,
            enabled = !isBusy,
            onCheckedChange = { onOptionsChange(options.copy(syncMedia = it)) },
        )
        AutoSyncSwitchRow(
            title = "同形态首页布局（${formFactorLabel(formFactor)}）",
            checked = options.syncProfile,
            enabled = !isBusy,
            onCheckedChange = { onOptionsChange(options.copy(syncProfile = it)) },
        )
    }
}
