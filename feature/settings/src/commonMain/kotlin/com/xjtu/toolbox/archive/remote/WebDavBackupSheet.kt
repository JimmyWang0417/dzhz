package com.xjtu.toolbox.archive.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** WebDAV 云端备份配置与同步操作抽屉。 */
@Composable
fun WebDavBackupSheet(
    show: Boolean,
    host: RemoteBackupHost,
    scope: CoroutineScope,
    onConfigChanged: () -> Unit,
    onArchiveDownloaded: suspend (ByteArray) -> String?,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = show) { onDismiss() }

    var serverUrl by remember(host) { mutableStateOf("") }
    var remoteDir by remember(host) { mutableStateOf(WebDavSyncRecord.DEFAULT_REMOTE_DIR) }
    var username by remember(host) { mutableStateOf("") }
    var password by remember(host) { mutableStateOf("") }
    var activeJob by remember(host) { mutableStateOf<Job?>(null) }
    var busy by remember(host) { mutableStateOf(false) }
    var busyLabel by remember(host) { mutableStateOf("") }
    var status by remember(host) { mutableStateOf<BackupStatus?>(null) }

    LaunchedEffect(show, host) {
        if (!show) return@LaunchedEffect
        // 抽屉关闭不会取消进行中的请求，重开时保留运行态与表单快照避免并发操作。
        if (activeJob?.isActive == true) {
            busy = true
            return@LaunchedEffect
        }
        val loaded = host.store.load()
        serverUrl = loaded.serverUrl
        remoteDir = formatRemoteDirForInput(loaded.remoteDir)
        username = loaded.username
        password = loaded.password
        status = null
        busy = false
        busyLabel = ""
    }

    val isBusy = busy || activeJob?.isActive == true
    val urlPolicy = remember(serverUrl) { evaluateServerUrl(serverUrl) }
    val blockedPublicHttp = urlPolicy.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP
    val canOperate = !isBusy && serverUrl.isNotBlank() && urlPolicy.valid && !blockedPublicHttp
    val hasDraft = serverUrl.isNotBlank() || username.isNotBlank() || password.isNotBlank()
    val canClear = !isBusy && (hasDraft || host.store.isConfigured())

    val applySaved: (Pair<String, String>) -> Unit = { (url, dir) ->
        serverUrl = url
        remoteDir = formatRemoteDirForInput(dir)
        onConfigChanged()
    }
    val runAction: (String, suspend (RemoteBackupChannel, WebDavConfig) -> BackupStatus?) -> Unit = { label, block ->
        if (!isBusy) {
            saveValidatedConfig(host.store, serverUrl, remoteDir, username, password).onSuccess { saved ->
                applySaved(saved)
                val snapshot = host.store.toWebDavConfig()
                val channel = host.channel
                busy = true
                busyLabel = label
                status = null
                var job: Job? = null
                job = scope.launch {
                    try {
                        status = block(channel, snapshot)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        status = BackupStatus(errorTextOf(e), BackupStatusTone.DANGER)
                    } finally {
                        busy = false
                        busyLabel = ""
                        if (activeJob === job) activeJob = null
                    }
                }
                if (job.isActive) activeJob = job
            }.onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
        }
    }

    OverlayBottomSheet(
        show = show,
        title = "WebDAV 云端备份",
        insideMargin = DpSize(0.dp, 0.dp),
        backgroundColor = MiuixTheme.colorScheme.surface,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WebDavFormFields(
                serverUrl, remoteDir, username, password, enabled = !isBusy,
                onServerUrl = { serverUrl = it; status = null },
                onRemoteDir = { remoteDir = it; status = null },
                onUsername = { username = it; status = null },
                onPassword = { password = it; status = null },
            )
            TransportPolicyNotice(urlPolicy, serverUrl, remoteDir)
            WebDavNotices(host.platformNotice, host.persistCredentialsSupported)
            WebDavStatusRow(isBusy, busyLabel, status)
            WebDavActions(
                canOperate = canOperate,
                canClear = canClear,
                onSave = {
                    if (!isBusy) {
                        saveValidatedConfig(host.store, serverUrl, remoteDir, username, password)
                            .onSuccess {
                                applySaved(it)
                                status = BackupStatus("已保存 WebDAV 配置", BackupStatusTone.SUCCESS)
                            }
                            .onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
                    }
                },
                onTest = {
                    runAction("正在测试连接…") { channel, snapshot ->
                        performConnectionTest(channel, snapshot)
                    }
                },
                onUpload = {
                    runAction("正在导出并上传备份…") { channel, snapshot ->
                        performUpload(host, onConfigChanged, { busyLabel = it }, snapshot, channel)
                    }
                },
                onPull = {
                    runAction("正在拉取远端备份…") { channel, snapshot ->
                        performPull(channel, onArchiveDownloaded, { busyLabel = it }, snapshot)
                    }
                },
                onClear = {
                    if (!isBusy) {
                        host.store.clear()
                        serverUrl = ""
                        remoteDir = WebDavSyncRecord.DEFAULT_REMOTE_DIR
                        username = ""
                        password = ""
                        onConfigChanged()
                        status = BackupStatus("已清除 WebDAV 配置", BackupStatusTone.INFO)
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
