package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatByteSize
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.coroutines.Job
import kotlin.time.Clock

internal const val LARGE_BACKUP_WARN_BYTES = 20 * 1024 * 1024

internal enum class BackupStatusTone { INFO, SUCCESS, WARNING, DANGER }

internal data class BackupStatus(val message: String, val tone: BackupStatusTone)

/** 维护导入预览代次与镜像比对任务，避免取消或切换预览后写回过期结果。 */
internal class PreviewGuard {
    var token: Long = 0L
        private set
    var mirrorJob: Job? = null

    fun advanceAndCancel(): Long {
        token += 1L
        mirrorJob?.cancel()
        mirrorJob = null
        return token
    }

    fun isCurrent(captured: Long): Boolean = captured == token

    fun clearJobIfCurrent(captured: Long) {
        if (captured == token) mirrorJob = null
    }
}

internal suspend fun performConnectionTest(
    channel: RemoteBackupChannel,
    configSnapshot: WebDavConfig? = null,
    store: WebDavSyncStore? = null,
): BackupStatus {
    val result = if (channel is WebDavBackupChannel && configSnapshot != null) {
        channel.testConnection(configSnapshot)
    } else {
        channel.testConnection()
    }
    return result.fold(
        onSuccess = { meta ->
            if (store != null && (configSnapshot == null || isSameDestination(store.load(), configSnapshot))) {
                store.markConnectionTested(configSnapshot ?: store.toWebDavConfig())
            }
            BackupStatus(formatRemoteMeta(meta), BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus(SettingsStrings.current.webdavConnectFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
    )
}

internal suspend fun performUpload(
    host: RemoteBackupHost,
    onConfigChanged: () -> Unit,
    onProgress: (String) -> Unit,
    configSnapshot: WebDavConfig = host.store.toWebDavConfig(),
    channel: RemoteBackupChannel = host.channel,
): BackupStatus {
    val strings = SettingsStrings.current
    if (host.proxySyncActions != null) {
        onProgress(strings.webdavBusyProxySync)
        return performSyncNow(host, SyncTrigger.MANUAL_UPLOAD, force = false, onChanged = onConfigChanged)
    }
    if (host.syncEngine != null) {
        // 引擎端的 syncNow 为双向对账，可能直接改写本地且绕过导入预览/自动同步开关；
        // 因此不再提供仅上传入口，请使用「立即同步」或「拉取恢复」。
        return BackupStatus(strings.webdavUseSyncOrPull, BackupStatusTone.INFO)
    }
    val bytes = host.exportArchiveZip().getOrElse {
        return BackupStatus(strings.webdavExportFailed(errorTextOf(it)), BackupStatusTone.DANGER)
    }
    val sizeText = formatByteSize(bytes.size.toLong())
    if (bytes.size > LARGE_BACKUP_WARN_BYTES) {
        showBriefMessage(strings.webdavLargeBackupToast(sizeText))
        onProgress(strings.webdavBusyUploadLarge(sizeText))
    } else {
        onProgress(strings.webdavBusyUploadSize(sizeText))
    }
    val result = if (channel is WebDavBackupChannel) {
        channel.uploadArchive(bytes, configSnapshot)
    } else {
        channel.uploadArchive(bytes)
    }
    return result.fold(
        onSuccess = { meta ->
            val recordedSize = meta.sizeBytes?.takeIf { it > 0L } ?: bytes.size.toLong()
            if (isSameDestination(host.store.load(), configSnapshot)) {
                host.store.recordUpload(recordedSize, meta.etag, Clock.System.now().toEpochMilliseconds())
                onConfigChanged()
            }
            BackupStatus(strings.webdavUploadDone(formatByteSize(recordedSize)), BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus(strings.webdavUploadFailed(errorTextOf(it)), BackupStatusTone.DANGER) },
    )
}

internal suspend fun performPull(
    channel: RemoteBackupChannel,
    onArchiveDownloaded: suspend (ByteArray) -> String?,
    onProgress: (String) -> Unit,
    configSnapshot: WebDavConfig? = null,
    syncEngine: UnifiedSyncEngine? = null,
): BackupStatus? {
    val strings = SettingsStrings.current
    val result = when {
        syncEngine != null -> syncEngine.downloadForPreview()
        channel is WebDavBackupChannel && configSnapshot != null -> channel.downloadArchive(configSnapshot)
        else -> channel.downloadArchive()
    }
    val bytes = result.getOrElse {
        return BackupStatus(strings.webdavPullFailed(errorTextOf(it)), BackupStatusTone.DANGER)
    }
    onProgress(strings.webdavBusyVerifyPack(formatByteSize(bytes.size.toLong())))
    return onArchiveDownloaded(bytes)?.let { BackupStatus(it, BackupStatusTone.DANGER) }
}

internal fun formatRemoteMeta(meta: RemoteBackupMeta): String {
    val strings = SettingsStrings.current
    if (!meta.exists && !meta.dirExists) return strings.webdavMetaDirAutoCreate
    if (!meta.exists) return strings.webdavMetaNoBackup
    val sizeText = meta.sizeBytes?.takeIf { it >= 0L }?.let(::formatByteSize)
    val modified = meta.lastModified.orEmpty().trim()
    val detail = listOfNotNull(sizeText, modified.takeIf { it.isNotEmpty() }?.let { strings.webdavMetaUpdatedAt(it) })
        .joinToString(" · ")
    return if (detail.isEmpty()) strings.webdavMetaHasBackup else strings.webdavMetaHasBackupDetail(detail)
}

internal fun previewBackupFileUrl(serverUrl: String, remoteDir: String): Result<String> {
    val base = com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy.validateServerUrl(serverUrl.trim())
        .getOrElse { return Result.failure(it) }
    val rawDir = remoteDir.trim().ifEmpty { WebDavSyncRecord.DEFAULT_REMOTE_DIR }
    val cleanDir = com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy.normalizeRemoteDir(rawDir)
        .getOrElse { return Result.failure(it) }
    return Result.success(
        com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy.buildFileUrl(
            base,
            cleanDir,
            WebDavSyncRecord.DEFAULT_FILE_NAME,
        ),
    )
}

internal fun errorTextOf(error: Throwable): String =
    error.message?.takeIf { it.isNotBlank() } ?: SettingsStrings.current.webdavErrorFallback

internal fun backupPreferenceSummary(record: WebDavSyncRecord): String {
    val strings = SettingsStrings.current
    if (record.serverUrl.isBlank()) return strings.webdavSummaryUnconfigured
    val hostName = extractHostName(record.serverUrl)
    val tail = if (record.lastUploadAtMs > 0L) strings.webdavLastBackup(formatBackupTime(record.lastUploadAtMs)) else strings.webdavNeverBackedUp
    return strings.webdavSummaryHostStatus(hostName, tail)
}

internal fun extractHostName(serverUrl: String): String {
    val trimmed = serverUrl.trim()
    val authority = trimmed.substringAfter("://", trimmed)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    return authority.substringAfterLast('@').ifBlank { trimmed }
}

internal fun formatBackupTime(epochMs: Long): String {
    val dt = campusDateTimeOf(epochMs)
    return "${dt.year}-${formatTwoDigits(dt.month.ordinal + 1)}-${formatTwoDigits(dt.day)} " +
        "${formatTwoDigits(dt.hour)}:${formatTwoDigits(dt.minute)}"
}
