@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountCleanup
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveInspection
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.PhoneArchiveFiles
import com.xjtu.toolbox.archive.PhoneArchiveImportTarget
import com.xjtu.toolbox.archive.PhoneArchiveStores
import com.xjtu.toolbox.archive.phoneSyncAcceptsFile
import com.xjtu.toolbox.archive.phoneSyncAcceptsStore
import com.xjtu.toolbox.archive.SharedArchiveImport
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.archiveSourceOfBytes
import com.xjtu.toolbox.archive.buildPhoneSettingsArchiveZip
import com.xjtu.toolbox.archive.readCustomAvatars
import com.xjtu.toolbox.archive.readCustomCourses
import com.xjtu.toolbox.archive.readJiaocaiShelf
import com.xjtu.toolbox.archive.remote.RemoteBackupChannel
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupChannel
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.scheduleFileOf
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.archive.sync.WebDavSyncTransport
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.platform.AnonymousId
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.SystemZipCodec
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.withPrivateFileLock
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private const val MAX_SYNC_METADATA_BYTES = 16 * 1024 * 1024
private const val SYNC_BASELINE_FILE = "sync_baseline.json"
private const val SYNC_ROLLBACK_FILE = "sync_rollback_patches.json"
private const val SYNC_HISTORY = "sync_history"
private const val WEBDAV_WORK_TIMEOUT_MS = 85_000L

private val syncEngineLock = SynchronizedObject()
private var cachedSyncEngine: UnifiedSyncEngine? = null

/** Pure-KMP STORE(method=0) ZIP32 encoder + BoundedZip(SystemZipCodec) decoder supporting binary avatars. */
internal object HarmonySyncZipCodec : SyncZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray {
        require(entries.size <= 0xFFFF) { "压缩包条目数超出 ZIP32 上限" }
        val local = LeBuf()
        val cd = LeBuf()
        var offset = 0L
        entries.forEach { (name, data) ->
            require(ArchivePaths.isSafeRelativePath(name)) { "档案包含非法相对路径：$name" }
            val nameBytes = name.encodeToByteArray()
            require(nameBytes.size <= 0xFFFF) { "文件名过长：$name" }
            val size = data.size.toLong()
            require(offset + 30L + nameBytes.size + size <= 0xFFFFFFFFL) { "压缩包超出 ZIP32 上限" }
            val crc = if (data.isEmpty()) 0 else SystemZipCodec.crc32(0u, data, data.size).toInt()
            val localOffset = offset.toInt()
            local.u32(0x04034b50).u16(20).u16(0x0800).u16(0).u16(0).u16(0x0021)
                .u32(crc).u32(data.size).u32(data.size).u16(nameBytes.size).u16(0)
                .bytes(nameBytes).bytes(data)
            cd.u32(0x02014b50).u16(20).u16(20).u16(0x0800).u16(0).u16(0).u16(0x0021)
                .u32(crc).u32(data.size).u32(data.size).u16(nameBytes.size).u16(0).u16(0).u16(0).u16(0)
                .u32(0).u32(localOffset).bytes(nameBytes)
            offset += 30L + nameBytes.size + size
        }
        val cdBytes = cd.toByteArray()
        require(offset + cdBytes.size + 22L <= 0xFFFFFFFFL) { "压缩包超出 ZIP32 上限" }
        return LeBuf()
            .bytes(local.toByteArray())
            .bytes(cdBytes)
            .u32(0x06054b50).u16(0).u16(0).u16(entries.size).u16(entries.size)
            .u32(cdBytes.size).u32(offset.toInt()).u16(0)
            .toByteArray()
    }

    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = withContext(Dispatchers.Default) {
        val zip = BoundedZip(
            bytes = bytes,
            maxEntries = SharedArchiveImport.MAX_ZIP_ENTRIES,
            maxEntryBytes = SharedArchiveImport.MAX_ZIP_TOTAL_BYTES,
            codec = SystemZipCodec,
        )
        var total = 0L
        val out = linkedMapOf<String, ByteArray>()
        for (name in zip.names) {
            val isDir = name.endsWith('/')
            val normalized = if (isDir) name.removeSuffix("/") else name
            require(ArchivePaths.isSafeRelativePath(normalized)) { "压缩包包含非法路径" }
            val size = zip.size(name)
            total += size
            require(total <= SharedArchiveImport.MAX_ZIP_TOTAL_BYTES) { "压缩包解压总大小超过上限" }
            if (isDir) {
                require(size == 0) { "压缩包目录条目异常" }
                continue
            }
            val content = ByteArray(size)
            var offset = 0
            zip.read(name) { chunk, count ->
                chunk.copyInto(content, offset, 0, count)
                offset += count
            }
            out[name] = content
        }
        out
    }

    private class LeBuf {
        private var buf = ByteArray(256)
        private var len = 0
        private fun grow(add: Int) {
            if (len + add <= buf.size) return
            var next = buf.size * 2
            while (next < len + add) next *= 2
            buf = buf.copyOf(next)
        }
        fun u16(v: Int) = apply { grow(2); buf[len++] = v.toByte(); buf[len++] = (v ushr 8).toByte() }
        fun u32(v: Int) = apply { u16(v); u16(v ushr 16) }
        fun bytes(b: ByteArray) = apply { grow(b.size); b.copyInto(buf, len); len += b.size }
        fun toByteArray(): ByteArray = buf.copyOf(len)
    }
}

private fun syncGeneration(): String? {
    val path = "${Host.directory}/$SYNC_HISTORY.generation"
    if (!privateFileExists(path)) return null
    return checkNotNull(readPrivateFile(path, 64)).decodeToString(throwOnInvalidSequence = true)
}

/** A running job in another process must not recreate the old journal after account cleanup. */
@OptIn(ExperimentalUuidApi::class)
internal fun forgetHarmonySyncHistory() = synchronized(syncEngineLock) {
    cachedSyncEngine = null
    withPrivateFileLock(SYNC_HISTORY) {
        val cleanup = AccountCleanup()
        cleanup.step {
            replacePrivateFile("${Host.directory}/$SYNC_HISTORY.generation", Uuid.random().toString().encodeToByteArray())
        }
        for (file in listOf(SYNC_BASELINE_FILE, SYNC_ROLLBACK_FILE)) {
            cleanup.step { check(removePrivateFile("${Host.directory}/$file")) }
        }
        cleanup.finish()
    }
}

internal class HarmonySyncHistory {
    private val generation = withPrivateFileLock(SYNC_HISTORY) { syncGeneration() }

    fun <T> locked(block: () -> T): T = withPrivateFileLock(SYNC_HISTORY) {
        if (generation != syncGeneration()) throw CancellationException("Sync history expired")
        block()
    }
}

internal class HarmonyFileSyncBaselineStorage(
    private val path: String,
    private val history: HarmonySyncHistory,
    private val canWrite: () -> Boolean = { true },
) : SyncBaselineStorage {
    override fun load(destinationKey: String): SyncBaseline? = history.locked {
        readAll()[destinationKey]
    }

    override fun save(destinationKey: String, baseline: SyncBaseline) = history.locked {
        if (!canWrite()) throw CancellationException("Sync owner changed")
        val next = readAll().toMutableMap().apply { put(destinationKey, baseline) }
        val bytes = AppJson.encodeToString(next).encodeToByteArray()
        require(bytes.size <= MAX_SYNC_METADATA_BYTES)
        replacePrivateFile(path, bytes)
    }

    override fun clear(destinationKey: String) = history.locked {
        if (!canWrite()) throw CancellationException("Sync owner changed")
        val current = readAll()
        if (destinationKey !in current) return@locked
        val bytes = AppJson.encodeToString(current - destinationKey).encodeToByteArray()
        require(bytes.size <= MAX_SYNC_METADATA_BYTES)
        replacePrivateFile(path, bytes)
    }

    private fun readAll(): Map<String, SyncBaseline> {
        if (!privateFileExists(path)) return emptyMap()
        val raw = checkNotNull(readPrivateFile(path, MAX_SYNC_METADATA_BYTES))
        return AppJson.decodeFromString(raw.decodeToString(throwOnInvalidSequence = true))
    }
}

internal class HarmonyFileSyncRollbackStorage(
    private val path: String,
    private val history: HarmonySyncHistory,
    private val canWrite: () -> Boolean = { true },
) : SyncRollbackStorage {
    override fun loadAll(): String? = history.locked {
        if (!privateFileExists(path)) return@locked null
        checkNotNull(readPrivateFile(path, MAX_SYNC_METADATA_BYTES)).decodeToString(throwOnInvalidSequence = true)
    }

    override fun saveAll(json: String) = history.locked {
        if (!canWrite()) throw CancellationException("Sync owner changed")
        val bytes = json.encodeToByteArray()
        require(bytes.size <= MAX_SYNC_METADATA_BYTES)
        replacePrivateFile(path, bytes)
    }
}

/** WebDAV sync store: non-sensitive metadata in plain KV, credentials strictly in AssetStoreKit vault. */
internal fun createHarmonyWebDavSyncStore(): WebDavSyncStore = WebDavSyncStore(
    configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
    credentialStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE),
)

internal fun sharedHarmonySyncEngine(
    syncStore: WebDavSyncStore = createHarmonyWebDavSyncStore(),
): UnifiedSyncEngine = synchronized(syncEngineLock) {
    cachedSyncEngine ?: createHarmonySyncEngine(syncStore).also { cachedSyncEngine = it }
}

internal fun createHarmonySyncEngine(
    syncStore: WebDavSyncStore,
    activeAccountProvider: () -> String? = { AccountContext.activeAccountId },
    accountListProvider: () -> List<Account> = { mobileAccounts.accountList() },
    canWrite: () -> Boolean = { true },
    checkEpoch: Boolean = true,
    failClosedOnLockedCredentials: Boolean = false,
    history: HarmonySyncHistory = HarmonySyncHistory(),
): UnifiedSyncEngine = UnifiedSyncEngine(
    formFactor = DeviceFormFactor.MOBILE_COMPACT,
    deviceId = AnonymousId.get(),
    transport = WebDavSyncTransport(WebDavClient()),
    loadConfig = {
        if (failClosedOnLockedCredentials) {
            attemptUnlessCancelled { syncStore.toWebDavConfig() }.getOrElse { WebDavConfig(serverUrl = "") }
        } else {
            syncStore.toWebDavConfig()
        }
    },
    loadOptions = { syncStore.loadAutoSyncState().options },
    provider = harmonySyncSnapshotProvider(
        activeAccountProvider = activeAccountProvider,
        accountListProvider = accountListProvider,
        canWrite = canWrite,
        checkEpoch = checkEpoch,
    ),
    zipCodec = HarmonySyncZipCodec,
    baselineStorage = HarmonyFileSyncBaselineStorage("${Host.directory}/$SYNC_BASELINE_FILE", history, canWrite),
    rollbackStorage = HarmonyFileSyncRollbackStorage("${Host.directory}/$SYNC_ROLLBACK_FILE", history, canWrite),
)

internal fun createHarmonyRemoteBackupHost(
    allowCredentials: Boolean = false,
    onScheduleChanged: () -> Unit = {},
): RemoteBackupHost {
    val syncStore = createHarmonyWebDavSyncStore()
    val backupChannel = WebDavBackupChannel(syncStore)
    return object : RemoteBackupHost {
        private val previewLock = SynchronizedObject()
        private val previews = SyncRestorePreviews<ArchiveImportPlan, PhoneArchiveImportTarget>()

        override val store: WebDavSyncStore = syncStore
        override val channel: RemoteBackupChannel = backupChannel
        override val platformNotice: String =
            "HarmonyOS 默认要求公网地址使用 HTTPS；凭据仅保存在系统 Asset 密钥库中，不会随存档导出。"
        override val persistCredentialsSupported: Boolean = true
        override val syncEngine: UnifiedSyncEngine get() = sharedHarmonySyncEngine(syncStore)
        override val formFactor: DeviceFormFactor = DeviceFormFactor.MOBILE_COMPACT
        override val supportsWifiOnlyConstraint: Boolean = false

        override suspend fun exportArchiveZip(): Result<ByteArray> = withContext(Dispatchers.IO) {
            try {
                val zip = buildPhoneSettingsArchiveZip()
                    ?: return@withContext Result.failure(IllegalStateException("没有可导出的存档"))
                Result.success(zip)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }

        override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome {
            val epoch = AccountContext.switchEpoch
            val started = synchronized(previewLock) { previews.begin(zipBytes, epoch) }
            return withContext(Dispatchers.IO) {
                try {
                    val entries = HarmonySyncZipCodec.decode(zipBytes)
                    val source = archiveSourceOfBytes(entries)
                    val validated = StoreArchive.inspect(source)
                    if (validated is ArchiveInspection.Failed) {
                        return@withContext ArchivePlanOutcome.Failed(validated.reason)
                    }
                    val manifest = (validated as ArchiveInspection.Ok).manifest
                    val localAccounts = toArchiveAccounts(mobileAccounts.accountList())
                    val mergedAccounts = (manifest.accounts + localAccounts).distinctBy(ArchiveAccount::accountId)
                    val target = PhoneArchiveImportTarget(
                        accounts = mergedAccounts,
                        epoch = epoch,
                        isCurrent = { AccountContext.switchEpoch == epoch },
                    )
                    val outcome = StoreArchive.plan(source, target, mode, allowCredentials = allowCredentials)
                    if (outcome is ArchivePlanOutcome.Ok) synchronized(previewLock) {
                        previews.remember(mode.name, started, AccountContext.switchEpoch, outcome.plan, target)
                    }
                    outcome
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    ArchivePlanOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "压缩包读取失败")
                }
            }
        }

        override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult =
            withContext(Dispatchers.IO) {
                val target = synchronized(previewLock) { previews.take(plan, AccountContext.switchEpoch) }
                StoreArchive.apply(plan, target)
            }

        override fun discardRemotePreview() {
            synchronized(previewLock) { previews.clear() }
        }

        override fun onAutoSyncConfigChanged(options: SyncOptions) {
            onScheduleChanged()
        }
    }
}

private fun toArchiveAccounts(rows: List<Account>): List<ArchiveAccount> = rows.map { account ->
    ArchiveAccount(
        accountId = account.accountId,
        suffix = ArchiveNames.suffixFor(account.accountId),
        accountType = account.accountType.name,
        lastUsedAt = account.lastUsedAt,
    )
}

private fun harmonySyncSnapshotProvider(
    activeAccountProvider: () -> String?,
    accountListProvider: () -> List<Account>,
    canWrite: () -> Boolean,
    checkEpoch: Boolean,
): SyncSnapshotProvider = object : SyncSnapshotProvider {
    override val createdBy: String = "harmony"
    override val appVersion: String = PHONE_VERSION

    override fun accounts(): List<ArchiveAccount> = toArchiveAccounts(accountListProvider())

    override fun acceptsStore(base: String, suffix: String) = phoneSyncAcceptsStore(base, suffix)
    override fun acceptsFile(suffix: String, relPath: String) = phoneSyncAcceptsFile(suffix, relPath)

    override fun readStores(): List<StoreSnapshot> {
        val epoch = AccountContext.switchEpoch
        val accs = accounts()
        val currentCheck = { canWrite() && (!checkEpoch || AccountContext.switchEpoch == epoch) }
        val stores = PhoneArchiveStores(accs, epoch, accountListProvider, currentCheck)
        return stores.storeNames().mapNotNull(stores::readStore)
    }

    override fun readFiles(): List<ArchiveFile> {
        val epoch = AccountContext.switchEpoch
        val accs = accounts()
        val currentCheck = { canWrite() && (!checkEpoch || AccountContext.switchEpoch == epoch) }
        val files = PhoneArchiveFiles(accs, epoch, accountListProvider = accountListProvider, currentCheck = currentCheck)
        return buildList {
            val suffixes = (accs.map { it.suffix } + listOf("default", "_")).distinct()
            suffixes.forEach { suffix ->
                files.list(suffix, "agent_sessions").forEach { path ->
                    files.read(suffix, path)?.let { add(ArchiveFile(suffix, path, it)) }
                }
                files.list(suffix, "schedule").forEach { path ->
                    scheduleFileOf(files, suffix, path)?.let(::add)
                }
            }
            readCustomCourses(accs, epoch, currentCheck)?.let(::add)
            readJiaocaiShelf(epoch, currentCheck)?.let(::add)
        }
    }

    override fun readBinaryFiles(): List<ArchiveBinaryFile> {
        val epoch = AccountContext.switchEpoch
        val currentCheck = { canWrite() && (!checkEpoch || AccountContext.switchEpoch == epoch) }
        return readCustomAvatars(accounts(), currentCheck)
    }

    override fun importTarget(): PhoneArchiveImportTarget {
        val epoch = AccountContext.switchEpoch
        return PhoneArchiveImportTarget(
            accounts = accounts(),
            epoch = epoch,
            isCurrent = canWrite,
            activeAccountProvider = activeAccountProvider,
            checkEpoch = checkEpoch,
        )
    }

    override fun isNetworkAllowed(wifiOnly: Boolean): Boolean = defaultNetworkOnline() == true
}

internal suspend fun syncWebDavDeferredSchedule(accountId: String?, isCurrent: () -> Boolean): Boolean {
    if (!isCurrent()) return false
    val task = withContext(Dispatchers.IO) {
        val eligible = WebDavAutoSyncWork.isEligibleAccount(accountId)
        if (!eligible) {
            WebDavAutoSyncWork.deferredTask(
                activeAccountId = accountId,
                configured = false,
                enabled = false,
                pausedAuth = false,
                intervalMinutes = 0,
                hasCredentials = false,
            )
        } else {
            val store = createHarmonyWebDavSyncStore()
            val autoState = store.loadAutoSyncState()
            val record = attemptUnlessCancelled { store.load() }.getOrNull()
            WebDavAutoSyncWork.deferredTask(
                activeAccountId = accountId,
                configured = record?.serverUrl?.isNotBlank() == true,
                enabled = autoState.options.enabled,
                pausedAuth = autoState.pausedAuth,
                intervalMinutes = autoState.options.intervalMinutes,
                hasCredentials = record != null && record.username.isNotBlank() && record.password.isNotEmpty(),
            )
        }
    }
    if (!isCurrent()) return false
    return try {
        val result = Host.call(
            "deferredSchedule",
            "",
            encodeDeferredTasks(listOf(task)),
            enqueueWith = { enqueue ->
                mobileAccounts.withIdentityLock { if (isCurrent()) enqueue() }
            },
        )
        result == "ok"
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/**
 * WorkScheduler background handler (work ID 21) for WebDAV auto-sync.
 * Strictly fail-closed: no account, demo account, disabled switch, auth pause,
 * missing/locked vault credentials, or mid-run account switch -> zero remote writes.
 */
internal suspend fun collectWebDavSyncWork(id: Int): String = withContext(Dispatchers.IO) {
    if (id != WebDavAutoSyncWork.WORK_ID) return@withContext ""
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()?.takeIf(WebDavAutoSyncWork::isEligibleAccount) ?: return@withContext ""
    fun current() = accounts.activeAccountId() == owner
    val syncStore = attemptUnlessCancelled { createHarmonyWebDavSyncStore() }.getOrNull() ?: return@withContext ""
    val autoState = attemptUnlessCancelled { syncStore.loadAutoSyncState() }.getOrNull() ?: return@withContext ""
    val record = attemptUnlessCancelled { syncStore.load() }.getOrNull() ?: return@withContext ""
    val allowed = WebDavAutoSyncWork.shouldRun(
        activeAccountId = owner,
        configured = record.serverUrl.isNotBlank(),
        enabled = autoState.options.enabled,
        pausedAuth = autoState.pausedAuth,
        hasCredentials = record.username.isNotBlank() && record.password.isNotEmpty(),
    )
    if (!allowed || !current()) return@withContext ""

    val engine = createHarmonySyncEngine(
        syncStore = syncStore,
        activeAccountProvider = { accounts.activeAccountId() },
        accountListProvider = { accounts.list() },
        canWrite = ::current,
        checkEpoch = false,
        failClosedOnLockedCredentials = true,
    )
    try {
        withTimeout(WEBDAV_WORK_TIMEOUT_MS) {
            if (!current()) return@withTimeout
            val outcome = engine.syncNow(SyncTrigger.AUTO_BACKGROUND)
            if (current()) {
                syncStore.recordAutoSyncOutcome(outcome, Clock.System.now().toEpochMilliseconds())
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Never leak errors or secrets across the native DeferredWork ABI.
    }
    ""
}
