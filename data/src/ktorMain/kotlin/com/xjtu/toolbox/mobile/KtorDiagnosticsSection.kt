package com.xjtu.toolbox.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.diagnostics.DiagnosticsPreferences
import com.xjtu.toolbox.diagnostics.LocalCrashLogStore
import com.xjtu.toolbox.diagnostics.TelemetryPreferences
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.formatByteSize
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme

/**
 * H22e-compliant local diagnostics & opt-in telemetry rows for the shared `DataPrivacySections`
 * privacy/diagnostics group.
 *
 * - Local crash diagnostic recording defaults to **OFF** and stores only redacted, bounded entries
 *   locally (no automatic upload, no device serials).
 * - Users can manually view, copy, or clear stored local diagnostic entries.
 * - The telemetry opt-in switch defaults to **OFF** and is only shown when [telemetryEndpoint] is
 *   configured and allowed by [TelemetryPreferences.isAvailable].
 */
@Composable
internal fun KtorDiagnosticsSection(
    telemetryEndpoint: String? = null,
    telemetryDebug: Boolean = false,
    telemetryPreview: Boolean = false,
    onTelemetryOptInChanged: (Boolean) -> Unit = {},
) {
    val s = DataStrings.current
    val common = CommonStrings.current
    val copy = rememberCopyText()

    val diagnosticsPrefs = remember { DiagnosticsPreferences() }
    val crashLogStore = remember(diagnosticsPrefs) { LocalCrashLogStore(preferences = diagnosticsPrefs) }
    val telemetryPrefs = remember(telemetryEndpoint, telemetryDebug, telemetryPreview) {
        TelemetryPreferences(
            debug = telemetryDebug,
            preview = telemetryPreview,
            endpoint = telemetryEndpoint,
        )
    }

    var localCrashEnabled by remember(diagnosticsPrefs) { mutableStateOf(diagnosticsPrefs.localCrashLogEnabled) }
    var telemetryEnabled by remember(telemetryPrefs) { mutableStateOf(telemetryPrefs.isEnabled) }
    var logsRevision by remember { mutableIntStateOf(0) }
    var showLogsDialog by remember { mutableStateOf(false) }

    val entries = remember(crashLogStore, logsRevision) { crashLogStore.entries() }
    val totalBytes = remember(entries) { entries.sumOf { it.byteSize.toLong() } }
    val formattedLogs = remember(crashLogStore, logsRevision, showLogsDialog) {
        if (showLogsDialog) crashLogStore.formatForViewing() else ""
    }

    SwitchPreference(
        title = s.ktorDiagCrashLogTitle,
        summary = s.ktorDiagCrashLogSummary,
        checked = localCrashEnabled,
        startAction = { SettingsIcon(Icons.Outlined.BugReport, SettingsColors.Pink) },
        onCheckedChange = { enabled ->
            val saved = diagnosticsPrefs.setLocalCrashLogEnabled(enabled, crashLogStore)
            localCrashEnabled = diagnosticsPrefs.localCrashLogEnabled
            logsRevision++
            if (!saved) showFailure(s.ktorSaveFailedRetry)
        },
    )

    ArrowPreference(
        title = s.ktorDiagViewLogsTitle,
        summary = if (entries.isEmpty()) {
            s.ktorDiagLogsEmpty
        } else {
            s.ktorDiagLogsSummary(entries.size, formatByteSize(totalBytes))
        },
        startAction = { SettingsIcon(Icons.Default.Description, SettingsColors.BlueGray) },
        onClick = {
            logsRevision++
            showLogsDialog = true
        },
    )

    if (telemetryPrefs.isAvailable) {
        SwitchPreference(
            title = s.ktorDiagTelemetryTitle,
            summary = if (telemetryEnabled) s.ktorDiagTelemetryOn else s.ktorDiagTelemetryOff,
            checked = telemetryEnabled,
            startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
            onCheckedChange = { enabled ->
                if (telemetryPrefs.setOptIn(enabled)) {
                    telemetryEnabled = enabled
                    onTelemetryOptInChanged(enabled)
                } else {
                    showFailure(s.ktorSaveFailedRetry)
                }
            },
        )
    }

    if (showLogsDialog) {
        RoundDialog(
            show = true,
            title = s.ktorDiagViewLogsTitle,
            summary = if (entries.isEmpty()) {
                s.ktorDiagLogsEmpty
            } else {
                s.ktorDiagLogsSummary(entries.size, formatByteSize(totalBytes))
            },
            onDismissRequest = { showLogsDialog = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = formattedLogs.ifEmpty { s.ktorDiagLogsDialogEmptyBody },
                    style = DzhzTheme.type.note.copy(fontFamily = FontFamily.Monospace),
                    color = if (entries.isEmpty()) DzhzTheme.colors.muted else DzhzTheme.colors.ink,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(
                        text = common.copy,
                        onClick = { copy(formattedLogs) },
                        modifier = Modifier.weight(1f),
                        enabled = formattedLogs.isNotEmpty(),
                    )
                    PillButton(
                        text = s.ktorDiagClearLogs,
                        onClick = {
                            if (crashLogStore.clear()) {
                                logsRevision++
                                showBriefMessage(s.ktorDiagLogsCleared)
                            } else {
                                showFailure(s.ktorSaveFailedRetry)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        danger = true,
                        enabled = entries.isNotEmpty(),
                    )
                    PillButton(
                        text = common.close,
                        onClick = { showLogsDialog = false },
                        modifier = Modifier.weight(1f),
                        primary = true,
                    )
                }
            }
        }
    }
}
