package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.showBriefMessage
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
        onFailure = { BackupStatus("连接未成功：${errorTextOf(it)}", BackupStatusTone.DANGER) },
    )
}

internal suspend fun performUpload(
    host: RemoteBackupHost,
    onConfigChanged: () -> Unit,
    onProgress: (String) -> Unit,
    configSnapshot: WebDavConfig = host.store.toWebDavConfig(),
    channel: RemoteBackupChannel = host.channel,
): BackupStatus {
    if (host.proxySyncActions != null) {
        onProgress("正在通过服务端执行同步…")
        return performSyncNow(host, SyncTrigger.MANUAL_UPLOAD, force = false, onChanged = onConfigChanged)
    }
    if (host.syncEngine != null) {
        // 引擎端的 syncNow 为双向对账，可能直接改写本地且绕过导入预览/自动同步开关；
        // 因此不再提供仅上传入口，请使用「立即同步」或「拉取恢复」。
        return BackupStatus("请使用「立即同步」或「拉取恢复」（带预览）", BackupStatusTone.INFO)
    }
    val bytes = host.exportArchiveZip().getOrElse {
        return BackupStatus("导出存档未完成：${errorTextOf(it)}", BackupStatusTone.DANGER)
    }
    val sizeText = formatByteSize(bytes.size.toLong())
    if (bytes.size > LARGE_BACKUP_WARN_BYTES) {
        showBriefMessage("备份包较大（$sizeText），正在继续上传…")
        onProgress("备份包 $sizeText，正在上传…")
    } else {
        onProgress("正在上传 $sizeText…")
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
            BackupStatus("上传完成：${formatByteSize(recordedSize)}", BackupStatusTone.SUCCESS)
        },
        onFailure = { BackupStatus("上传未完成：${errorTextOf(it)}", BackupStatusTone.DANGER) },
    )
}

internal suspend fun performPull(
    channel: RemoteBackupChannel,
    onArchiveDownloaded: suspend (ByteArray) -> String?,
    onProgress: (String) -> Unit,
    configSnapshot: WebDavConfig? = null,
    syncEngine: UnifiedSyncEngine? = null,
): BackupStatus? {
    val result = when {
        syncEngine != null -> syncEngine.downloadForPreview()
        channel is WebDavBackupChannel && configSnapshot != null -> channel.downloadArchive(configSnapshot)
        else -> channel.downloadArchive()
    }
    val bytes = result.getOrElse {
        return BackupStatus("拉取未完成：${errorTextOf(it)}", BackupStatusTone.DANGER)
    }
    onProgress("正在校验备份包（${formatByteSize(bytes.size.toLong())}）…")
    return onArchiveDownloaded(bytes)?.let { BackupStatus(it, BackupStatusTone.DANGER) }
}

internal fun formatRemoteMeta(meta: RemoteBackupMeta): String {
    if (!meta.exists && !meta.dirExists) return "连接成功，主目录可用；首次上传时将自动创建备份目录"
    if (!meta.exists) return "连接成功，远端目录尚未存在备份文件"
    val sizeText = meta.sizeBytes?.takeIf { it >= 0L }?.let(::formatByteSize)
    val modified = meta.lastModified.orEmpty().trim()
    val detail = listOfNotNull(sizeText, modified.takeIf { it.isNotEmpty() }?.let { "更新于 $it" })
        .joinToString(" · ")
    return if (detail.isEmpty()) "连接成功，远端已有备份" else "连接成功，远端已有备份（$detail）"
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
    error.message?.takeIf { it.isNotBlank() } ?: "请检查网络与地址配置"

internal fun backupPreferenceSummary(record: WebDavSyncRecord): String {
    if (record.serverUrl.isBlank()) return "未配置 · 支持跨设备迁移存档"
    val hostName = extractHostName(record.serverUrl)
    val tail = if (record.lastUploadAtMs > 0L) "上次备份 ${formatBackupTime(record.lastUploadAtMs)}" else "尚未备份"
    return "$hostName · $tail"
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
