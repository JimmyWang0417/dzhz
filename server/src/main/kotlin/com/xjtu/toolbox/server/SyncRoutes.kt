package com.xjtu.toolbox.server

import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.remote.WebDavSyncRecord
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy
import com.xjtu.toolbox.server.l10n.ServerStrings
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
data class SyncAutoStateDto(
    val enabled: Boolean, val intervalMinutes: Int, val syncSessions: Boolean,
    val syncMedia: Boolean, val syncProfile: Boolean, val pausedAuth: Boolean,
    val lastAtMs: Long, val lastRev: Long, val lastStatus: String,
    val pendingConfirmReason: String, val tested: Boolean, val canUndo: Boolean = false,
)

@Serializable
data class SyncConfigDto(
    val serverUrl: String, val remoteDir: String, val username: String, val hasPassword: Boolean,
    val lastUploadAtMs: Long, val lastUploadSizeBytes: Long, val lastDownloadAtMs: Long,
    val lastEtag: String, val autoSync: SyncAutoStateDto,
)

@Serializable
internal data class SyncConfigUpdateBody(
    val serverUrl: String? = null, val remoteDir: String? = null, val username: String? = null,
    val password: String? = null, val keepPassword: Boolean = false, val options: ServeSyncOptionsBody? = null,
)

/** Serve 专用的选项请求体：省略 `syncSessions` 时按「不同步对话」处理（服务器自有对话需操作者显式开启）。 */
@Serializable
internal data class ServeSyncOptionsBody(
    val enabled: Boolean = false,
    val intervalMinutes: Int = 120,
    val wifiOnly: Boolean = true,
    val syncSessions: Boolean = false,
    val syncMedia: Boolean = true,
    val syncProfile: Boolean = true,
) {
    fun toOptions() = SyncOptions(enabled, intervalMinutes, wifiOnly, syncSessions, syncMedia, syncProfile)
}

@Serializable
internal data class SyncMetaDto(
    val exists: Boolean, val fileName: String, val sizeBytes: Long? = null,
    val lastModified: String? = null, val etag: String? = null, val dirExists: Boolean = true,
)

@Serializable
internal data class SyncRunBody(val trigger: String? = null, val manualUpload: Boolean = false, val force: Boolean = false)

@Serializable
internal data class SyncRunResultDto(
    val status: String, val rev: Long? = null, val uploaded: Boolean = false,
    val appliedKeys: Int = 0, val deletedKeys: Int = 0, val appliedFiles: Int = 0,
    val blobsUploaded: Int = 0, val migratedLegacy: Boolean = false, val message: String = "",
    val statusCode: Int? = null, val retryAfterMs: Long = 0L,
    val localAccounts: List<String> = emptyList(), val remoteAccounts: List<String> = emptyList(),
)

@Serializable
internal data class SyncProfilesDto(val profiles: Map<String, SyncProfileRef>)

@Serializable
internal data class CopyProfileBody(val slotId: String? = null)

@Serializable
internal data class SyncMessageDto(val message: String)

internal fun Route.syncRoutes(host: ServeSyncHost) {
    route("sync") {
        get("config") { call.respond(ApiEnvelope.ok(host.getConfig())) }
        post("config") { handleSaveConfig(call, host) }
        delete("config") { call.runWrite { ApiEnvelope.ok(host.clearConfig()) } }
        post("test") {
            host.testConnection().fold(
                onSuccess = { m -> call.respond(ApiEnvelope.ok(SyncMetaDto(m.exists, m.fileName, m.sizeBytes, m.lastModified, m.etag, m.dirExists))) },
                onFailure = { call.respondSyncError(it, ServerStrings.current.actionTestWebdav) },
            )
        }
        post("run") {
            val body = call.receiveOrNull<SyncRunBody>() ?: SyncRunBody()
            val trigger = body.trigger?.trim()?.let { raw ->
                SyncTrigger.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            } ?: if (body.manualUpload) SyncTrigger.MANUAL_UPLOAD else SyncTrigger.MANUAL_SYNC
            call.respond(ApiEnvelope.ok(host.runSync(trigger, body.force).toDto()))
        }
        post("undo") {
            host.undoLastAutoSync().fold(
                onSuccess = { call.respond(ApiEnvelope.ok(SyncMessageDto(it))) },
                onFailure = { call.respondSyncError(it, ServerStrings.current.actionUndoAutoSync) },
            )
        }
        get("profiles") {
            host.listRemoteProfiles().fold(
                onSuccess = { call.respond(ApiEnvelope.ok(SyncProfilesDto(it))) },
                onFailure = { call.respondSyncError(it, ServerStrings.current.actionListRemoteProfiles) },
            )
        }
        post("copy-profile") {
            val body = call.receiveOrNull<CopyProfileBody>()
                ?: return@post call.respondBadRequestMessage(ServerStrings.current.syncCopyProfileBody)
            val slot = DeviceFormFactor.entries.firstOrNull { it.slotId == body.slotId?.trim() }
                ?: return@post call.respondBadRequestMessage(ServerStrings.current.syncUnknownProfileSlot(body.slotId.orEmpty()))
            host.copyProfileLayoutFrom(slot).fold(
                onSuccess = { call.respond(ApiEnvelope.ok(SyncMessageDto(it))) },
                onFailure = { call.respondSyncError(it, ServerStrings.current.actionCopyRemoteProfile) },
            )
        }
    }
}

private suspend fun handleSaveConfig(call: ApplicationCall, host: ServeSyncHost) {
    val body = call.receiveOrNull<SyncConfigUpdateBody>() ?: return call.respondBadRequestMessage(ServerStrings.current.syncInvalidJson)
    if (body.serverUrl == null && body.options == null) return call.respondBadRequestMessage(ServerStrings.current.syncConfigEmptyBody)
    if (body.options != null && body.options.intervalMinutes < 0) return call.respondBadRequestMessage(ServerStrings.current.syncNegativeInterval)
    val cleanUrl = body.serverUrl?.let { raw ->
        val v = WebDavUrlPolicy.validateServerUrl(raw.trim()).getOrElse { return call.respondBadRequestMessage(it.message ?: ServerStrings.current.syncInvalidServerUrl) }
        if (v.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP) return call.respondBadRequestMessage(ServerStrings.current.syncHttpsRequiredNonLan)
        v.baseUrl
    }
    val cleanDir = body.remoteDir?.let { raw ->
        WebDavUrlPolicy.normalizeRemoteDir(raw.trim().ifEmpty { WebDavSyncRecord.DEFAULT_REMOTE_DIR })
            .getOrElse { return call.respondBadRequestMessage(it.message ?: ServerStrings.current.syncInvalidRemoteDir) }
    }
    call.runWrite { ApiEnvelope.ok(host.saveConfig(cleanUrl, cleanDir, body.username?.trim(), body.password, body.keepPassword, body.options?.toOptions())) }
}

private suspend inline fun ApplicationCall.runWrite(block: () -> ApiEnvelope<SyncConfigDto>) {
    try { respond(block()) }
    catch (e: SyncReadOnlyException) { respondActionRejected(e.message ?: ServerStrings.current.syncReadOnly) }
    catch (e: SyncPrerequisiteException) { respondActionRejected(e.message ?: ServerStrings.current.syncTestFirst) }
    catch (e: IllegalArgumentException) { respondBadRequestMessage(e.message ?: ServerStrings.current.syncInvalidParams) }
}

private suspend fun ApplicationCall.respondSyncError(err: Throwable, what: String) = when (err) {
    is CancellationException -> throw err
    is SyncReadOnlyException -> respondActionRejected(err.message ?: ServerStrings.current.syncReadOnly)
    is IllegalArgumentException -> respondBadRequestMessage(err.message ?: ServerStrings.current.syncInvalidParams)
    else -> respondUpstreamFailure(err, what)
}

private fun SyncOutcome.toDto(): SyncRunResultDto = when (this) {
    is SyncOutcome.Synced -> SyncRunResultDto("SYNCED", rev, uploaded, appliedKeys, deletedKeys, appliedFiles, blobsUploaded, migratedLegacy, summary)
    is SyncOutcome.UpToDate -> SyncRunResultDto("UP_TO_DATE", rev, message = ServerStrings.current.syncUpToDate(rev))
    is SyncOutcome.NeedsConfirmation -> SyncRunResultDto("NEEDS_CONFIRMATION", deletedKeys = deletedKeysCount, message = reason, localAccounts = localAccounts.map(::maskedAccountId), remoteAccounts = remoteAccounts.map(::maskedAccountId))
    is SyncOutcome.PausedAuthError -> SyncRunResultDto("PAUSED_AUTH_ERROR", message = message, statusCode = statusCode)
    is SyncOutcome.Skipped -> SyncRunResultDto("SKIPPED", message = reason)
    is SyncOutcome.Failed -> SyncRunResultDto("FAILED", message = message, retryAfterMs = retryAfterMs)
}
