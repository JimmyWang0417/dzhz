package com.xjtu.toolbox.archive.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.TextField
import com.xjtu.toolbox.ui.components.appDangerTextButtonColors
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors
import com.xjtu.toolbox.ui.sensitive
import com.xjtu.toolbox.ui.theme.SemanticColor
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class WebDavScreenMode { UNCONFIGURED, CONFIGURED, EDITING }

internal fun resolveWebDavScreenMode(isConfigured: Boolean, editingConfig: Boolean): WebDavScreenMode = when {
    !isConfigured -> WebDavScreenMode.UNCONFIGURED
    editingConfig -> WebDavScreenMode.EDITING
    else -> WebDavScreenMode.CONFIGURED
}

internal fun serverUrlInputError(serverUrl: String, urlPolicy: UrlPolicyState): String? {
    if (urlPolicy.blank) return null
    if (serverUrl.trim().startsWith("http://", ignoreCase = true)) {
        return when (urlPolicy.policy) {
            UrlTransportPolicy.INSECURE_PUBLIC_HTTP ->
                "非局域网地址必须使用 HTTPS，已禁止明文 HTTP 上传/下载"
            UrlTransportPolicy.LOCAL_HTTP ->
                "明文 HTTP 仅限可信局域网，移动端或浏览器可能拦截，建议使用 HTTPS"
            else -> "建议使用 HTTPS；${urlPolicy.error ?: "请填写完整 URL"}"
        }
    }
    return if (!urlPolicy.valid) "地址格式不正确：${urlPolicy.error ?: "请填写完整 URL"}" else null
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
    val dangerColor = SemanticColors.current.danger.foreground
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextField(
                    value = serverUrl,
                    onValueChange = onServerUrl,
                    label = "WebDAV 主目录地址（如 https://dav.jianguoyun.com/dav/）",
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                if (serverUrlError != null) {
                    Text(
                        text = serverUrlError,
                        style = MiuixTheme.textStyles.footnote1,
                        color = dangerColor,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextField(
                    value = remoteDir,
                    onValueChange = onRemoteDir,
                    label = "备份子目录（默认 dzhz-backup，首次上传自动创建）",
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                if (remoteDirError != null) {
                    Text(
                        text = remoteDirError,
                        style = MiuixTheme.textStyles.footnote1,
                        color = dangerColor,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            TextField(
                value = username,
                onValueChange = onUsername,
                label = "用户名",
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            TextField(
                value = password,
                onValueChange = onPassword,
                label = if (hasSavedPassword && password.isEmpty()) "密码 / 应用专用密码（已保存，留空保留）"
                else "密码 / 应用专用密码",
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
    val statusLine = when {
        hasSyncEngine && autoSyncState.lastAtMs > 0L ->
            "上次同步 ${formatBackupTime(autoSyncState.lastAtMs)}"
        record.lastUploadAtMs > 0L ->
            "上次备份 ${formatBackupTime(record.lastUploadAtMs)}"
        else -> "尚未备份"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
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
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = statusLine,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                IconButton(onClick = onEdit, enabled = !isBusy) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "编辑配置",
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
            SummaryDetailRow("服务器地址", record.serverUrl)
            SummaryDetailRow("备份目录", displayRemoteDir(record.remoteDir))
            if (record.username.isNotBlank()) {
                SummaryDetailRow("用户名", record.username)
            }
        }
    }
}

@Composable
private fun SummaryDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.width(68.dp),
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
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
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            isProxy -> TextButton(
                text = "立即同步",
                onClick = { onSyncNow(false) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            hasSyncEngine -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = "立即同步",
                    onClick = { onSyncNow(false) },
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "拉取恢复",
                    onClick = onPull,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = appTonalTextButtonColors(),
                )
            }
            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = "上传备份",
                    onClick = onUpload,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "拉取恢复",
                    onClick = onPull,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = appTonalTextButtonColors(),
                )
            }
        }
        if ((isProxy || hasSyncEngine) && pendingConfirmReason.isNotBlank()) {
            NoticeBanner(pendingConfirmReason, SemanticColors.current.warning)
            TextButton(
                text = "确认并继续同步",
                onClick = { onSyncNow(true) },
                modifier = Modifier.fillMaxWidth(),
                enabled = canOperate,
                colors = appDangerTextButtonColors(),
            )
        }
    }
}

@Composable
internal fun WebDavBottomCaptions(
    platformNotice: String?,
    persistCredentialsSupported: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "默认不包含校园账号密码、Cookie、会话令牌与 AI API Key",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (!persistCredentialsSupported) {
            Text(
                text = "当前平台密码仅本次会话有效，刷新后需重新输入",
                style = MiuixTheme.textStyles.footnote1,
                color = SemanticColors.current.warning.foreground,
            )
        }
        if (!platformNotice.isNullOrBlank()) {
            Text(
                text = platformNotice,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
internal fun WebDavClearConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = "清除 WebDAV 配置？",
        summary = "将移除当前服务器地址、备份目录、账号凭据和自动同步设置，不影响本地数据与远端备份文件。",
        onDismissRequest = onDismiss,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "清除",
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = appDangerTextButtonColors(),
            )
        }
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
            CircularProgressIndicator(size = 16.dp, strokeWidth = 2.dp)
            Text(
                text = busyLabel.ifBlank { "正在处理…" },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            if (onCancel != null) {
                TextButton(
                    text = "取消",
                    onClick = onCancel,
                    colors = appTonalTextButtonColors(),
                )
            }
        }
        return
    }
    val current = status ?: return
    val colors = SemanticColors.current
    val tint = when (current.tone) {
        BackupStatusTone.INFO -> colors.info
        BackupStatusTone.SUCCESS -> colors.success
        BackupStatusTone.WARNING -> colors.warning
        BackupStatusTone.DANGER -> colors.danger
    }
    NoticeBanner(current.message, tint)
}

@Composable
internal fun NoticeBanner(text: String, semanticColor: SemanticColor) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = semanticColor.foreground,
        modifier = Modifier.fillMaxWidth()
            .background(semanticColor.container, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
