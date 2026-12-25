package com.xjtu.toolbox.archive.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.ui.components.appDangerTextButtonColors
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors
import com.xjtu.toolbox.ui.sensitive
import com.xjtu.toolbox.ui.theme.SemanticColor
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WebDavFormFields(
    serverUrl: String,
    remoteDir: String,
    username: String,
    password: String,
    enabled: Boolean,
    hasSavedPassword: Boolean = false,
    onServerUrl: (String) -> Unit,
    onRemoteDir: (String) -> Unit,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextField(
            value = serverUrl,
            onValueChange = onServerUrl,
            label = "WebDAV 主目录地址（如 https://dav.jianguoyun.com/dav/）",
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        )
        TextField(
            value = remoteDir,
            onValueChange = onRemoteDir,
            label = "备份子目录（默认 dzhz-backup，首次上传自动创建）",
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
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

@Composable
internal fun TransportPolicyNotice(state: UrlPolicyState, serverUrl: String, remoteDir: String) {
    if (state.blank) return
    val colors = SemanticColors.current
    val (text, color) = when {
        !state.valid -> "地址格式不正确：${state.error ?: "请填写完整 URL"}" to colors.danger
        state.policy == UrlTransportPolicy.HTTPS -> "HTTPS 加密传输" to colors.success
        state.policy == UrlTransportPolicy.LOCAL_HTTP ->
            "局域网明文 HTTP：仅在可信内网使用，Android/浏览器默认可能拦截" to colors.warning
        else -> "非局域网地址必须使用 HTTPS，已禁止明文上传/下载" to colors.danger
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeBanner(text, color)
        if (state.valid && state.policy != UrlTransportPolicy.INSECURE_PUBLIC_HTTP) {
            previewBackupFileUrl(serverUrl, remoteDir).fold(
                onSuccess = { NoticeBanner("备份位置：$it", colors.info) },
                onFailure = { NoticeBanner("备份目录不正确：${errorTextOf(it)}", colors.danger) },
            )
        }
    }
}

@Composable
internal fun WebDavNotices(platformNotice: String?, persistCredentialsSupported: Boolean) {
    val colors = SemanticColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeBanner("直接填网盘 WebDAV 主目录地址即可，无需手动建文件夹，首次上传自动创建备份目录", colors.info)
        if (!platformNotice.isNullOrBlank()) NoticeBanner(platformNotice, colors.info)
        if (!persistCredentialsSupported) {
            NoticeBanner("当前平台密码仅本次会话有效，刷新后需重新输入", colors.warning)
        }
        NoticeBanner("默认不包含校园账号密码、Cookie、会话令牌与 AI API Key", colors.info)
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

@Composable
internal fun WebDavActions(
    canOperate: Boolean,
    canClear: Boolean,
    showDirectTransferActions: Boolean = true,
    showUpload: Boolean = true,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onUpload: () -> Unit,
    onPull: () -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                text = "保存配置",
                onClick = onSave,
                modifier = Modifier.weight(1f),
                enabled = canOperate,
                colors = appTonalTextButtonColors(),
            )
            TextButton(
                text = "测试连接",
                onClick = onTest,
                modifier = Modifier.weight(1f),
                enabled = canOperate,
                colors = appTonalTextButtonColors(),
            )
        }
        if (showDirectTransferActions) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showUpload) {
                    TextButton(
                        text = "上传备份",
                        onClick = onUpload,
                        modifier = Modifier.weight(1f),
                        enabled = canOperate,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
                TextButton(
                    text = "拉取恢复",
                    onClick = onPull,
                    modifier = Modifier.weight(1f),
                    enabled = canOperate,
                    colors = appTonalTextButtonColors(),
                )
            }
        }
        TextButton(
            text = "清除配置",
            onClick = onClear,
            modifier = Modifier.fillMaxWidth(),
            enabled = canClear,
            colors = appDangerTextButtonColors(),
        )
    }
}
