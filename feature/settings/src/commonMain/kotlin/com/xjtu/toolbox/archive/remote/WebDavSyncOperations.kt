package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlin.time.Clock

internal suspend fun performSyncNow(
    host: RemoteBackupHost,
    trigger: SyncTrigger = SyncTrigger.MANUAL_SYNC,
    force: Boolean = false,
    onChanged: () -> Unit = {},
): BackupStatus {
    val strings = SettingsStrings.current
    val proxy = host.proxySyncActions
    if (proxy != null) {
        return proxy.runSync(trigger, force).fold(
            onSuccess = { outcome ->
                host.store.recordAutoSyncOutcome(outcome, Clock.System.now().toEpochMilliseconds())
                onChanged()
                statusForSyncOutcome(outcome)
            },
            onFailure = { BackupStatus(strings.webdavSyncFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
        )
    }
    val engine = host.syncEngine ?: return BackupStatus(strings.webdavSyncNotEnabled, BackupStatusTone.INFO)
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
    val strings = SettingsStrings.current
    val result = host.proxySyncActions?.undoLastSync()
        ?: host.syncEngine?.undoLastAutoSync()
        ?: return BackupStatus(strings.webdavSyncNotEnabled, BackupStatusTone.INFO)
    return result.fold(
        onSuccess = { msg ->
            host.onUserLocalDataChanged()
            onChanged()
            BackupStatus(msg.ifBlank { strings.webdavUndoDone }, BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus(strings.webdavUndoFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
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
    val strings = SettingsStrings.current
    val result = host.proxySyncActions?.copyProfileLayoutFrom(slot)
        ?: host.syncEngine?.copyProfileLayoutFrom(slot)
        ?: return BackupStatus(strings.webdavSyncNotEnabled, BackupStatusTone.INFO)
    return result.fold(
        onSuccess = { msg ->
            host.onUserLocalDataChanged()
            onChanged()
            BackupStatus(msg.ifBlank { strings.webdavCopyProfileDone(formFactorLabel(slot)) }, BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus(strings.webdavCopyProfileFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
    )
}

internal fun statusForSyncOutcome(outcome: SyncOutcome, upload: Boolean = false): BackupStatus {
    val strings = SettingsStrings.current
    return when (outcome) {
        is SyncOutcome.Synced -> BackupStatus(
            if (upload) strings.webdavOutcomeUploadSummary(outcome.summary.ifBlank { "rev ${outcome.rev}" })
            else outcome.summary.ifBlank { strings.webdavOutcomeSyncDoneRev(outcome.rev) },
            BackupStatusTone.SUCCESS,
        )
        is SyncOutcome.UpToDate -> BackupStatus(
            if (upload) strings.webdavOutcomeUploadUpToDate else strings.webdavOutcomeUpToDate(outcome.rev),
            BackupStatusTone.SUCCESS,
        )
        is SyncOutcome.NeedsConfirmation -> BackupStatus(
            outcome.reason.ifBlank { strings.webdavOutcomeNeedsConfirm },
            BackupStatusTone.WARNING,
        )
        is SyncOutcome.PausedAuthError -> BackupStatus(
            outcome.message.ifBlank { strings.webdavOutcomePausedAuth },
            BackupStatusTone.DANGER,
        )
        is SyncOutcome.Skipped -> BackupStatus(
            if (upload) strings.webdavOutcomeUploadFailed(outcome.reason.ifBlank { strings.webdavOutcomeSkipped })
            else outcome.reason.ifBlank { strings.webdavOutcomeSkipped },
            BackupStatusTone.INFO,
        )
        is SyncOutcome.Failed -> BackupStatus(
            if (upload) strings.webdavOutcomeUploadFailed(outcome.message.ifBlank { strings.webdavOutcomeFailed })
            else outcome.message.ifBlank { strings.webdavOutcomeFailed },
            BackupStatusTone.DANGER,
        )
    }
}

internal fun formFactorLabel(formFactor: DeviceFormFactor): String {
    val strings = SettingsStrings.current
    return when (formFactor) {
        DeviceFormFactor.MOBILE_COMPACT -> strings.formFactorMobile
        DeviceFormFactor.TABLET_WIDE -> strings.formFactorTablet
        DeviceFormFactor.DESKTOP_WEB -> strings.formFactorDesktopWeb
    }
}
