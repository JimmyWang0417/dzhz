package com.xjtu.toolbox.archive.remote

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** 管理 WebDAV 云端备份页面的表单、同步任务、远端布局与导入预览状态。 */
@Stable
internal class WebDavBackupController(
    val host: RemoteBackupHost,
    private val scope: CoroutineScope,
    private val onConfigChanged: () -> Unit,
    private val onRestored: () -> Unit,
) {
    val proxy: RemoteProxySyncActions? = host.proxySyncActions
    val supportsSync: Boolean get() = proxy != null || host.syncEngine != null
    val hasSavedPassword: Boolean get() = proxy?.hasSavedPassword == true

    var serverUrl by mutableStateOf("")
    var remoteDir by mutableStateOf(WebDavSyncRecord.DEFAULT_REMOTE_DIR)
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var formDirty by mutableStateOf(false)
    var editingConfig by mutableStateOf(!host.store.isConfigured())
    var busy by mutableStateOf(false)
    var busyLabel by mutableStateOf("")
    var status by mutableStateOf<BackupStatus?>(null)
    var autoSyncTick by mutableIntStateOf(0)
    var remoteProfiles by mutableStateOf<Map<String, SyncProfileRef>>(emptyMap())
    var confirmClear by mutableStateOf(false)
    var menuExpanded by mutableStateOf(false)

    var pendingZipBytes by mutableStateOf<ByteArray?>(null)
    var mergePlan by mutableStateOf<ArchiveImportPlan?>(null)
    var mirrorPlan by mutableStateOf<ArchiveImportPlan?>(null)
    var importNote by mutableStateOf<String?>(null)
    var importBusy by mutableStateOf(false)
    var mirrorLoading by mutableStateOf(false)

    private var activeJob by mutableStateOf<Job?>(null)
    private var loadedProxyRevision = -1
    private val previewGuard = PreviewGuard()
    private var ownsPreview = false

    val isBusy: Boolean get() = busy || activeJob?.isActive == true
    val urlPolicy: UrlPolicyState get() = evaluateServerUrl(serverUrl)
    val serverUrlError: String? get() = serverUrlInputError(serverUrl, urlPolicy)
    val remoteDirError: String? get() = remoteDirInputError(remoteDir)
    val savedRecord: WebDavSyncRecord
        get() {
            autoSyncTick
            proxy?.configRevision
            return host.store.load()
        }
    val isConfigured: Boolean get() = savedRecord.serverUrl.isNotBlank()
    val mode: WebDavScreenMode get() = resolveWebDavScreenMode(isConfigured, editingConfig)
    val canOperate: Boolean
        get() = !isBusy && serverUrl.isNotBlank() && urlPolicy.valid &&
            urlPolicy.policy != UrlTransportPolicy.INSECURE_PUBLIC_HTTP && remoteDirError == null
    val canClear: Boolean
        get() = !isBusy && (
            serverUrl.isNotBlank() || username.isNotBlank() || password.isNotBlank() ||
                isConfigured || hasSavedPassword
            )
    val autoSyncState: AutoSyncState
        get() {
            autoSyncTick
            proxy?.configRevision
            return host.store.loadAutoSyncState()
        }
    val destinationTested: Boolean
        get() {
            autoSyncTick
            proxy?.configRevision
            return host.store.isCurrentDestinationTested()
        }
    val canUndo: Boolean
        get() {
            autoSyncTick
            proxy?.configRevision
            hasSavedPassword
            return if (proxy != null) isConfigured else host.syncEngine?.canUndoLastSync() == true
        }

    fun initialize(proxyRevision: Int) {
        loadFromStore(syncEditing = true)
        loadedProxyRevision = proxyRevision
        status = null
        busy = false
        busyLabel = ""
        autoSyncTick++
    }

    fun onProxyRevisionChanged(revision: Int) {
        if (proxy == null || revision == loadedProxyRevision) return
        loadedProxyRevision = revision
        if (activeJob?.isActive != true && !busy && !formDirty) {
            val wasConfigured = serverUrl.isNotBlank()
            loadFromStore(syncEditing = false)
            val nowConfigured = host.store.isConfigured()
            if (wasConfigured != nowConfigured) editingConfig = !nowConfigured
        }
        autoSyncTick++
    }

    suspend fun pollAutoSyncState() {
        if (host.syncEngine == null) return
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

    suspend fun refreshRemoteProfilesIfNeeded() {
        if (!supportsSync || !destinationTested || autoSyncState.lastRev <= 0L) return
        loadRemoteProfiles(host).onSuccess { remoteProfiles = it }
    }

    fun loadFromStore(syncEditing: Boolean) {
        val loaded = host.store.load()
        serverUrl = loaded.serverUrl
        remoteDir = formatRemoteDirForInput(loaded.remoteDir)
        username = loaded.username
        password = loaded.password
        formDirty = false
        if (syncEditing) editingConfig = loaded.serverUrl.isBlank()
    }

    fun updateServerUrl(value: String) {
        serverUrl = value
        formDirty = true
        status = null
    }

    fun updateRemoteDir(value: String) {
        remoteDir = value
        formDirty = true
        status = null
    }

    fun updateUsername(value: String) {
        username = value
        formDirty = true
        status = null
    }

    fun updatePassword(value: String) {
        password = value
        formDirty = true
        status = null
    }

    fun enterEdit() {
        loadFromStore(syncEditing = false)
        status = null
        editingConfig = true
    }

    fun cancelEdit() {
        loadFromStore(syncEditing = false)
        status = null
        editingConfig = false
    }

    fun saveAndTest() {
        val strings = SettingsStrings.current
        val prevAutoState = host.store.loadAutoSyncState()
        runAction(strings.webdavBusySaveAndTest, forceSave = true) { channel, snapshot ->
            val result = performConnectionTest(channel, snapshot, host.store)
            notifyScheduleIfChanged(prevAutoState)
            if (result.tone == BackupStatusTone.SUCCESS) {
                editingConfig = false
                result
            } else {
                editingConfig = true
                result.copy(message = strings.webdavSavedWithError(result.message))
            }
        }
    }

    fun testConnection() {
        val prevAutoState = host.store.loadAutoSyncState()
        runAction(SettingsStrings.current.webdavBusyTest, forceSave = false) { channel, snapshot ->
            val result = performConnectionTest(channel, snapshot, host.store)
            notifyScheduleIfChanged(prevAutoState)
            result
        }
    }

    fun upload() {
        runAction(SettingsStrings.current.webdavBusyUpload, forceSave = false) { channel, snapshot ->
            performUpload(host, onConfigChanged, { busyLabel = it }, snapshot, channel)
        }
    }

    fun pull() {
        runAction(SettingsStrings.current.webdavBusyPull, forceSave = false) { channel, snapshot ->
            performPull(channel, ::handleArchiveDownloaded, { busyLabel = it }, snapshot, host.syncEngine)
        }
    }

    fun syncNow(force: Boolean) {
        val strings = SettingsStrings.current
        val effectiveForce = shouldForceSyncForDraft(
            requestedForce = force,
            confirmedRecord = host.store.load(),
            hasPendingConfirm = host.store.loadAutoSyncState().pendingConfirmReason.isNotBlank(),
            draftServerUrl = serverUrl,
            draftRemoteDir = remoteDir,
            draftUsername = username,
        )
        runAction(if (effectiveForce) strings.webdavBusyConfirmSync else strings.webdavBusySync, forceSave = false) { _, _ ->
            performSyncNow(host, force = effectiveForce) {
                autoSyncTick++
                onConfigChanged()
            }
        }
    }

    fun undoLastSync() {
        if (isBusy) return
        launchTask(SettingsStrings.current.webdavBusyUndo) {
            performUndoSync(host) {
                autoSyncTick++
                onConfigChanged()
            }
        }
    }

    fun copyProfileFrom(slot: DeviceFormFactor) {
        runAction(SettingsStrings.current.webdavBusyCopyProfile(formFactorLabel(slot)), forceSave = false) { _, _ ->
            performCopyProfile(host, slot) {
                autoSyncTick++
                onConfigChanged()
            }
        }
    }

    fun updateAutoSyncOptions(next: SyncOptions) {
        val remoteProxy = proxy
        if (remoteProxy == null) {
            host.store.saveAutoSyncOptions(next)
            autoSyncTick++
            host.onAutoSyncConfigChanged(next)
            return
        }
        if (isBusy) return
        val strings = SettingsStrings.current
        launchTask(strings.webdavBusyUpdateAutoSync) {
            remoteProxy.saveConfig(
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
                    BackupStatus(strings.webdavAutoSyncUpdated, BackupStatusTone.SUCCESS)
                },
                onFailure = { BackupStatus(strings.webdavAutoSyncUpdateFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
            )
        }
    }

    fun confirmClearConfig() {
        confirmClear = false
        if (isBusy) return
        val strings = SettingsStrings.current
        val remoteProxy = proxy
        if (remoteProxy != null) {
            launchTask(strings.webdavBusyClear) {
                remoteProxy.clearConfig().fold(
                    onSuccess = {
                        clearLocalDraft()
                        onConfigChanged()
                        BackupStatus(strings.webdavConfigCleared, BackupStatusTone.INFO)
                    },
                    onFailure = { BackupStatus(strings.webdavClearFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
                )
            }
            return
        }
        val prevAutoState = host.store.loadAutoSyncState()
        clearLocalDraft()
        notifyScheduleIfChanged(prevAutoState)
        onConfigChanged()
        status = BackupStatus(strings.webdavConfigCleared, BackupStatusTone.INFO)
    }

    fun cancelActiveTask() {
        activeJob?.cancel()
        status = BackupStatus(SettingsStrings.current.webdavActionCancelled, BackupStatusTone.INFO)
    }

    fun loadMirrorPreview() {
        val bytes = pendingZipBytes ?: return
        if (mirrorPlan != null || mirrorLoading) return
        val token = previewGuard.token
        mirrorLoading = true
        ownsPreview = true
        var job: Job? = null
        job = scope.launch {
            try {
                when (val outcome = runPlanSafely(host, bytes, ArchiveImportMode.MIRROR)) {
                    is ArchivePlanOutcome.Ok ->
                        if (previewGuard.isCurrent(token)) mirrorPlan = outcome.plan
                    is ArchivePlanOutcome.Failed ->
                        if (previewGuard.isCurrent(token)) importNote = SettingsStrings.current.webdavMirrorDiffFailed(outcome.reason)
                }
            } finally {
                if (previewGuard.isCurrent(token)) {
                    mirrorLoading = false
                    previewGuard.clearJobIfCurrent(token)
                }
            }
        }
        if (previewGuard.isCurrent(token) && job.isActive) {
            previewGuard.mirrorJob = job
        }
    }

    fun applyImport(importMode: ArchiveImportMode) {
        val plan = if (importMode == ArchiveImportMode.MIRROR) mirrorPlan else mergePlan
        if (plan == null || importBusy) return
        importBusy = true
        scope.launch {
            try {
                applyPlanAndNotify(host, plan) {
                    autoSyncTick++
                    onConfigChanged()
                    onRestored()
                }
            } finally {
                importBusy = false
                clearPreview()
            }
        }
    }

    fun clearPreview() {
        previewGuard.advanceAndCancel()
        pendingZipBytes = null
        mergePlan = null
        mirrorPlan = null
        importNote = null
        mirrorLoading = false
        if (ownsPreview) {
            ownsPreview = false
            host.discardRemotePreview()
        }
    }

    fun dispose() {
        activeJob?.cancel()
        if (!importBusy) clearPreview()
    }

    private fun clearLocalDraft() {
        host.store.clear()
        serverUrl = ""
        remoteDir = WebDavSyncRecord.DEFAULT_REMOTE_DIR
        username = ""
        password = ""
        formDirty = false
        editingConfig = true
        remoteProfiles = emptyMap()
        autoSyncTick++
    }

    private fun applySaved(saved: Pair<String, String>) {
        serverUrl = saved.first
        remoteDir = formatRemoteDirForInput(saved.second)
        autoSyncTick++
        onConfigChanged()
    }

    private fun notifyScheduleIfChanged(prev: AutoSyncState) {
        if (proxy != null) return
        val next = host.store.loadAutoSyncState()
        if (prev.pausedAuth != next.pausedAuth || prev.options != next.options) {
            host.onAutoSyncConfigChanged(next.options)
        }
    }

    private fun launchTask(label: String, block: suspend () -> BackupStatus?) {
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

    private fun runAction(
        label: String,
        forceSave: Boolean,
        block: suspend (RemoteBackupChannel, WebDavConfig) -> BackupStatus?,
    ) {
        if (isBusy) return
        val remoteProxy = proxy
        if (remoteProxy != null) runProxyAction(remoteProxy, label, forceSave, block)
        else runDirectAction(label, block)
    }

    private fun runProxyAction(
        remoteProxy: RemoteProxySyncActions,
        label: String,
        forceSave: Boolean,
        block: suspend (RemoteBackupChannel, WebDavConfig) -> BackupStatus?,
    ) {
        validateDraftConfig(serverUrl, remoteDir).onSuccess { (url, dir) ->
            val needsPush = forceSave || formDirty || !isConfigured
            val cleanUser = username.trim()
            val draftPassword = password
            val keepPassword = draftPassword.isEmpty() && remoteProxy.hasSavedPassword
            launchTask(label) {
                if (needsPush) {
                    remoteProxy.saveConfig(
                        serverUrl = url,
                        remoteDir = dir,
                        username = cleanUser,
                        password = draftPassword.takeIf { it.isNotEmpty() },
                        keepPassword = keepPassword,
                        options = null,
                    ).onFailure {
                        return@launchTask BackupStatus(
                            SettingsStrings.current.webdavSaveConfigFailed(errorTextOf(it)),
                            BackupStatusTone.DANGER,
                        )
                    }
                    formDirty = false
                    password = ""
                    applySaved(url to dir)
                }
                block(host.channel, host.store.toWebDavConfig())
            }
        }.onFailure { status = BackupStatus(errorTextOf(it), BackupStatusTone.DANGER) }
    }

    private fun runDirectAction(
        label: String,
        block: suspend (RemoteBackupChannel, WebDavConfig) -> BackupStatus?,
    ) {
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

    private suspend fun handleArchiveDownloaded(bytes: ByteArray): String? {
        ownsPreview = true
        return when (val outcome = runPlanSafely(host, bytes, ArchiveImportMode.MERGE)) {
            is ArchivePlanOutcome.Ok -> {
                previewGuard.advanceAndCancel()
                pendingZipBytes = bytes
                mergePlan = outcome.plan
                mirrorPlan = null
                importNote = null
                mirrorLoading = false
                null
            }
            is ArchivePlanOutcome.Failed -> {
                val message = SettingsStrings.current.webdavInvalidArchive(outcome.reason)
                clearPreview()
                showBriefMessage(message)
                message
            }
        }
    }
}

private suspend fun runPlanSafely(
    host: RemoteBackupHost,
    zipBytes: ByteArray,
    mode: ArchiveImportMode,
): ArchivePlanOutcome = try {
    host.planRemoteZip(zipBytes, mode)
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    ArchivePlanOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: SettingsStrings.current.webdavParseIncomplete)
}

private suspend fun applyPlanAndNotify(
    host: RemoteBackupHost,
    plan: ArchiveImportPlan,
    onUpdated: () -> Unit,
) {
    val result = try {
        host.applyRemotePlan(plan)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ImportResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: SettingsStrings.current.webdavRetryLater)
    }
    when (result) {
        is ImportResult.Ok -> {
            host.store.recordDownload(Clock.System.now().toEpochMilliseconds())
            onUpdated()
            showBriefMessage(ArchiveImportPrompt.resultMessage(result))
        }
        is ImportResult.Failed -> showFailure(SettingsStrings.current.webdavRestoreFailed(result.reason))
    }
}
