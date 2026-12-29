package com.xjtu.toolbox.archive.remote

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.platform.sensitive
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.overlay.RoundDialog

internal enum class WebDavScreenMode { UNCONFIGURED, CONFIGURED, EDITING }

internal fun resolveWebDavScreenMode(isConfigured: Boolean, editingConfig: Boolean): WebDavScreenMode = when {
    !isConfigured -> WebDavScreenMode.UNCONFIGURED
    editingConfig -> WebDavScreenMode.EDITING
    else -> WebDavScreenMode.CONFIGURED
}

internal fun serverUrlInputError(serverUrl: String, urlPolicy: UrlPolicyState): String? {
    val strings = SettingsStrings.current
    if (urlPolicy.blank) return null
    if (serverUrl.trim().startsWith("http://", ignoreCase = true)) {
        return when (urlPolicy.policy) {
            UrlTransportPolicy.INSECURE_PUBLIC_HTTP ->
                strings.webdavUrlPublicHttpInput
            UrlTransportPolicy.LOCAL_HTTP ->
                strings.webdavUrlLocalHttpInput
            else -> strings.webdavUrlPreferHttps(urlPolicy.error ?: strings.webdavUrlFillFull)
        }
    }
    return if (!urlPolicy.valid) strings.webdavUrlInvalidFormat(urlPolicy.error ?: strings.webdavUrlFillFull) else null
}

internal fun remoteDirInputError(remoteDir: String): String? {
    val trimmed = remoteDir.trim()
    if (trimmed.isEmpty()) return null
    return WebDavUrlPolicy.normalizeRemoteDir(trimmed).exceptionOrNull()?.message
}

internal fun displayRemoteDir(remoteDir: String): String =
    remoteDir.trim().trim('/').ifEmpty { "/" }

@Composable
internal fun WebDavFormFields(
    serverUrl: String,
    remoteDir: String,
    username: String,
    password: String,
    enabled: Boolean,
    hasSavedPassword: Boolean = false,
    serverUrlError: String? = null,
    remoteDirError: String? = null,
    onServerUrl: (String) -> Unit,
    onRemoteDir: (String) -> Unit,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
) {
    val strings = SettingsStrings.current
    val dangerColor = SemanticColors.current.danger.foreground
    SolidCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextField(
                    value = serverUrl,
                    onValueChange = onServerUrl,
                    label = strings.webdavServerUrlLabel,
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                if (serverUrlError != null) {
                    Text(
                        text = serverUrlError,
                        style = DzhzTheme.type.note,
                        color = dangerColor,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextField(
                    value = remoteDir,
                    onValueChange = onRemoteDir,
                    label = strings.webdavRemoteDirLabel,
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                if (remoteDirError != null) {
                    Text(
                        text = remoteDirError,
                        style = DzhzTheme.type.note,
                        color = dangerColor,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            TextField(
                value = username,
                onValueChange = onUsername,
                label = strings.webdavUsernameLabel,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            TextField(
                value = password,
                onValueChange = onPassword,
                label = if (hasSavedPassword && password.isEmpty()) strings.webdavPasswordSavedLabel
                else strings.webdavPasswordLabel,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().sensitive(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            )
        }
    }
}

@Composable
internal fun WebDavConfigSummaryCard(
    record: WebDavSyncRecord,
    autoSyncState: AutoSyncState,
    hasSyncEngine: Boolean,
    isBusy: Boolean,
    onEdit: () -> Unit,
) {
    val strings = SettingsStrings.current
    val statusLine = when {
        hasSyncEngine && autoSyncState.lastAtMs > 0L ->
            strings.webdavLastSync(formatBackupTime(autoSyncState.lastAtMs))
        record.lastUploadAtMs > 0L ->
            strings.webdavLastBackup(formatBackupTime(record.lastUploadAtMs))
        else -> strings.webdavNeverBackedUp
    }
    SolidCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = extractHostName(record.serverUrl),
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Medium,
                        color = DzhzTheme.colors.ink,
                    )
                    Text(
                        text = statusLine,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                AppIconButton(onClick = onEdit, enabled = !isBusy) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = strings.webdavEditConfig,
                        tint = DzhzTheme.colors.muted,
                    )
                }
            }
            SectionDivider(0.dp, 0.dp)
            FieldRow(strings.webdavFieldServerUrl, record.serverUrl)
            FieldRow(strings.webdavFieldRemoteDir, displayRemoteDir(record.remoteDir))
            if (record.username.isNotBlank()) {
                FieldRow(strings.webdavFieldUsername, record.username)
            }
        }
    }
}

@Composable
internal fun WebDavCoreActionsSection(
    isProxy: Boolean,
    hasSyncEngine: Boolean,
    pendingConfirmReason: String,
    canOperate: Boolean,
    onUpload: () -> Unit,
    onSyncNow: (Boolean) -> Unit,
    onPull: () -> Unit,
) {
    val strings = SettingsStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            isProxy -> PillButton(
                text = strings.webdavSyncNow,
                onClick = { onSyncNow(false) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                primary = true,
            )
            hasSyncEngine -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PillButton(
                    text = strings.webdavSyncNow,
                    onClick = { onSyncNow(false) },
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    primary = true,
                )
                PillButton(
                    text = strings.webdavPullRestore,
                    onClick = onPull,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                )
            }
            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PillButton(
                    text = strings.webdavUploadBackup,
                    onClick = onUpload,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    primary = true,
                )
                PillButton(
                    text = strings.webdavPullRestore,
                    onClick = onPull,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                )
            }
        }
        if ((isProxy || hasSyncEngine) && pendingConfirmReason.isNotBlank()) {
            NoticeBar(pendingConfirmReason, tone = NoticeTone.Warning)
            PillButton(
                text = strings.webdavConfirmContinueSync,
                onClick = { onSyncNow(true) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                danger = true,
            )
        }
    }
}

@Composable
internal fun WebDavBottomCaptions(
    platformNotice: String?,
    persistCredentialsSupported: Boolean,
) {
    val strings = SettingsStrings.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = strings.webdavCaptionExcluded,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        if (!persistCredentialsSupported) {
            Text(
                text = strings.webdavCaptionSessionPassword,
                style = DzhzTheme.type.note,
                color = SemanticColors.current.warning.foreground,
            )
        }
        if (!platformNotice.isNullOrBlank()) {
            Text(
                text = platformNotice,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}

@Composable
internal fun WebDavClearConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = SettingsStrings.current
    RoundDialog(
        show = true,
        title = strings.webdavClearDialogTitle,
        summary = strings.webdavClearDialogSummary,
        onDismissRequest = onDismiss,
    ) {
        DialogButtons(strings.webdavClearDialogConfirm, onConfirm, cancel = CommonStrings.current.cancel, onCancel = onDismiss, danger = true)
    }
}

@Composable
internal fun WebDavStatusRow(
    busy: Boolean,
    busyLabel: String,
    status: BackupStatus?,
    onCancel: (() -> Unit)? = null,
) {
    if (busy) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoadingArc(size = 16.dp, strokeWidth = 2.dp)
            Text(
                text = busyLabel.ifBlank { SettingsStrings.current.webdavBusyDefault },
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.weight(1f),
            )
            if (onCancel != null) {
                PillButton(
                    text = CommonStrings.current.cancel,
                    onClick = onCancel,
                    primary = true, tonal = true,
                )
            }
        }
        return
    }
    val current = status ?: return
    NoticeBar(
        current.message,
        tone = when (current.tone) {
            BackupStatusTone.INFO -> NoticeTone.Info
            BackupStatusTone.SUCCESS -> NoticeTone.Success
            BackupStatusTone.WARNING -> NoticeTone.Warning
            BackupStatusTone.DANGER -> NoticeTone.Danger
        },
    )
}
