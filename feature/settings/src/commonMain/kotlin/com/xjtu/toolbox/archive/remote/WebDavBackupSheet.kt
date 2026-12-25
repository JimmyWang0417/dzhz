package com.xjtu.toolbox.archive.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    var activeJob by remember(host) { mutableStateOf<Job?>(null) }
    val dismissSheet = {
        activeJob?.cancel()
        onDismiss()
    }
    BackHandler(enabled = show) { dismissSheet() }

    val proxy = host.proxySyncActions
    val proxyRevision = proxy?.configRevision ?: 0
    val hasSavedPassword = proxy?.hasSavedPassword == true

    var serverUrl by remember(host) { mutableStateOf("") }
    var remoteDir by remember(host) { mutableStateOf(WebDavSyncRecord.DEFAULT_REMOTE_DIR) }
    var username by remember(host) { mutableStateOf("") }
    var password by remember(host) { mutableStateOf("") }
    var formDirty by remember(host) { mutableStateOf(false) }
    var loadedProxyRevision by remember(host) { mutableIntStateOf(-1) }
    var busy by remember(host) { mutableStateOf(false) }
    var busyLabel by remember(host) { mutableStateOf("") }
    var status by remember(host) { mutableStateOf<BackupStatus?>(null) }
    var autoSyncTick by remember(host) { mutableIntStateOf(0) }
    var remoteProfiles by remember(host) { mutableStateOf<Map<String, SyncProfileRef>>(emptyMap()) }

    DisposableEffect(host) {
        onDispose { activeJob?.cancel() }
    }
    LaunchedEffect(show) {
        if (!show) activeJob?.cancel()
    }

    LaunchedEffect(show, host) {
        if (!show) return@LaunchedEffect
        // 取消是协作式的，关闭后立刻重开时旧任务可能尚未收尾，先保留运行态避免并发操作。
        if (activeJob?.isActive == true) {
            busy = true
            return@LaunchedEffect
        }
        val loaded = host.store.load()
        serverUrl = loaded.serverUrl
        remoteDir = formatRemoteDirForInput(loaded.remoteDir)
        username = loaded.username
        password = loaded.password
        formDirty = false
        loadedProxyRevision = proxyRevision
        status = null
        busy = false
        busyLabel = ""
        autoSyncTick++
    }

    LaunchedEffect(show, host, proxyRevision) {
        if (!show || proxy == null || proxyRevision == loadedProxyRevision) return@LaunchedEffect
        loadedProxyRevision = proxyRevision
        if (activeJob?.isActive != true && !busy && !formDirty) {
            val loaded = host.store.load()
            serverUrl = loaded.serverUrl
            remoteDir = formatRemoteDirForInput(loaded.remoteDir)
            username = loaded.username
            password = loaded.password
        }
        autoSyncTick++
    }

    LaunchedEffect(show, host) {
        if (!show || host.syncEngine == null) return@LaunchedEffect
        var lastObserved = host.store.loadAutoSyncState()
        while (true) {
            delay(1_500L)
            val current = host.store.loadAutoSyncState()
            if (current != lastObserved) {
                lastObserved = current
                autoSyncTick++
                onConfigChanged()
            }
        }
    }

    val isBusy = busy || activeJob?.isActive == true
    val urlPolicy = remember(serverUrl) { evaluateServerUrl(serverUrl) }
    val blockedPublicHttp = urlPolicy.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP
    val canOperate = !isBusy && serverUrl.isNotBlank() && urlPolicy.valid && !blockedPublicHttp
    val hasDraft = serverUrl.isNotBlank() || username.isNotBlank() || password.isNotBlank()
    val isConfigured = remember(host, autoSyncTick, proxyRevision) { host.store.isConfigured() }
    val canClear = !isBusy && (hasDraft || isConfigured || hasSavedPassword)
    val autoSyncState = remember(host, autoSyncTick, proxyRevision) { host.store.loadAutoSyncState() }
    val destinationTested = remember(host, autoSyncTick, proxyRevision) { host.store.isCurrentDestinationTested() }
    val canUndo = remember(host, autoSyncTick, proxyRevision, hasSavedPassword) {
        if (proxy != null) isConfigured else host.syncEngine?.canUndoLastSync() == true
    }

    LaunchedEffect(show, host, proxyRevision, destinationTested, autoSyncState.lastRev) {
        if (!show || (proxy == null && host.syncEngine == null) || !destinationTested || autoSyncState.lastRev <= 0L) {
            return@LaunchedEffect
        }
        loadRemoteProfiles(host).onSuccess { remoteProfiles = it }
    }

    val applySaved: (Pair<String, String>) -> Unit = { (url, dir) ->
        serverUrl = url
        remoteDir = formatRemoteDirForInput(dir)
        autoSyncTick++
        onConfigChanged()
    }
    val notifyScheduleIfChanged: (AutoSyncState) -> Unit = { prev ->
        if (proxy == null) {
            val next = host.store.loadAutoSyncState()
            if (prev.pausedAuth != next.pausedAuth || prev.options != next.options) {
                host.onAutoSyncConfigChanged(next.options)
            }
        }
    }
    val launchTask: (String, suspend () -> BackupStatus?) -> Unit = { label, block ->
        busy = true
        busyLabel = label
        status = null
        var job: Job? = null
        job = scope.launch {
            try {
                status = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = BackupStatus(errorTextOf(e), BackupStatusTone.DANGER)
            } finally {
                busy = false
                busyLabel = ""
                autoSyncTick++
                if (activeJob === job) activeJob = null
            }
        }
        if (job.isActive) activeJob = job
    }
    val runAction: (String, suspend (RemoteBackupChannel, WebDavConfig) -> BackupStatus?) -> Unit = { label, block ->
        if (!isBusy) {
            if (proxy != null) {
                validateDraftConfig(serverUrl, remoteDir).onSuccess { (url, dir) ->
                    val needsPush = formDirty || !isConfigured
                    val cleanUser = username.trim()
                    val draftPassword = password
                    val keepPassword = draftPassword.isEmpty() && proxy.hasSavedPassword
                    launchTask(label) {
                        if (needsPush) {
                            proxy.saveConfig(
                                serverUrl = url,
                                remoteDir = dir,
                                username = cleanUser,
                                password = draftPassword.takeIf { it.isNotEmpty() },
                                keepPassword = keepPassword,
                                options = null,
                            ).onFailure {
                                return@launchTask BackupStatus("保存配置未完成：${errorTextOf(it)}", BackupStatusTone.DANGER)
                            }
                            formDirty = false
                            password = ""
                            applySaved(url to dir)
                        }
                        val snapshot = host.store.toWebDavConfig()
                        block(host.channel, snapshot)
                    }
                }.onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
            } else {
                val prevAutoState = host.store.loadAutoSyncState()
                saveValidatedConfig(host.store, serverUrl, remoteDir, username, password).onSuccess { saved ->
                    formDirty = false
                    applySaved(saved)
                    notifyScheduleIfChanged(prevAutoState)
                    val snapshot = host.store.toWebDavConfig()
                    val channel = host.channel
                    launchTask(label) { block(channel, snapshot) }
                }.onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
            }
        }
    }

    OverlayBottomSheet(
        show = show,
        title = "WebDAV 云端备份",
        insideMargin = DpSize(0.dp, 0.dp),
        backgroundColor = MiuixTheme.colorScheme.surface,
        onDismissRequest = dismissSheet,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WebDavFormFields(
                serverUrl, remoteDir, username, password, enabled = !isBusy,
                hasSavedPassword = hasSavedPassword,
                onServerUrl = { serverUrl = it; formDirty = true; status = null },
                onRemoteDir = { remoteDir = it; formDirty = true; status = null },
                onUsername = { username = it; formDirty = true; status = null },
                onPassword = { password = it; formDirty = true; status = null },
            )
            TransportPolicyNotice(urlPolicy, serverUrl, remoteDir)
            WebDavNotices(host.platformNotice, host.persistCredentialsSupported)
            if (host.syncEngine != null || proxy != null) {
                WebDavAutoSyncSection(
                    state = autoSyncState,
                    destinationTested = destinationTested,
                    formFactor = host.formFactor,
                    supportsWifiOnly = host.supportsWifiOnlyConstraint,
                    supportsSessionSync = host.supportsSessionSyncToggle,
                    defaultExpanded = proxy != null,
                    canOperate = canOperate,
                    isBusy = isBusy,
                    canUndo = canUndo,
                    remoteProfiles = remoteProfiles,
                    onOptionsChange = { next ->
                        if (proxy != null) {
                            if (!isBusy) launchTask("正在更新自动同步设置…") {
                                proxy.saveConfig(
                                    serverUrl = null,
                                    remoteDir = null,
                                    username = null,
                                    password = null,
                                    keepPassword = true,
                                    options = next,
                                ).fold(
                                    onSuccess = {
                                        host.store.saveAutoSyncOptions(next)
                                        autoSyncTick++
                                        onConfigChanged()
                                        BackupStatus("已更新自动同步设置", BackupStatusTone.SUCCESS)
                                    },
                                    onFailure = { BackupStatus("更新设置未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
                                )
                            }
                        } else {
                            host.store.saveAutoSyncOptions(next)
                            autoSyncTick++
                            host.onAutoSyncConfigChanged(next)
                        }
                    },
                    onSyncNow = { force ->
                        val effectiveForce = shouldForceSyncForDraft(
                            requestedForce = force,
                            confirmedRecord = host.store.load(),
                            hasPendingConfirm = host.store.loadAutoSyncState().pendingConfirmReason.isNotBlank(),
                            draftServerUrl = serverUrl,
                            draftRemoteDir = remoteDir,
                            draftUsername = username,
                        )
                        runAction(if (effectiveForce) "正在确认并继续同步…" else "正在同步…") { _, _ ->
                            performSyncNow(host, force = effectiveForce) {
                                autoSyncTick++
                                onConfigChanged()
                            }
                        }
                    },
                    onUndoLastSync = {
                        if (!isBusy) launchTask("正在撤销上次自动同步…") {
                            performUndoSync(host) {
                                autoSyncTick++
                                onConfigChanged()
                            }
                        }
                    },
                    onCopyProfileFrom = { slot ->
                        runAction("正在从${formFactorLabel(slot)}复制布局…") { _, _ ->
                            performCopyProfile(host, slot) {
                                autoSyncTick++
                                onConfigChanged()
                            }
                        }
                    },
                )
            }
            WebDavStatusRow(
                busy = isBusy,
                busyLabel = busyLabel,
                status = status,
                onCancel = {
                    activeJob?.cancel()
                    status = BackupStatus("已取消当前操作", BackupStatusTone.INFO)
                },
            )
            WebDavActions(
                canOperate = canOperate,
                canClear = canClear,
                showDirectTransferActions = proxy == null,
                // 统一同步引擎只有双向对账、没有仅上传语义；手动「上传」会静默改本地，故在引擎端隐藏，
                // 由「立即同步」（明确的对账动作）与「拉取恢复」（带导入预览）取代。
                showUpload = host.syncEngine == null,
                onSave = {
                    if (!isBusy) {
                        if (proxy != null) {
                            validateDraftConfig(serverUrl, remoteDir).onSuccess { (url, dir) ->
                                val cleanUser = username.trim()
                                val draftPassword = password
                                val keepPassword = draftPassword.isEmpty() && proxy.hasSavedPassword
                                launchTask("正在保存配置…") {
                                    proxy.saveConfig(
                                        serverUrl = url,
                                        remoteDir = dir,
                                        username = cleanUser,
                                        password = draftPassword.takeIf { it.isNotEmpty() },
                                        keepPassword = keepPassword,
                                        options = null,
                                    ).fold(
                                        onSuccess = {
                                            formDirty = false
                                            password = ""
                                            applySaved(url to dir)
                                            BackupStatus("已保存 WebDAV 配置", BackupStatusTone.SUCCESS)
                                        },
                                        onFailure = { BackupStatus("保存未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
                                    )
                                }
                            }.onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
                        } else {
                            val prevAutoState = host.store.loadAutoSyncState()
                            saveValidatedConfig(host.store, serverUrl, remoteDir, username, password)
                                .onSuccess {
                                    formDirty = false
                                    applySaved(it)
                                    notifyScheduleIfChanged(prevAutoState)
                                    status = BackupStatus("已保存 WebDAV 配置", BackupStatusTone.SUCCESS)
                                }
                                .onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
                        }
                    }
                },
                onTest = {
                    runAction("正在测试连接…") { channel, snapshot ->
                        val prevAutoState = host.store.loadAutoSyncState()
                        val result = performConnectionTest(channel, snapshot, host.store)
                        notifyScheduleIfChanged(prevAutoState)
                        result
                    }
                },
                onUpload = {
                    runAction("正在导出并上传备份…") { channel, snapshot ->
                        performUpload(host, onConfigChanged, { busyLabel = it }, snapshot, channel)
                    }
                },
                onPull = {
                    runAction("正在拉取远端备份…") { channel, snapshot ->
                        performPull(channel, onArchiveDownloaded, { busyLabel = it }, snapshot, host.syncEngine)
                    }
                },
                onClear = {
                    if (!isBusy) {
                        val clearLocalDraft = {
                            host.store.clear()
                            serverUrl = ""
                            remoteDir = WebDavSyncRecord.DEFAULT_REMOTE_DIR
                            username = ""
                            password = ""
                            formDirty = false
                            remoteProfiles = emptyMap()
                            autoSyncTick++
                        }
                        if (proxy != null) {
                            launchTask("正在清除配置…") {
                                proxy.clearConfig().fold(
                                    onSuccess = {
                                        clearLocalDraft()
                                        onConfigChanged()
                                        BackupStatus("已清除 WebDAV 配置", BackupStatusTone.INFO)
                                    },
                                    onFailure = { BackupStatus("清除未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
                                )
                            }
                        } else {
                            val prevAutoState = host.store.loadAutoSyncState()
                            clearLocalDraft()
                            notifyScheduleIfChanged(prevAutoState)
                            onConfigChanged()
                            status = BackupStatus("已清除 WebDAV 配置", BackupStatusTone.INFO)
                        }
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
