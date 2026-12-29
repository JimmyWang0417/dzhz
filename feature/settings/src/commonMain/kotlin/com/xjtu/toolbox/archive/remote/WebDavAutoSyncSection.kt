package com.xjtu.toolbox.archive.remote

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.SemanticColors

internal fun syncIntervalChoices(): List<Pair<Int, String>> {
    val strings = SettingsStrings.current
    return listOf(
        0 to strings.autoSyncIntervalAppOpen,
        30 to strings.autoSyncInterval30m,
        120 to strings.autoSyncInterval2h,
    )
}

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

    SolidCard(Modifier.fillMaxWidth()) {
        ExpandRow(SettingsStrings.current.autoSyncTitle, expanded, { expanded = !expanded }, summary = autoSyncHeaderSummary(state)) {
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
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
                AutoSyncStatusBanner(state)
            }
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
    val strings = SettingsStrings.current
    val masterEnabled = !isBusy && (destinationTested || options.enabled)
    // 别的端能存三档以外的间隔，照实多列一档
    val baseChoices = syncIntervalChoices()
    val intervals = if (baseChoices.any { it.first == options.intervalMinutes }) baseChoices
    else baseChoices + (options.intervalMinutes to strings.autoSyncIntervalCustom(options.intervalMinutes))
    Column {
        SwitchPreference(
            title = strings.autoSyncSwitchTitle,
            checked = options.enabled,
            enabled = masterEnabled,
            onCheckedChange = { onOptionsChange(options.copy(enabled = it)) },
        )
        if (!destinationTested && !options.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = strings.autoSyncTestHint,
                    style = DzhzTheme.type.note,
                    color = SemanticColors.current.warning.foreground,
                    modifier = Modifier.weight(1f),
                )
                TextLink(
                    text = strings.webdavTestConnection,
                    onClick = onTestConnection,
                    enabled = canOperate,
                )
            }
        }
        Text(
            text = strings.autoSyncFrequency,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
        AppSegmentedTabs(
            intervals.map { it.second },
            intervals.indexOfFirst { it.first == options.intervalMinutes },
            { onOptionsChange(options.copy(intervalMinutes = intervals[it].first)) },
            embedded = true,
            enabled = !isBusy,
        )
        if (supportsWifiOnly) {
            SwitchPreference(
                title = strings.autoSyncWifiOnly,
                checked = options.wifiOnly,
                enabled = !isBusy,
                onCheckedChange = { onOptionsChange(options.copy(wifiOnly = it)) },
            )
        }
        if (supportsSessionSync) {
            SwitchPreference(
                title = strings.autoSyncSessions,
                checked = options.syncSessions,
                enabled = !isBusy,
                onCheckedChange = { onOptionsChange(options.copy(syncSessions = it)) },
            )
        }
        SwitchPreference(
            title = strings.autoSyncMedia,
            checked = options.syncMedia,
            enabled = !isBusy,
            onCheckedChange = { onOptionsChange(options.copy(syncMedia = it)) },
        )
        SwitchPreference(
            title = strings.autoSyncProfile(formFactorLabel(formFactor)),
            checked = options.syncProfile,
            enabled = !isBusy,
            onCheckedChange = { onOptionsChange(options.copy(syncProfile = it)) },
        )
    }
}
