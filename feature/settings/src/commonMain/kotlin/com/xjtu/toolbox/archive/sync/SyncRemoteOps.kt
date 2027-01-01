package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException
import com.xjtu.toolbox.core.net.webdav.WebDavPreconditionFailedException
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException

internal sealed interface SyncStepResult<out T> {
    data class Ok<T>(val value: T) : SyncStepResult<T>
    data class Err(val outcome: SyncOutcome) : SyncStepResult<Nothing>
}

internal data class RemoteHead(
    val state: SyncState?,
    val etag: String?,
    val legacyBytes: ByteArray?,
    val migratedLegacy: Boolean,
)

internal sealed interface PushResult {
    data class Ok(
        val etag: String?,
        val sharedSha256: String,
        val profileSha256: String,
        val blobsUploaded: Int,
        val toDelete: List<String>,
    ) : PushResult

    data object Conflict : PushResult
    data class Error(val outcome: SyncOutcome) : PushResult
}

/** 远端读写、Blob 去重上传、乐观锁提交与旧快照裁剪。 */
internal object SyncRemoteOps {

    /**
     * 注意（混合版本）：首次提交 manifest 后，旧版 ZIP（[SyncPaths.LEGACY_ARCHIVE_FILE]）仅作为只读迁移源保留，
     * 只在 manifest 不存在时读取；之后旧客户端对 ZIP 的写入不会被引擎看到。升级后应停用旧版写入端。
     */
    suspend fun fetchRemoteHead(
        transport: SyncTransport,
        config: WebDavConfig,
        onFail: (String, Throwable?) -> SyncOutcome,
    ): SyncStepResult<RemoteHead> {
        val stateRes = transport.getObject(config, SyncPaths.STATE_FILE)
        stateRes.onSuccess { obj ->
            val state = SyncLegacyMigration.decodeState(obj.bytes)
                ?: return SyncStepResult.Err(onFail(SettingsStrings.current.syncErrInvalidStateJson, null))
            return SyncStepResult.Ok(RemoteHead(state, obj.etag, null, migratedLegacy = false))
        }
        val err = stateRes.exceptionOrNull()!!
        if (err is CancellationException) throw err
        if (err !is WebDavNotFoundException) return SyncStepResult.Err(classifyFailure(err, onFail))
        val legacyRes = transport.getObject(config, SyncPaths.LEGACY_ARCHIVE_FILE)
        legacyRes.onSuccess { obj ->
            return SyncStepResult.Ok(RemoteHead(null, null, obj.bytes, migratedLegacy = true))
        }
        val legacyErr = legacyRes.exceptionOrNull()!!
        if (legacyErr is CancellationException) throw legacyErr
        if (legacyErr is WebDavNotFoundException) {
            return SyncStepResult.Ok(RemoteHead(null, null, null, migratedLegacy = false))
        }
        return SyncStepResult.Err(classifyFailure(legacyErr, onFail))
    }

    suspend fun fetchProfile(
        transport: SyncTransport,
        config: WebDavConfig,
        slotId: String,
        ref: SyncProfileRef,
    ): Result<SyncProfilePayload> = runCatching {
        val obj = if (ref.path.isNotBlank()) {
            transport.getObject(config, ref.path).getOrThrow()
        } else if (ref.sha256.isNotBlank()) {
            transport.getObject(config, SyncPaths.profilePath(slotId, ref.sha256)).getOrElse { err ->
                if (err is CancellationException) throw err
                if (err is WebDavNotFoundException) {
                    transport.getObject(config, SyncPaths.profilePath(slotId)).getOrThrow()
                } else {
                    throw err
                }
            }
        } else {
            transport.getObject(config, SyncPaths.profilePath(slotId)).getOrThrow()
        }
        val strings = SettingsStrings.current
        if (ref.sha256.isNotBlank() && Sha256.hex(obj.bytes) != ref.sha256) {
            error(strings.syncErrProfileChecksum)
        }
        val payload = SyncLegacyMigration.decodeProfile(obj.bytes)
            ?: error(strings.syncErrProfileFormat)
        SyncLegacyMigration.decodeProfilePayload(payload)
        payload
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun loadRemoteBundle(
        transport: SyncTransport,
        config: WebDavConfig,
        head: RemoteHead,
        options: SyncOptions,
        formFactor: DeviceFormFactor,
        zipCodec: SyncZipCodec,
        localBlobBytes: Map<String, ByteArray>,
        scope: SyncScope,
        onFail: (String, Throwable?) -> SyncOutcome,
        supportsBinaryFiles: Boolean = true,
    ): SyncStepResult<SyncBundle> {
        val strings = SettingsStrings.current
        val includeBinaryFiles = options.syncMedia && supportsBinaryFiles
        if (head.legacyBytes != null) {
            val entries = runCatching { zipCodec.decode(head.legacyBytes) }
                .getOrElse {
                    if (it is CancellationException) throw it
                    return SyncStepResult.Err(onFail(strings.syncErrLegacyUnpack, it))
                }
            return runCatching {
                val full = scope.knowing(SyncLegacyMigration.accountIdsOf(entries))
                val (mine, held) = full.split(entries)
                full.splitShared(
                    SyncLegacyMigration.bundleFromArchiveEntries(
                        mine, null, null, emptyMap(), options.syncMedia, includeBinaryFiles,
                    ).copy(held = held),
                )
            }.fold(
                onSuccess = { SyncStepResult.Ok(it) },
                onFailure = {
                    if (it is CancellationException) throw it
                    SyncStepResult.Err(onFail(it.message ?: strings.syncErrLegacyDecode, it))
                },
            )
        }
        val state = head.state ?: return SyncStepResult.Ok(SyncBundle())
        val (sharedEntries, heldEntries) = scope.split(if (state.sharedPath.isNotBlank()) {
            val bytes = transport.getObject(config, state.sharedPath).getOrElse {
                if (it is CancellationException) throw it
                return SyncStepResult.Err(classifyFailure(it, onFail))
            }.bytes
            if (state.sharedSha256.isNotBlank() && Sha256.hex(bytes) != state.sharedSha256) {
                return SyncStepResult.Err(onFail(strings.syncErrSnapshotChecksum, null))
            }
            runCatching { zipCodec.decode(bytes) }
                .getOrElse {
                    if (it is CancellationException) throw it
                    return SyncStepResult.Err(onFail(strings.syncErrSnapshotUnpack, it))
                }
        } else emptyMap())
        val (ownBlobs, heldBlobs) = scope.splitBlobs(state.blobs)
        val profile = if (options.syncProfile && formFactor.slotId in state.profiles) {
            fetchProfile(transport, config, formFactor.slotId, state.profiles.getValue(formFactor.slotId))
                .getOrElse {
                    if (it is CancellationException) throw it
                    return SyncStepResult.Err(classifyFailure(it, onFail))
                }
        } else null
        val blobs = linkedMapOf<String, ByteArray>()
        if (options.syncMedia) {
            val settingsMediaShas = runCatching {
                SyncLegacyMigration.extractBlobShasFromEntries(sharedEntries)
            }.getOrElse {
                if (it is CancellationException) throw it
                return SyncStepResult.Err(onFail(it.message ?: strings.syncErrSnapshotDecode, it))
            }
            val shas = linkedSetOf<String>().apply {
                addAll(settingsMediaShas)
                if (includeBinaryFiles) {
                    ownBlobs.values.filter { it.kind == SyncValueCodec.KIND_BINARY_FILE }.forEach { add(it.sha256) }
                }
            }
            for (sha in shas) {
                val localHit = localBlobBytes[sha]
                if (localHit != null) {
                    blobs[sha] = localHit
                    continue
                }
                val bytes = transport.getObject(config, SyncPaths.blobPath(sha)).getOrElse {
                    if (it is CancellationException) throw it
                    return SyncStepResult.Err(classifyFailure(it, onFail))
                }.bytes
                if (Sha256.hex(bytes) != sha) {
                    return SyncStepResult.Err(onFail(strings.syncErrMediaChecksum(sha), null))
                }
                blobs[sha] = bytes
            }
        }
        // 旧版迁移时未开启布局同步：状态里没有本槽位的 profile 引用，开启后从保留的旧版归档恢复布局。
        val legacyProfileKeys = if (options.syncProfile && profile == null && formFactor.slotId !in state.profiles) {
            val legacyRes = transport.getObject(config, SyncPaths.LEGACY_ARCHIVE_FILE)
            val legacyErr = legacyRes.exceptionOrNull()
            if (legacyErr is CancellationException) throw legacyErr
            if (legacyErr != null && legacyErr !is WebDavNotFoundException) {
                return SyncStepResult.Err(classifyFailure(legacyErr, onFail))
            }
            legacyRes.getOrNull()?.let { obj ->
                runCatching {
                    SyncLegacyMigration.bundleFromArchiveEntries(
                        zipCodec.decode(obj.bytes), null, null, emptyMap(), false, false,
                    ).profileKeys
                }.getOrElse {
                    if (it is CancellationException) throw it
                    return SyncStepResult.Err(onFail(strings.syncErrLegacyProfile, it))
                }
            }
        } else null
        return runCatching {
            SyncLegacyMigration.bundleFromArchiveEntries(
                sharedEntries, profile, state.copy(blobs = ownBlobs), blobs, options.syncMedia, includeBinaryFiles,
            ).let { b ->
                scope.splitShared(
                    b.copy(
                        profileKeys = if (legacyProfileKeys.isNullOrEmpty()) b.profileKeys else legacyProfileKeys,
                        held = heldEntries.copy(blobs = heldBlobs),
                    ),
                )
            }
        }.fold(
            onSuccess = { SyncStepResult.Ok(it) },
            onFailure = {
                if (it is CancellationException) throw it
                SyncStepResult.Err(onFail(it.message ?: strings.syncErrSnapshotDecode, it))
            },
        )
    }

    suspend fun pushState(
        transport: SyncTransport,
        config: WebDavConfig,
        head: RemoteHead,
        ok: MergeOutcome.Ok,
        options: SyncOptions,
        nextRev: Long,
        formFactor: DeviceFormFactor,
        deviceId: String,
        deviceShort: String,
        provider: SyncSnapshotProvider,
        zipCodec: SyncZipCodec,
        ts: Long,
        onFail: (String, Throwable?) -> SyncOutcome,
        held: SyncHeld = SyncHeld(),
    ): PushResult {
        val strings = SettingsStrings.current
        if (head.state != null && head.etag == null) {
            return PushResult.Error(onFail(strings.syncErrMissingEtag, null))
        }
        var uploadedBlobs = 0
        for ((sha, bytes) in ok.blobsToUpload) {
            val path = SyncPaths.blobPath(sha)
            val blobExists = transport.headObject(config, path)
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()?.exists == true
            if (blobExists) continue
            transport.putObject(config, path, bytes, ContentType.Application.OctetStream).onFailure {
                if (it is CancellationException) throw it
                return PushResult.Error(classifyFailure(it, onFail))
            }
            uploadedBlobs++
        }
        // 迁移旧版归档时，本机用不上的二进制文件（别的账号的，或者这一端不支持）也要转为 Blob 并保留引用，避免首个 state.json 丢失。
        val mergedBlobs = LinkedHashMap(ok.mergedBlobs + held.blobs)
        if (head.migratedLegacy && head.legacyBytes != null && options.syncMedia) {
            val legacyEntries = runCatching { zipCodec.decode(head.legacyBytes) }.getOrElse {
                if (it is CancellationException) throw it
                return PushResult.Error(onFail(strings.syncErrLegacyUnpack, it))
            }
            for ((entryPath, bytes) in legacyEntries) {
                val (relPath, suffix) = ArchivePaths.parseFilePath(entryPath) ?: continue
                if (!ArchiveBinaryPaths.isBinaryRelPath(relPath)) continue
                val path = ArchivePaths.filePath(suffix, relPath)
                val refKey = SyncValueCodec.blobRefKey(SyncValueCodec.KIND_BINARY_FILE, path)
                if (mergedBlobs.containsKey(refKey)) continue
                val sha = Sha256.hex(bytes)
                mergedBlobs[refKey] = SyncBlobRef(
                    kind = SyncValueCodec.KIND_BINARY_FILE,
                    key = path,
                    sha256 = sha,
                    size = bytes.size.toLong(),
                    mime = SyncValueCodec.mimeForPath(relPath),
                )
                if (ok.blobsToUpload.containsKey(sha)) continue
                val blobPath = SyncPaths.blobPath(sha)
                val exists = transport.headObject(config, blobPath)
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()?.exists == true
                if (exists) continue
                transport.putObject(config, blobPath, bytes, ContentType.Application.OctetStream).onFailure {
                    if (it is CancellationException) throw it
                    return PushResult.Error(classifyFailure(it, onFail))
                }
                uploadedBlobs++
            }
        }
        val sharedBytes = zipCodec.encode(
            held.addEntriesTo(
                SyncLegacyMigration.encodeSharedSnapshotEntries(
                    ok.mergedAccounts, provider.createdBy, provider.appVersion,
                    held.addKeysTo(ok.mergedSharedStores), held.addRowsTo(ok.mergedSharedFiles), ts,
                ),
            )
        )
        val sharedSha = Sha256.hex(sharedBytes)
        val sharedPath = SyncPaths.sharedSnapshotPath(nextRev, deviceShort, sharedSha)
        transport.putObject(
            config = config,
            relativePath = sharedPath,
            bytes = sharedBytes,
            contentType = ContentType.Application.Zip,
            ifNoneMatch = "*",
        ).onFailure { err ->
            if (err is CancellationException) throw err
            if (err !is WebDavPreconditionFailedException) {
                return PushResult.Error(classifyFailure(err, onFail))
            }
            val existingBytes = transport.getObject(config, sharedPath).getOrElse { getErr ->
                if (getErr is CancellationException) throw getErr
                return PushResult.Error(classifyFailure(getErr, onFail))
            }.bytes
            if (Sha256.hex(existingBytes) != sharedSha) {
                return PushResult.Error(onFail(strings.syncErrSnapshotConflict, null))
            }
        }
        val profiles = linkedMapOf<String, SyncProfileRef>().apply { head.state?.profiles?.let(::putAll) }
        var profileSha = profiles[formFactor.slotId]?.sha256.orEmpty()
        if (options.syncProfile) {
            val payloadBytes = AppJson.encodeToString(
                SyncLegacyMigration.encodeProfilePayload(formFactor.slotId, ts, deviceId, ok.mergedProfile)
            ).encodeToByteArray()
            profileSha = Sha256.hex(payloadBytes)
            val profilePath = SyncPaths.profilePath(formFactor.slotId, profileSha)
            val profileExists = transport.headObject(config, profilePath)
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()?.exists == true
            if (!profileExists) {
                transport.putObject(config, profilePath, payloadBytes, ContentType.Application.Json)
                    .onFailure {
                        if (it is CancellationException) throw it
                        return PushResult.Error(classifyFailure(it, onFail))
                    }
            }
            profiles[formFactor.slotId] = SyncProfileRef(profileSha, ts, deviceId, path = profilePath)
        }
        val history = buildList {
            head.state?.sharedPath?.takeIf { it.isNotBlank() && it != sharedPath }?.let(::add)
            head.state?.previousSharedPaths?.filter { it.isNotBlank() && it != sharedPath }?.let(::addAll)
        }.distinct()
        val nextState = SyncState(
            schemaVersion = ok.nextBaseline.minimumSchemaVersion, rev = nextRev, updatedAt = ts, updatedBy = deviceId,
            sharedPath = sharedPath, sharedSha256 = sharedSha, profiles = profiles,
            blobs = mergedBlobs, accountIds = ok.mergedAccountIds, previousSharedPaths = history.take(1),
        )
        val putState = transport.putObject(
            config = config,
            relativePath = SyncPaths.STATE_FILE,
            bytes = AppJson.encodeToString(nextState).encodeToByteArray(),
            contentType = ContentType.Application.Json,
            ifMatch = head.etag,
            ifNoneMatch = if (head.state == null) "*" else null,
        )
        putState.onFailure { err ->
            if (err is CancellationException) throw err
            return if (err is WebDavPreconditionFailedException) PushResult.Conflict
            else PushResult.Error(classifyFailure(err, onFail))
        }
        return PushResult.Ok(putState.getOrNull()?.etag, sharedSha, profileSha, uploadedBlobs, history.drop(1))
    }

    /** 仅允许删除引擎自己命名空间内的共享快照：`shared/snapshot-<rev>-<dev>[-<sha>].zip`，不含路径穿越。 */
    internal fun isManagedSnapshotPath(path: String): Boolean =
        SNAPSHOT_PATH_REGEX.matches(path)

    private val SNAPSHOT_PATH_REGEX = Regex("^${SyncPaths.SHARED_DIR}/snapshot-\\d+-[A-Za-z0-9_]+(-[A-Fa-f0-9]+)?\\.zip$")

    suspend fun pruneOldSnapshots(transport: SyncTransport, config: WebDavConfig, paths: List<String>) {
        paths.filter(::isManagedSnapshotPath).forEach { path ->
            runCatching { transport.deleteObject(config, path) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    fun classifyFailure(err: Throwable, onFail: (String, Throwable?) -> SyncOutcome): SyncOutcome {
        val strings = SettingsStrings.current
        val msg = err.message.orEmpty()
        return when {
            "HTTP 401" in msg || ("401" in msg && "鉴权" in msg) -> // l10n-ignore
                SyncOutcome.PausedAuthError(msg.ifBlank { strings.syncErrAuth401 }, 401)
            "HTTP 403" in msg || ("403" in msg && "鉴权" in msg) -> // l10n-ignore
                SyncOutcome.PausedAuthError(msg.ifBlank { strings.syncErrAuth403 }, 403)
            else -> onFail(msg.ifBlank { strings.syncErrWebdavFailed }, err)
        }
    }
}
