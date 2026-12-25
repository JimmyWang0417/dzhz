package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncTrigger
import kotlin.time.Clock

internal suspend fun performSyncNow(
    host: RemoteBackupHost,
    trigger: SyncTrigger = SyncTrigger.MANUAL_SYNC,
    force: Boolean = false,
    onChanged: () -> Unit = {},
): BackupStatus {
    val proxy = host.proxySyncActions
    if (proxy != null) {
        return proxy.runSync(trigger, force).fold(
            onSuccess = { outcome ->
                host.store.recordAutoSyncOutcome(outcome, Clock.System.now().toEpochMilliseconds())
                onChanged()
                statusForSyncOutcome(outcome)
            },
            onFailure = { BackupStatus("同步未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
        )
    }
    val engine = host.syncEngine ?: return BackupStatus("当前平台未启用统一同步", BackupStatusTone.INFO)
    val prevPaused = host.store.loadAutoSyncState().pausedAuth
    val outcome = engine.syncNow(trigger, force)
    host.store.recordAutoSyncOutcome(outcome, Clock.System.now().toEpochMilliseconds())
    val nextState = host.store.loadAutoSyncState()
    if (prevPaused != nextState.pausedAuth) {
        host.onAutoSyncConfigChanged(nextState.options)
    }
    onChanged()
    return statusForSyncOutcome(outcome)
}

internal suspend fun performUndoSync(
    host: RemoteBackupHost,
    onChanged: () -> Unit = {},
): BackupStatus {
    val result = host.proxySyncActions?.undoLastSync()
        ?: host.syncEngine?.undoLastAutoSync()
        ?: return BackupStatus("当前平台未启用统一同步", BackupStatusTone.INFO)
    return result.fold(
        onSuccess = { msg ->
            host.onUserLocalDataChanged()
            onChanged()
            BackupStatus(msg.ifBlank { "已撤销上次自动同步" }, BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus("撤销未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
    )
}

internal suspend fun loadRemoteProfiles(host: RemoteBackupHost): Result<Map<String, SyncProfileRef>> {
    host.proxySyncActions?.let { return it.listProfiles() }
    return host.syncEngine?.listRemoteProfiles() ?: Result.success(emptyMap())
}

internal suspend fun performCopyProfile(
    host: RemoteBackupHost,
    slot: DeviceFormFactor,
    onChanged: () -> Unit = {},
): BackupStatus {
    val result = host.proxySyncActions?.copyProfileLayoutFrom(slot)
        ?: host.syncEngine?.copyProfileLayoutFrom(slot)
        ?: return BackupStatus("当前平台未启用统一同步", BackupStatusTone.INFO)
    return result.fold(
        onSuccess = { msg ->
            host.onUserLocalDataChanged()
            onChanged()
            BackupStatus(msg.ifBlank { "已复制${formFactorLabel(slot)}布局" }, BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus("复制布局未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
    )
}

internal fun statusForSyncOutcome(outcome: SyncOutcome, upload: Boolean = false): BackupStatus = when (outcome) {
    is SyncOutcome.Synced -> BackupStatus(
        if (upload) "上传完成：${outcome.summary.ifBlank { "rev ${outcome.rev}" }}"
        else outcome.summary.ifBlank { "同步完成（rev ${outcome.rev}）" },
        BackupStatusTone.SUCCESS,
    )
    is SyncOutcome.UpToDate -> BackupStatus(
        if (upload) "上传完成：已是最新" else "已是最新（rev ${outcome.rev}）",
        BackupStatusTone.SUCCESS,
    )
    is SyncOutcome.NeedsConfirmation -> BackupStatus(
        outcome.reason.ifBlank { "需要确认后继续同步" },
        BackupStatusTone.WARNING,
    )
    is SyncOutcome.PausedAuthError -> BackupStatus(
        outcome.message.ifBlank { "鉴权失败，已暂停自动同步" },
        BackupStatusTone.DANGER,
    )
    is SyncOutcome.Skipped -> BackupStatus(
        if (upload) "上传未完成：${outcome.reason.ifBlank { "已跳过同步" }}"
        else outcome.reason.ifBlank { "已跳过同步" },
        BackupStatusTone.INFO,
    )
    is SyncOutcome.Failed -> BackupStatus(
        if (upload) "上传未完成：${outcome.message.ifBlank { "同步未完成" }}"
        else outcome.message.ifBlank { "同步未完成" },
        BackupStatusTone.DANGER,
    )
}

internal fun formFactorLabel(formFactor: DeviceFormFactor): String = when (formFactor) {
    DeviceFormFactor.MOBILE_COMPACT -> "手机"
    DeviceFormFactor.TABLET_WIDE -> "平板"
    DeviceFormFactor.DESKTOP_WEB -> "桌面 / 网页"
}
