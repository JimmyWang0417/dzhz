package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRegistry.SyncClass
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 统一 WebDAV 多端同步引擎：单目录、Pull-Before-Push、乐观锁 `If-Match`/`412` 重试、
 * 媒体 Blob 去重、分槽位布局、旧版 `dzhz-archive.zip` 平滑迁移、熔断退避与可撤销回滚。
 */
class UnifiedSyncEngine(
    val formFactor: DeviceFormFactor,
    val deviceId: String,
    val transport: SyncTransport,
    val loadConfig: () -> WebDavConfig,
    val loadOptions: () -> SyncOptions,
    val provider: SyncSnapshotProvider,
    val zipCodec: SyncZipCodec,
    val baselineStorage: SyncBaselineStorage,
    val rollbackStorage: SyncRollbackStorage,
    val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    val onOutcome: (SyncOutcome) -> Unit = {},
) {
    constructor(
        formFactor: DeviceFormFactor,
        deviceId: String,
        client: WebDavClient,
        loadConfig: () -> WebDavConfig,
        loadOptions: () -> SyncOptions,
        provider: SyncSnapshotProvider,
        zipCodec: SyncZipCodec,
        baselineStorage: SyncBaselineStorage,
        rollbackStorage: SyncRollbackStorage,
        nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        onOutcome: (SyncOutcome) -> Unit = {},
    ) : this(
        formFactor = formFactor,
        deviceId = deviceId,
        transport = WebDavSyncTransport(client),
        loadConfig = loadConfig,
        loadOptions = loadOptions,
        provider = provider,
        zipCodec = zipCodec,
        baselineStorage = baselineStorage,
        rollbackStorage = rollbackStorage,
        nowMs = nowMs,
        onOutcome = onOutcome,
    )

    private val mutex = Mutex()
    private val rollbackStore = SyncRollbackStore(rollbackStorage)
    private val deviceShort = SyncValueCodec.sanitizeDeviceShort(deviceId)
    private var consecutiveFailures = 0
    private var nextRetryAtMs = 0L

    suspend fun syncNow(trigger: SyncTrigger, force: Boolean = false): SyncOutcome = mutex.withLock {
        val config = loadConfig()
        if (config.serverUrl.isBlank()) return@withLock emit(SyncOutcome.Skipped(SettingsStrings.current.syncErrNotConfigured))
        val options = loadOptions()
        checkAutoGate(trigger, options)?.let { return@withLock emit(it) }
        val outcome = runSyncLoop(config, options, destinationKey(config), force)
        if (outcome is SyncOutcome.Synced || outcome is SyncOutcome.UpToDate) {
            consecutiveFailures = 0
            nextRetryAtMs = 0L
        }
        emit(outcome)
    }

    suspend fun uploadManualSnapshot(): Result<RemoteBackupMeta> = when (val outcome = syncNow(SyncTrigger.MANUAL_UPLOAD)) {
        is SyncOutcome.Synced -> Result.success(
            RemoteBackupMeta(exists = true, fileName = SyncPaths.STATE_FILE, lastModified = outcome.summary)
        )
        is SyncOutcome.UpToDate -> Result.success(RemoteBackupMeta(exists = true, fileName = SyncPaths.STATE_FILE))
        is SyncOutcome.PausedAuthError -> Result.failure(IllegalStateException(outcome.message))
        is SyncOutcome.NeedsConfirmation -> Result.failure(IllegalStateException(outcome.reason))
        is SyncOutcome.Skipped -> Result.failure(IllegalStateException(outcome.reason))
        is SyncOutcome.Failed -> Result.failure(outcome.cause ?: IllegalStateException(outcome.message))
    }

    suspend fun downloadForPreview(): Result<ByteArray> =
        SyncPreviewOps.downloadForPreview(loadConfig(), formFactor, transport, zipCodec, provider, nowMs())

    suspend fun listRemoteProfiles(): Result<Map<String, SyncProfileRef>> = runCatching {
        val stateObj = transport.getObject(loadConfig(), SyncPaths.STATE_FILE).getOrThrow()
        SyncLegacyMigration.decodeState(stateObj.bytes)?.profiles.orEmpty()
    }.onFailure { if (it is CancellationException) throw it }

    suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String> = mutex.withLock {
        SyncPreviewOps.copyProfileLayoutFrom(loadConfig(), slot, transport, provider, rollbackStore, nowMs())
    }

    fun canUndoLastSync(): Boolean = rollbackStore.canUndo()

    suspend fun undoLastAutoSync(): Result<String> = mutex.withLock {
        // 保留上次同步基线：撤回的新增键 / 还原的旧值在下一次同步中会被识别为本地修改或删除，不会静默被远端覆盖回来。
        rollbackStore.popLatest(provider.importTarget())
    }

    private suspend fun runSyncLoop(config: WebDavConfig, options: SyncOptions, destKey: String, force: Boolean): SyncOutcome {
        var reconcileBaseline: SyncBaseline? = null
        repeat(MAX_LOCK_RETRIES + 1) { attempt ->
            val fetched = when (val res = SyncRemoteOps.fetchRemoteHead(transport, config, ::failWithBackoff)) {
                is SyncStepResult.Err -> return res.outcome
                is SyncStepResult.Ok -> res.value
            }
            val target = provider.importTarget()
            val supportsRowFamily = target::supportsRowFamily
            val stored = reconcileBaseline ?: baselineStorage.load(destKey)
            val remoteVersion = fetched.state?.schemaVersion ?: 1
            if (stored != null && remoteVersion < stored.minimumSchemaVersion) {
                return failWithBackoff(SettingsStrings.current.syncErrVersionDowngrade)
            }
            val knownAccountIds = fetched.state?.accountIds.orEmpty() + stored?.accountIds.orEmpty() + stored?.localAccountIds.orEmpty()
            val local = runCatching { SyncBundleBuilder.buildLocalBundle(provider, options, knownAccountIds) }
                .getOrElse {
                    if (it is CancellationException) throw it
                    return failWithBackoff(it.message ?: SettingsStrings.current.syncErrReadLocalFailed, it)
                }
            val scope = SyncScope(provider, local.accounts, knownAccountIds)
            // 账号分区在本轮取快照时记下，发布前再核对（partition 为 null 的端不分区，不校验）
            val startPartition = runCatching { provider.importTarget().rowAccountPartition() }.getOrNull()
            // 上次之后换过账号，或者基线是旧版本存的，就不能只和基线比：新登录的账号本机和基线都没有，要去云端取
            val fastUpToDate = reconcileBaseline == null && stored?.localAccountIds == scope.accountIds && runCatching {
                fetched.state != null && stored?.minimumSchemaVersion == remoteVersion &&
                    (remoteVersion != 1 || !ArchiveRowFamilies.requiresMinuteKeys(local.files)) &&
                    SyncBundleBuilder.isFastUpToDate(
                        stored,
                        fetched.state,
                        local,
                        options,
                        formFactor,
                        supportsBinaryFiles = provider.supportsBinaryFiles,
                        supportsSessions = provider.supportsSessions,
                        supportsRowFamily = supportsRowFamily,
                    )
            }.getOrElse {
                if (it is CancellationException) throw it
                return failWithBackoff(it.message ?: SettingsStrings.current.syncErrVerifyLocalFailed, it)
            }
            if (fastUpToDate) {
                // 基线已与远端/本地一致：若上次在写基线后、标记完成前中断，这里补齐日志完成态。
                rollbackStore.commitPending()
                return SyncOutcome.UpToDate(fetched.state!!.rev)
            }
            val localDigest = SyncBundleBuilder.bundleDigest(local)
            val remote = when (
                val res = SyncRemoteOps.loadRemoteBundle(
                    transport, config, fetched, options, formFactor, zipCodec, local.blobBytes, scope, ::failWithBackoff,
                    supportsBinaryFiles = provider.supportsBinaryFiles,
                )
            ) {
                is SyncStepResult.Err -> return res.outcome
                is SyncStepResult.Ok -> res.value
            }
            val baseline = runCatching { stored?.let { scope.rebase(it, local, remote) } }
                .getOrElse { return failWithBackoff(it.message ?: SettingsStrings.current.syncErrMergeFailed, it) }
            val merge = runCatching {
                ThreeWayMerger.merge(
                    base = if (fetched.migratedLegacy) null else baseline,
                    local = local,
                    remote = remote,
                    config = MergeConfig(
                        formFactor = formFactor,
                        syncSessions = options.syncSessions,
                        syncMedia = options.syncMedia,
                        syncProfile = options.syncProfile,
                        force = force,
                        supportsBinaryFiles = provider.supportsBinaryFiles,
                        supportsSessions = provider.supportsSessions,
                        supportsRowFamily = supportsRowFamily,
                    ),
                )
            }.getOrElse {
                if (it is CancellationException) throw it
                return failWithBackoff(it.message ?: SettingsStrings.current.syncErrMergeFailed, it)
            }
            if (merge is MergeOutcome.NeedsConfirmation) {
                return SyncOutcome.NeedsConfirmation(
                    merge.reason, merge.deletedKeysCount, merge.localTotalKeys, merge.localAccounts, merge.remoteAccounts,
                )
            }
            // 目录一旦升级就保持新版。即使删到只剩一条，离线设备也可能还保有另一条预约。
            val merged = merge as MergeOutcome.Ok
            val upgrade = remoteVersion == 1 && ArchiveRowFamilies.requiresMinuteKeys(remote.held.addRowsTo(merged.mergedSharedFiles))
            val version = if (upgrade) MINUTE_SYNC_VERSION else remoteVersion
            val ok = merged.copy(
                nextBaseline = merged.nextBaseline.copy(minimumSchemaVersion = version, localAccountIds = scope.accountIds),
            )
            val shouldPush = upgrade || ok.remoteChanged || fetched.state == null || fetched.migratedLegacy
            val nextRev = if (shouldPush) (fetched.state?.rev ?: 0L) + 1L else fetched.state!!.rev
            val ts = nowMs()
            if (!shouldPush) {
                when (val check = checkDigestUnchanged(options, knownAccountIds, localDigest, attempt, startPartition)) {
                    is DigestCheck.Error -> return check.outcome
                    is DigestCheck.Changed -> return@repeat
                    is DigestCheck.Unchanged -> Unit
                }
                applyAndPersist(
                    destKey = destKey,
                    ok = ok,
                    rev = fetched.state!!.rev,
                    etag = fetched.etag,
                    sharedSha256 = fetched.state.sharedSha256,
                    profileSha256 = profileShaToPersist(options, baseline, fetched.state.profiles[formFactor.slotId]?.sha256.orEmpty()),
                    ts = ts,
                )?.let { return it }
                return buildSynced(nextRev, uploaded = false, ok, blobsUploaded = 0, migrated = false)
            }
            when (val check = checkDigestUnchanged(options, knownAccountIds, localDigest, attempt, startPartition)) {
                is DigestCheck.Error -> return check.outcome
                is DigestCheck.Changed -> return@repeat
                is DigestCheck.Unchanged -> Unit
            }
            // 先持久化待应用日志，再发布远端 manifest；发布失败/冲突则撤销本次新建的日志。
            val hadPendingBefore = rollbackStore.hasPending()
            var journaled = false
            SyncLocalApply.recordJournal(rollbackStore, provider, ok, nextRev, ts)
                .onSuccess { journaled = it }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    return failWithBackoff(err.message ?: SettingsStrings.current.syncErrRecordJournalFailed, err)
                }
            fun discardJournalIfUnpublished() {
                if (journaled && !hadPendingBefore) rollbackStore.discardPending()
            }
            if (startPartition != null) {
                val nowPartition = runCatching { provider.importTarget().rowAccountPartition() }.getOrNull()
                if (nowPartition != startPartition) {
                    discardJournalIfUnpublished()
                    return failWithBackoff(SettingsStrings.current.syncErrAccountChangedAborted)
                }
            }
            when (
                val pushed = SyncRemoteOps.pushState(
                    transport, config, fetched, ok, options, nextRev,
                    formFactor, deviceId, deviceShort, provider, zipCodec, ts, ::failWithBackoff, remote.held,
                )
            ) {
                is PushResult.Conflict -> {
                    discardJournalIfUnpublished()
                    if (attempt >= MAX_LOCK_RETRIES) return failWithBackoff(SettingsStrings.current.syncErrLockRetriesExhausted)
                    return@repeat
                }
                is PushResult.Error -> {
                    discardJournalIfUnpublished()
                    return pushed.outcome
                }
                is PushResult.Ok -> {
                    when (val check = checkDigestUnchanged(options, knownAccountIds, localDigest, attempt, startPartition)) {
                        is DigestCheck.Error -> return check.outcome
                        is DigestCheck.Changed -> {
                            reconcileBaseline = buildReconcileBaseline(options, baseline, local, ok, nextRev, pushed)
                            return@repeat
                        }
                        is DigestCheck.Unchanged -> Unit
                    }
                    applyAndPersist(
                        destKey = destKey,
                        ok = ok,
                        rev = nextRev,
                        etag = pushed.etag,
                        sharedSha256 = pushed.sharedSha256,
                        profileSha256 = profileShaToPersist(options, baseline, pushed.profileSha256),
                        ts = ts,
                        journaled = journaled,
                    )?.let { return it }
                    SyncRemoteOps.pruneOldSnapshots(transport, config, pushed.toDelete)
                    return buildSynced(nextRev, uploaded = true, ok, pushed.blobsUploaded, fetched.migratedLegacy)
                }
            }
        }
        return failWithBackoff(SettingsStrings.current.syncErrLockRetriesExhausted)
    }

    private fun checkDigestUnchanged(
        options: SyncOptions,
        knownAccountIds: Collection<String>,
        localDigest: String,
        attempt: Int,
        startPartition: String?,
    ): DigestCheck {
        val strings = SettingsStrings.current
        val currentDigest = runCatching {
            val bundle = SyncBundleBuilder.buildLocalBundle(provider, options, knownAccountIds)
            // 两个账号的快照内容可能完全相同。重新采集后仍须核对本轮的账号分区。
            check(startPartition == null || provider.importTarget().rowAccountPartition() == startPartition) {
                strings.syncErrAccountChanged
            }
            SyncBundleBuilder.bundleDigest(bundle)
        }.getOrElse {
            if (it is CancellationException) throw it
            return DigestCheck.Error(failWithBackoff(it.message ?: strings.syncErrReverifyLocalFailed, it))
        }
        if (currentDigest != localDigest) {
            return if (attempt >= MAX_LOCK_RETRIES) DigestCheck.Error(failWithBackoff(strings.syncErrLocalChangedRetry))
            else DigestCheck.Changed
        }
        return DigestCheck.Unchanged
    }

    /** 布局同步关闭时保留上次已同步的 profile 哈希，重新开启后 isFastUpToDate 才会触发一次合并。 */
    private fun profileShaToPersist(options: SyncOptions, previous: SyncBaseline?, current: String): String =
        if (options.syncProfile) current else previous?.profileSha256.orEmpty()

    private fun applyAndPersist(
        destKey: String,
        ok: MergeOutcome.Ok,
        rev: Long,
        etag: String?,
        sharedSha256: String,
        profileSha256: String,
        ts: Long,
        journaled: Boolean = false,
    ): SyncOutcome.Failed? {
        SyncLocalApply.applyLocalChanges(rollbackStore, provider, ok, rev, ts, journaled).onFailure { err ->
            if (err is CancellationException) throw err
            return failWithBackoff(err.message ?: SettingsStrings.current.syncErrApplyLocalFailed, err)
        }
        baselineStorage.save(
            destKey,
            ok.nextBaseline.copy(
                files = ok.nextBaseline.files - SyncLocalApply.unwritableFiles(provider, ok),
                rev = rev,
                remoteEtag = etag,
                sharedSha256 = sharedSha256,
                profileSha256 = profileSha256,
            ),
        )
        rollbackStore.commitPending()
        return null
    }

    /**
     * 以已提交的远端结果作为重试对账基线，同时把尚未落盘的远端变更回退到 [oldBase]，
     * 避免将上传期间的本地删除误判为远端新增，也不会把未落盘的远端新增误判为本地删除。
     */
    private fun buildReconcileBaseline(
        options: SyncOptions,
        oldBase: SyncBaseline?,
        preUploadLocal: SyncBundle,
        ok: MergeOutcome.Ok,
        nextRev: Long,
        pushed: PushResult.Ok,
    ): SyncBaseline {
        val nextBase = ok.nextBaseline
        val keys = LinkedHashMap(nextBase.keys)
        val profileKeys = LinkedHashMap(nextBase.profileKeys)
        val sharedMutated = mutableListOf<String>()
        val profileMutated = mutableListOf<String>()
        ok.localKeyMutations.forEach { m ->
            if (m.rawName == "app_settings" && ArchiveRegistry.syncClassForKey("app_settings", m.key) == SyncClass.PROFILE_SLOT) {
                profileMutated += m.key
            } else {
                sharedMutated += SyncValueCodec.entryKey(m.rawName, m.key)
            }
        }
        revertKeys(keys, oldBase?.keys, sharedMutated)
        revertKeys(profileKeys, oldBase?.profileKeys, profileMutated)

        val files = LinkedHashMap(nextBase.files)
        revertKeys(files, oldBase?.files, ok.localFileMutations.map { SyncValueCodec.fileKey(it.suffix, it.relPath) })

        val binaryHashes = LinkedHashMap(nextBase.binaryHashes)
        revertKeys(binaryHashes, oldBase?.binaryHashes, ok.localBinaryMutations.map { SyncValueCodec.fileKey(it.suffix, it.relPath) })

        val rowHashes = LinkedHashMap(nextBase.rowHashes)
        // 合并时可能已将旧节次键映射到分钟键，直接用新键回查 oldBase 会丢失尚未落盘的删除。
        for (mutation in ok.localRowMutations) {
            for ((key, previous) in mutation.previousHashes) {
                if (previous == null) rowHashes.remove(key) else rowHashes[key] = previous
            }
        }

        val accountIds = if (preUploadLocal.accountIds != nextBase.accountIds) oldBase?.accountIds.orEmpty() else nextBase.accountIds
        return nextBase.copy(
            rev = nextRev,
            remoteEtag = pushed.etag,
            sharedSha256 = pushed.sharedSha256,
            profileSha256 = profileShaToPersist(options, oldBase, pushed.profileSha256),
            keys = keys,
            profileKeys = profileKeys,
            files = files,
            binaryHashes = binaryHashes,
            rowHashes = rowHashes,
            accountIds = accountIds,
        )
    }

    private fun <V> revertKeys(target: MutableMap<String, V>, previous: Map<String, V>?, keys: Iterable<String>) {
        for (k in keys) {
            val prev = previous?.get(k)
            if (prev != null) target[k] = prev else target.remove(k)
        }
    }

    private sealed interface DigestCheck {
        data object Unchanged : DigestCheck
        data object Changed : DigestCheck
        data class Error(val outcome: SyncOutcome.Failed) : DigestCheck
    }

    private fun checkAutoGate(trigger: SyncTrigger, options: SyncOptions): SyncOutcome? {
        val strings = SettingsStrings.current
        if (trigger == SyncTrigger.MANUAL_SYNC || trigger == SyncTrigger.MANUAL_UPLOAD) return null
        if (!options.enabled) return SyncOutcome.Skipped(strings.syncSkipDisabled)
        if (options.wifiOnly && !provider.isNetworkAllowed(true)) return SyncOutcome.Skipped(strings.syncSkipNotWifi)
        if (nowMs() < nextRetryAtMs) return SyncOutcome.Skipped(strings.syncSkipBackoff)
        return null
    }

    private fun failWithBackoff(message: String, cause: Throwable? = null): SyncOutcome.Failed {
        val delay = BACKOFF_MS[consecutiveFailures.coerceAtMost(BACKOFF_MS.lastIndex)]
        consecutiveFailures++
        nextRetryAtMs = nowMs() + delay
        return SyncOutcome.Failed(message, retryAfterMs = delay, cause = cause)
    }

    private fun buildSynced(rev: Long, uploaded: Boolean, ok: MergeOutcome.Ok, blobsUploaded: Int, migrated: Boolean): SyncOutcome.Synced {
        val appliedKeys = ok.localKeyMutations.count { it.value != null }
        val deletedKeys = ok.deletedKeysCount
        val appliedFiles = ok.localFileMutations.size + ok.localBinaryMutations.size + ok.localRowMutations.size
        val summary = SettingsStrings.current.syncSummary(rev, appliedKeys, deletedKeys, appliedFiles)
        return SyncOutcome.Synced(rev, uploaded, appliedKeys, deletedKeys, appliedFiles, blobsUploaded, migrated, summary)
    }

    private fun destinationKey(config: WebDavConfig): String =
        "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"

    private fun emit(outcome: SyncOutcome): SyncOutcome {
        onOutcome(outcome)
        return outcome
    }

    companion object {
        private const val MAX_LOCK_RETRIES = 2
        private val BACKOFF_MS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
    }
}
