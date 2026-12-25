package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncTransport
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.platform.KeyValueStore
import io.ktor.http.ContentType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebDavProxyAndRecoveryTest {

    @Test
    fun `proxy operations route sync undo copy and profiles through RemoteProxySyncActions`() = runTest {
        val store = WebDavSyncStore(MemoryKvStore(), MemoryKvStore()).apply {
            saveConfig("https://dav.example.com/dav/", "dzhz-backup", "alice", "")
        }
        val calls = mutableListOf<String>()
        val proxy = object : RemoteProxySyncActions {
            override val hasSavedPassword: Boolean = true
            override val configRevision: Int = 3
            override suspend fun saveConfig(
                serverUrl: String?,
                remoteDir: String?,
                username: String?,
                password: String?,
                keepPassword: Boolean,
                options: SyncOptions?,
            ): Result<Unit> = Result.success(Unit)
            override suspend fun clearConfig(): Result<Unit> = Result.success(Unit)
            override suspend fun runSync(trigger: SyncTrigger, force: Boolean): Result<SyncOutcome> {
                calls += "sync:$trigger:$force"
                return Result.success(SyncOutcome.NeedsConfirmation("删除过多", deletedKeysCount = 5))
            }
            override suspend fun undoLastSync(): Result<String> {
                calls += "undo"
                return Result.success("已撤销")
            }
            override suspend fun listProfiles(): Result<Map<String, SyncProfileRef>> {
                calls += "profiles"
                return Result.success(mapOf("mobile-compact" to SyncProfileRef("sha", 100L, "android")))
            }
            override suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String> {
                calls += "copy:${slot.slotId}"
                return Result.success("已复制")
            }
        }
        val host = FakeRemoteBackupHost(store = store, proxySyncActions = proxy)

        val syncStatus = performSyncNow(host, force = true)
        assertEquals(BackupStatusTone.WARNING, syncStatus.tone)
        assertEquals("删除过多", store.loadAutoSyncState().pendingConfirmReason)

        assertEquals(BackupStatusTone.SUCCESS, performUndoSync(host).tone)
        assertEquals(BackupStatusTone.SUCCESS, performCopyProfile(host, DeviceFormFactor.MOBILE_COMPACT).tone)
        assertEquals(setOf("mobile-compact"), loadRemoteProfiles(host).getOrThrow().keys)
        assertEquals(
            listOf("sync:MANUAL_SYNC:true", "undo", "copy:mobile-compact", "profiles"),
            calls,
        )
    }

    @Test
    fun `performUpload on engine hosts only hints and never reconciles locally`() = runTest {
        val store = WebDavSyncStore(MemoryKvStore(), MemoryKvStore()).apply {
            saveConfig("https://dav.example.com/dav/", "dzhz-backup", "alice", "secret")
            saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 120, wifiOnly = false))
            recordAutoSyncOutcome(SyncOutcome.PausedAuthError("HTTP 401", 401), 100L)
        }
        var scheduleCalls = 0
        val engine = UnifiedSyncEngine(
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = "test-device",
            transport = FailingAuthTransport(failWith401 = false),
            loadConfig = { store.toWebDavConfig() },
            loadOptions = { store.loadAutoSyncState().options },
            provider = EmptySnapshotProvider,
            zipCodec = NoopZipCodec,
            baselineStorage = NoopBaselineStorage,
            rollbackStorage = NoopRollbackStorage,
        )
        val host = FakeRemoteBackupHost(
            store = store,
            syncEngine = engine,
            onOptionsChanged = { scheduleCalls++ },
        )

        val status = performUpload(host, onConfigChanged = {}, onProgress = {})
        assertEquals(BackupStatusTone.INFO, status.tone)
        assertTrue(store.loadAutoSyncState().pausedAuth)
        assertEquals(0, scheduleCalls)
        assertEquals(0L, store.load().lastUploadAtMs)
    }

    @Test
    fun `validateDraftConfig rejects blank and public http URLs`() {
        assertTrue(validateDraftConfig("", "dzhz-backup").isFailure)
        assertTrue(validateDraftConfig("http://dav.example.com/dav/", "dzhz-backup").isFailure)
        assertEquals(
            "https://dav.example.com/dav" to "dzhz-backup",
            validateDraftConfig("https://dav.example.com/dav/", "").getOrThrow(),
        )
    }
}

private class FakeRemoteBackupHost(
    override val store: WebDavSyncStore,
    override val syncEngine: UnifiedSyncEngine? = null,
    override val proxySyncActions: RemoteProxySyncActions? = null,
    private val onOptionsChanged: (SyncOptions) -> Unit = {},
) : RemoteBackupHost {
    override val platformNotice: String? = null
    override val persistCredentialsSupported: Boolean = true
    override suspend fun exportArchiveZip(): Result<ByteArray> = Result.success(byteArrayOf())
    override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
        ArchivePlanOutcome.Failed("unused")
    override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult = ImportResult.Failed("unused")
    override fun onAutoSyncConfigChanged(options: SyncOptions) = onOptionsChanged(options)
}

private class FailingAuthTransport(private val failWith401: Boolean) : SyncTransport {
    override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> =
        if (failWith401) Result.failure(IllegalStateException("401"))
        else Result.failure(com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException("404"))
    override suspend fun headObject(config: WebDavConfig, relativePath: String): Result<RemoteBackupMeta> =
        Result.success(RemoteBackupMeta(exists = false, fileName = relativePath))
    override suspend fun putObject(
        config: WebDavConfig,
        relativePath: String,
        bytes: ByteArray,
        contentType: ContentType,
        ifMatch: String?,
        ifNoneMatch: String?,
        maxBytes: Long,
    ): Result<RemoteBackupMeta> = Result.success(RemoteBackupMeta(exists = true, fileName = relativePath, etag = "\"e1\""))
    override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> = Result.success(true)
}

private object EmptySnapshotProvider : SyncSnapshotProvider {
    override val createdBy: String = "test"
    override val appVersion: String = "1.0"
    override fun accounts(): List<ArchiveAccount> = emptyList()
    override fun readStores(): List<StoreSnapshot> = emptyList()
    override fun readFiles(): List<ArchiveFile> = emptyList()
    override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()
    override fun importTarget(): ArchiveImportTarget = object : ArchiveImportTarget {
        override fun readStore(rawName: String): StoreSnapshot? = null
        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {}
        override fun readFile(suffix: String, relPath: String): String? = null
        override fun putFile(suffix: String, relPath: String, content: String) {}
        override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean = true
        override fun deleteRowFile(suffix: String, relPath: String): Boolean = true
    }
}

private object NoopZipCodec : SyncZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray = byteArrayOf(1)
    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = emptyMap()
}

private object NoopBaselineStorage : SyncBaselineStorage {
    override fun load(destinationKey: String): SyncBaseline? = null
    override fun save(destinationKey: String, baseline: SyncBaseline) {}
    override fun clear(destinationKey: String) {}
}

private object NoopRollbackStorage : SyncRollbackStorage {
    override fun loadAll(): String? = null
    override fun saveAll(json: String) {}
}

private class MemoryKvStore : KeyValueStore {
    private val map = linkedMapOf<String, Any>()
    override fun getString(key: String): String? = map[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { map[key] = value }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = (map[key] as? Set<String>)?.toSet()
    override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
    override fun remove(key: String) { map.remove(key) }
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
}
