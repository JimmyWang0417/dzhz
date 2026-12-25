package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncTransport
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.desktop.archive.DesktopArchiveImportTarget
import com.xjtu.toolbox.desktop.archive.DesktopAutoSyncService
import com.xjtu.toolbox.platform.KeyValueStore
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 桌面端 WebDAV 自动同步：#written_at 回滚清理、StoreWriteGate 与开关门控。 */
class DesktopWebDavAutoSyncJvmTest {

    @Test
    fun `putKey at 为 null 时移除旧 written_at 旁挂键`() {
        val store = InMemoryKeyValueStore()
        val target = DesktopArchiveImportTarget(
            storeOf = { store },
            storeBackend = object : com.xjtu.toolbox.archive.ArchiveStoreBackend {
                override fun storeNames(): List<String> = listOf("app_settings")
                override fun readStore(rawName: String): StoreSnapshot? = null
            },
            files = null,
            dataRoot = null,
        )
        val atKey = "dark_mode" + ArchiveCodec.WRITTEN_AT_SUFFIX
        target.putKey("app_settings", "dark_mode", StoreValue.S("dark"), 123456L)
        assertEquals("dark", store.getString("dark_mode"))
        assertEquals("123456", store.getString(atKey))

        target.putKey("app_settings", "dark_mode", StoreValue.S("light"), null)
        assertEquals("light", store.getString("dark_mode"))
        assertNull(store.getString(atKey))
    }

    @Test
    fun `DesktopAutoSyncService 遵守 StoreWriteGate 与 enabled 及 pausedAuth 门控`() = runBlocking {
        val config = InMemoryKeyValueStore()
        val creds = InMemoryKeyValueStore()
        val syncStore = WebDavSyncStore(config, creds).apply {
            saveConfig("https://dav.example.invalid", "dzhz-backup", "user", "pass")
            saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 10, wifiOnly = false))
        }
        assertEquals(30, DesktopAutoSyncService.effectiveIntervalMinutes(10))

        val transport = CountingSyncTransport()
        val scope = CoroutineScope(SupervisorJob())
        try {
            val readOnly = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { false },
                debounceMs = 5_000L,
                shutdownTimeoutMs = 500L,
            )
            assertFalse(readOnly.canRun())
            readOnly.start()
            readOnly.markDirty()
            readOnly.flushOnShutdown()
            delay(50L)
            assertEquals(0, transport.getCount)
            readOnly.stop()

            syncStore.saveAutoSyncOptions(SyncOptions(enabled = false, intervalMinutes = 120, wifiOnly = false))
            val disabled = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { true },
                debounceMs = 5_000L,
                shutdownTimeoutMs = 500L,
            )
            assertFalse(disabled.canRun())
            disabled.start()
            disabled.markDirty()
            disabled.flushOnShutdown()
            delay(50L)
            assertEquals(0, transport.getCount)
            disabled.stop()

            syncStore.saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 120, wifiOnly = false))
            val active = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { true },
                debounceMs = 5_000L,
                shutdownTimeoutMs = 1_000L,
            )
            assertTrue(active.canRun())
            active.markDirty()
            active.flushOnShutdown()
            assertTrue("flushOnShutdown 应触发一次同步", transport.getCount >= 1)
            active.stop()

            val countBeforeAuthPause = transport.getCount
            syncStore.recordAutoSyncOutcome(
                com.xjtu.toolbox.archive.sync.SyncOutcome.PausedAuthError("HTTP 401", 401),
                1_000L,
            )
            val paused = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { true },
                debounceMs = 5_000L,
                shutdownTimeoutMs = 500L,
            )
            assertFalse(paused.canRun())
            paused.start()
            paused.markDirty()
            paused.flushOnShutdown()
            delay(50L)
            assertEquals(countBeforeAuthPause, transport.getCount)
            paused.stop()
        } finally {
            scope.cancel()
        }
    }

    private fun fakeEngine(store: WebDavSyncStore, transport: SyncTransport): UnifiedSyncEngine =
        UnifiedSyncEngine(
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = "test-desktop",
            transport = transport,
            loadConfig = { store.toWebDavConfig() },
            loadOptions = { store.loadAutoSyncState().options },
            provider = object : SyncSnapshotProvider {
                override val createdBy: String = "desktop-test"
                override val appVersion: String = "test"
                override fun accounts(): List<ArchiveAccount> = emptyList()
                override fun readStores(): List<StoreSnapshot> = emptyList()
                override fun readFiles(): List<ArchiveFile> = emptyList()
                override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()
                override fun importTarget(): ArchiveImportTarget = DesktopArchiveImportTarget(
                    storeOf = { InMemoryKeyValueStore() },
                    storeBackend = object : com.xjtu.toolbox.archive.ArchiveStoreBackend {
                        override fun storeNames(): List<String> = emptyList()
                        override fun readStore(rawName: String): StoreSnapshot? = null
                    },
                    files = null,
                    dataRoot = null,
                )
            },
            zipCodec = object : SyncZipCodec {
                override fun encode(entries: Map<String, ByteArray>): ByteArray = ArchiveIo.zipBytes(entries)
                override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = ArchiveIo.unzipBytes(bytes)
            },
            baselineStorage = object : SyncBaselineStorage {
                override fun load(destinationKey: String): SyncBaseline? = null
                override fun save(destinationKey: String, baseline: SyncBaseline) {}
                override fun clear(destinationKey: String) {}
            },
            rollbackStorage = object : SyncRollbackStorage {
                override fun loadAll(): String? = null
                override fun saveAll(json: String) {}
            },
        )

    @Test
    fun `DesktopArchiveRows 汇总所有已知账号书架并保留较新阅读进度`() {
        val backing = mutableMapOf<String, InMemoryKeyValueStore>()
        val storeOf: (String) -> KeyValueStore = { name -> backing.getOrPut(name) { InMemoryKeyValueStore() } }
        val shelfA = com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore.storeName("A")
        val shelfB = com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore.storeName("B")
        storeOf(shelfA).putString(
            "rows",
            """[{"ssno":"S-1","title":"A-Book","author":"a","coverUrl":"","totalPages":10,"lastReadIndex":5,"lastReadAt":200,"addedAt":100},{"ssno":"S-2","title":"Only-A","author":"a","coverUrl":"","totalPages":8,"lastReadIndex":1,"lastReadAt":50,"addedAt":50}]""",
        )
        storeOf(shelfB).putString(
            "rows",
            """[{"ssno":"S-1","title":"B-Book","author":"b","coverUrl":"","totalPages":10,"lastReadIndex":2,"lastReadAt":150,"addedAt":120}]""",
        )
        val files = com.xjtu.toolbox.desktop.archive.DesktopArchiveRows.filesOf(
            storeOf = storeOf,
            accountId = "B",
            knownAccountIds = listOf("A", "B"),
        )
        val shelfFile = files.single { it.relPath == com.xjtu.toolbox.archive.ArchiveRowFamilies.JIAOCAI_SHELF_REL }
        val parsed = com.xjtu.toolbox.util.AppJson.parseToJsonElement(shelfFile.content) as kotlinx.serialization.json.JsonArray
        val bySsno = parsed.associateBy {
            ((it as kotlinx.serialization.json.JsonObject)["ssno"] as kotlinx.serialization.json.JsonPrimitive).content
        }
        assertEquals(setOf("S-1", "S-2"), bySsno.keys)
        val s1 = bySsno.getValue("S-1") as kotlinx.serialization.json.JsonObject
        assertEquals("A-Book", (s1["title"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun `KeyValueStore jvm 写观察者跳过排除 store 并在偏好变更时回调`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("xjtu-kv-observer").toFile()
        val prevRoot = com.xjtu.toolbox.platform.keyValueStoreRootOverride
        val prevObserver = com.xjtu.toolbox.platform.keyValueStoreWriteObserver
        val observed = mutableListOf<String>()
        try {
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = tempRoot
            com.xjtu.toolbox.platform.keyValueStoreWriteObserver = { observed += it }
            com.xjtu.toolbox.platform.keyValueStore("webdav_sync").putString("last_status", "ok")
            com.xjtu.toolbox.platform.keyValueStore("webdav_credentials").putString("password", "pw")
            assertTrue("排除 store 不应触发观察者", observed.isEmpty())

            val settings = com.xjtu.toolbox.platform.keyValueStore("app_settings_observer_test")
            settings.putString("theme", "dark")
            assertEquals(listOf("app_settings_observer_test"), observed)
        } finally {
            com.xjtu.toolbox.platform.keyValueStoreWriteObserver = prevObserver
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = prevRoot
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `DesktopArchiveImportTarget 经由 JvmFileKeyValueStore 原子写入和删除值与 written_at`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("xjtu-atomic-import").toFile()
        val prevRoot = com.xjtu.toolbox.platform.keyValueStoreRootOverride
        try {
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = tempRoot
            val storeName = "app_settings_atomic_import"
            val store = com.xjtu.toolbox.platform.keyValueStore(storeName)
            val file = java.io.File(tempRoot, "$storeName.properties")
            val target = DesktopArchiveImportTarget(
                storeOf = { store },
                storeBackend = object : com.xjtu.toolbox.archive.ArchiveStoreBackend {
                    override fun storeNames(): List<String> = listOf(storeName)
                    override fun readStore(rawName: String): StoreSnapshot? = null
                },
                files = null,
                dataRoot = null,
            )
            val atKey = "theme" + ArchiveCodec.WRITTEN_AT_SUFFIX
            target.putKey(storeName, "theme", StoreValue.S("dark"), 555_000L)
            val props1 = java.util.Properties().apply { file.inputStream().use { load(it) } }
            assertEquals("dark", props1.getProperty("theme"))
            assertEquals("555000", props1.getProperty(atKey))

            target.putKey(storeName, "theme", StoreValue.S("light"), null)
            val props2 = java.util.Properties().apply { file.inputStream().use { load(it) } }
            assertEquals("light", props2.getProperty("theme"))
            assertNull(props2.getProperty(atKey))

            target.putKey(storeName, "theme", StoreValue.S("sepia"), 777_000L)
            assertTrue(target.removeKey(storeName, "theme"))
            val props3 = java.util.Properties().apply { file.inputStream().use { load(it) } }
            assertNull(props3.getProperty("theme"))
            assertNull(props3.getProperty(atKey))
        } finally {
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = prevRoot
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `SyncSuppressedArchiveImportTarget 仅抑制同步写线程，并发用户编辑触发后续同步且不取消在途同步`() = runBlocking {
        val tempRoot = java.nio.file.Files.createTempDirectory("xjtu-sync-suppress").toFile()
        val prevRoot = com.xjtu.toolbox.platform.keyValueStoreRootOverride
        val prevObserver = com.xjtu.toolbox.platform.keyValueStoreWriteObserver
        val config = InMemoryKeyValueStore()
        val creds = InMemoryKeyValueStore()
        val syncStore = WebDavSyncStore(config, creds).apply {
            saveConfig("https://dav.example.invalid", "dzhz-backup", "user", "pass")
            saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 120, wifiOnly = false))
        }
        val firstSyncEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseFirstSync = kotlinx.coroutines.CompletableDeferred<Unit>()
        val firstSyncCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val transport = CountingSyncTransport(
            onGet = { callIndex ->
                if (callIndex == 1) {
                    firstSyncEntered.complete(Unit)
                    try {
                        releaseFirstSync.await()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        firstSyncCancelled.set(true)
                        throw e
                    }
                }
            },
        )
        val scope = CoroutineScope(SupervisorJob())
        try {
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = tempRoot
            val targetStore = com.xjtu.toolbox.platform.keyValueStore("app_settings_suppress_test")
            val rawTarget = DesktopArchiveImportTarget(
                storeOf = { targetStore },
                storeBackend = object : com.xjtu.toolbox.archive.ArchiveStoreBackend {
                    override fun storeNames(): List<String> = listOf("app_settings_suppress_test")
                    override fun readStore(rawName: String): StoreSnapshot? = null
                },
                files = null,
                dataRoot = null,
            )
            val suppressedTarget = com.xjtu.toolbox.desktop.archive.SyncSuppressedArchiveImportTarget(rawTarget)
            val service = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { true },
                debounceMs = 60L,
                shutdownTimeoutMs = 1_000L,
            )
            service.start()
            firstSyncEntered.await()

            // 同步写侧在当前线程执行时应被抑制，且抛异常后也会清理 ThreadLocal 标记。
            suppressedTarget.putKey("app_settings_suppress_test", "from_sync", StoreValue.S("1"), 100L)
            runCatching {
                com.xjtu.toolbox.desktop.archive.SyncWriteSuppression.withSuppressed { error("boom") }
            }
            assertFalse(com.xjtu.toolbox.desktop.archive.SyncWriteSuppression.isSuppressed())
            releaseFirstSync.complete(Unit)
            delay(150L)
            assertFalse("首次同步不应被取消", firstSyncCancelled.get())
            assertEquals("仅同步写入不应触发补同步", 1, transport.stateGetCount)

            // 同步在途时用户线程写入不应被抑制，也不能取消在途同步。
            val secondSyncEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseSecondSync = kotlinx.coroutines.CompletableDeferred<Unit>()
            val secondSyncCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            val followUpTransport = CountingSyncTransport(
                onGet = { callIndex ->
                    if (callIndex == 1) {
                        secondSyncEntered.complete(Unit)
                        try {
                            releaseSecondSync.await()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            secondSyncCancelled.set(true)
                            throw e
                        }
                    }
                },
            )
            val followUpService = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, followUpTransport),
                allowsWrites = { true },
                debounceMs = 60L,
                shutdownTimeoutMs = 1_000L,
            )
            service.stop()
            followUpService.start()
            secondSyncEntered.await()
            targetStore.putString("from_user", "2")
            assertFalse("并发用户写入不应取消在途同步", secondSyncCancelled.get())

            releaseSecondSync.complete(Unit)
            val deadline = System.currentTimeMillis() + 2_000L
            while (followUpTransport.stateGetCount < 2 && System.currentTimeMillis() < deadline) {
                delay(20L)
            }
            assertFalse(secondSyncCancelled.get())
            assertTrue("并发用户写入应在首次同步后触发补同步，实际 stateGetCount=${followUpTransport.stateGetCount}", followUpTransport.stateGetCount >= 2)
            followUpService.stop()
        } finally {
            com.xjtu.toolbox.platform.keyValueStoreWriteObserver = prevObserver
            com.xjtu.toolbox.platform.keyValueStoreRootOverride = prevRoot
            scope.cancel()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `flushOnShutdown 在防抖同步已进入远端请求但未完成时仍执行有界补刷`() = runBlocking {
        val config = InMemoryKeyValueStore()
        val creds = InMemoryKeyValueStore()
        val syncStore = WebDavSyncStore(config, creds).apply {
            saveConfig("https://dav.example.invalid", "dzhz-backup", "user", "pass")
            saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 120, wifiOnly = false))
        }
        val debouncedEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val transport = CountingSyncTransport(
            onGet = { callIndex ->
                if (callIndex == 1) {
                    debouncedEntered.complete(Unit)
                    delay(10_000L)
                }
            },
        )
        val scope = CoroutineScope(SupervisorJob())
        try {
            val service = DesktopAutoSyncService(
                scope = scope,
                syncStore = syncStore,
                engine = fakeEngine(syncStore, transport),
                allowsWrites = { true },
                debounceMs = 20L,
                shutdownTimeoutMs = 1_000L,
            )
            service.markDirty()
            debouncedEntered.await()
            service.flushOnShutdown()
            assertTrue("防抖同步未完成时 flushOnShutdown 必须发起补刷，实际 stateGetCount=${transport.stateGetCount}", transport.stateGetCount >= 2)
            service.stop()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `runPendingArchiveImportForAccount 在无账号时跳过，并把捕获的账号传给导入而不改全局账号`() {
        val prevAccount = com.xjtu.toolbox.account.AccountContext.activeAccountId
        try {
            com.xjtu.toolbox.account.AccountContext.activeAccountId = null

            var invoked = 0
            val deferred = runPendingArchiveImportForAccount(null, hasPendingArchive = { true }) {
                invoked++
                null
            }
            assertFalse(deferred.attempted)
            assertFalse(deferred.imported)
            assertNull(deferred.error)
            assertEquals(0, invoked)

            val blank = runPendingArchiveImportForAccount("  ", hasPendingArchive = { true }) {
                invoked++
                null
            }
            assertFalse(blank.attempted)
            assertEquals(0, invoked)

            var seenAccount: String? = null
            var globalDuringImport: String? = "unset"
            val startup = runPendingArchiveImportForAccount("2220001234") { account ->
                seenAccount = account
                globalDuringImport = com.xjtu.toolbox.account.AccountContext.activeAccountId
                com.xjtu.toolbox.desktop.archive.PendingArchive(
                    path = java.io.File("archive.zip"),
                    check = com.xjtu.toolbox.desktop.archive.ArchiveCheck.Failed("skip"),
                    outcome = com.xjtu.toolbox.desktop.archive.DesktopImportOutcome.Imported(
                        archive = java.io.File("archive.zip"),
                        identity = "id-1",
                        result = com.xjtu.toolbox.archive.ImportResult.Ok(
                            keysWritten = 1,
                            keysKept = 0,
                            filesWritten = 0,
                        ),
                    ),
                )
            }
            assertTrue(startup.attempted)
            assertTrue(startup.imported)
            assertNull(startup.error)
            assertEquals("2220001234", seenAccount)
            assertNull(globalDuringImport)
            assertNull(com.xjtu.toolbox.account.AccountContext.activeAccountId)

            val boom = IllegalStateException("import boom")
            val startupErr = runPendingArchiveImportForAccount("2220001234") { throw boom }
            assertTrue(startupErr.attempted)
            assertFalse(startupErr.imported)
            assertEquals(boom, startupErr.error)

            com.xjtu.toolbox.account.AccountContext.activeAccountId = "logged-in-user"
            val afterLogin = runPendingArchiveImportForAccount("logged-in-user") { null }
            assertTrue(afterLogin.attempted)
            assertFalse(afterLogin.imported)
            assertEquals("logged-in-user", com.xjtu.toolbox.account.AccountContext.activeAccountId)
        } finally {
            com.xjtu.toolbox.account.AccountContext.activeAccountId = prevAccount
        }
    }

    @Test
    fun `绑定账号的导入目标在全局账号变化后仍读写捕获账号的行族店`() {
        val prevAccount = com.xjtu.toolbox.account.AccountContext.activeAccountId
        try {
            val stores = mutableMapOf<String, KeyValueStore>()
            val storeOf: (String) -> KeyValueStore = { name -> stores.getOrPut(name) { InMemoryKeyValueStore() } }
            val target = DesktopArchiveImportTarget(
                storeOf = storeOf,
                files = null,
                dataRoot = null,
                boundAccountId = "accA",
            )
            // 导入进行中登出：全局账号为 null，写入仍应落到 accA 的店
            com.xjtu.toolbox.account.AccountContext.activeAccountId = null
            val family = com.xjtu.toolbox.archive.ArchiveRowFamilies.Family.DOWNLOAD_TASKS
            assertTrue(target.applyRowFile("", family.relPath, "[]"))
            val boundName = com.xjtu.toolbox.desktop.archive.DesktopArchiveRows.storeName(family, "accA")
            val anonName = com.xjtu.toolbox.desktop.archive.DesktopArchiveRows.storeName(family, null)
            assertEquals("[]", storeOf(boundName).getString(family.key))
            assertNull(storeOf(anonName).getString(family.key))
            assertEquals("[]", target.readFile("", family.relPath))
        } finally {
            com.xjtu.toolbox.account.AccountContext.activeAccountId = prevAccount
        }
    }

    @Test
    fun `撤销行族时账号分区与日志不一致则拒绝且不写入，同账号可还原`() {
        val prevAccount = com.xjtu.toolbox.account.AccountContext.activeAccountId
        try {
            val stores = mutableMapOf<String, KeyValueStore>()
            val storeOf: (String) -> KeyValueStore = { name -> stores.getOrPut(name) { InMemoryKeyValueStore() } }
            fun target(account: String) = DesktopArchiveImportTarget(
                storeOf = storeOf, files = null, dataRoot = null, boundAccountId = account,
            )
            val family = com.xjtu.toolbox.archive.ArchiveRowFamilies.Family.DOWNLOAD_TASKS
            val key = family.key
            storeOf(com.xjtu.toolbox.desktop.archive.DesktopArchiveRows.storeName(family, "accA")).putString(key, "[]")
            val journal = object : SyncRollbackStorage {
                var raw: String? = null
                override fun loadAll() = raw
                override fun saveAll(json: String) { raw = json }
            }
            val rollback = com.xjtu.toolbox.archive.sync.SyncRollbackStore(journal)
            val entry = rollback.captureBeforeApply(
                id = "e1", createdAtMs = 1L, rev = 1L, target = target("accA"),
                keyMutations = emptyList(), fileMutations = emptyList(), binaryMutations = emptyList(),
                rowMutations = listOf(
                    com.xjtu.toolbox.archive.sync.RowMutation(family.relPath, emptyList(), emptyList(), emptySet()),
                ),
            )
            assertEquals("accA", entry.rowAccountId)
            rollback.record(entry)

            // 换到 accB 的库：撤销被拒，accB 的行族原样
            val bName = com.xjtu.toolbox.desktop.archive.DesktopArchiveRows.storeName(family, "accB")
            storeOf(bName).putString(key, "[{\"x\":1}]")
            assertTrue(rollback.popLatest(target("accB")).isFailure)
            assertEquals("[{\"x\":1}]", storeOf(bName).getString(key))
            assertTrue("拒绝后日志仍保留", rollback.canUndo())

            // 原账号：可以还原
            assertTrue(rollback.popLatest(target("accA")).isSuccess)
            assertFalse(rollback.canUndo())
        } finally {
            com.xjtu.toolbox.account.AccountContext.activeAccountId = prevAccount
        }
    }

    @Test
    fun `延后导入由应用级作用域持有，完成后才回调，空账号不启动`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            assertNull(launchDeferredArchiveImport(scope, null) { error("不应回调") })
            assertNull(launchDeferredArchiveImport(scope, " ") { error("不应回调") })
            val gate = java.util.concurrent.CountDownLatch(1)
            val done = java.util.concurrent.CountDownLatch(1)
            var completed: ArchiveImportAttempt? = null
            val job = launchDeferredArchiveImport(scope, "accA", importBlock = { gate.await(); null }) {
                completed = it
                done.countDown()
            }!!
            assertNull("导入未结束前不得回调", completed)
            gate.countDown()
            assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.join()
            assertTrue(completed!!.attempted)
        } finally {
            scope.cancel()
        }
    }
    @Test
    fun `无账号时没有待导入存档照常放行同步，有存档等账号则保持等待`() {
        var invoked = 0
        val none = runPendingArchiveImportForAccount(null, hasPendingArchive = { false }) { invoked++; null }
        assertTrue(none.attempted)
        val waiting = runPendingArchiveImportForAccount(null, hasPendingArchive = { true }) { invoked++; null }
        assertFalse(waiting.attempted)
        assertEquals(0, invoked)
    }

    @Test
    fun `延后导入拿到账号锁后发现账号已删除则不写入也不标记`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val mutex = kotlinx.coroutines.sync.Mutex()
            var imported = 0
            val done = java.util.concurrent.CountDownLatch(1)
            var result: ArchiveImportAttempt? = null
            mutex.lock() // 模拟删除流程持锁
            val job = launchDeferredArchiveImport(
                scope, "accA", accountLock = mutex, accountStillKnown = { false },
                importBlock = { imported++; null },
            ) { result = it; done.countDown() }!!
            delay(100)
            assertNull("删除持锁期间导入必须等待", result)
            mutex.unlock()
            assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
            job.join()
            assertTrue(result!!.accountRemoved)
            assertFalse(result!!.attempted)
            assertEquals(0, imported)

            // 账号仍在 ⇒ 正常导入
            val done2 = java.util.concurrent.CountDownLatch(1)
            launchDeferredArchiveImport(
                scope, "accA", accountLock = mutex, accountStillKnown = { true },
                importBlock = { imported++; null },
            ) { result = it; done2.countDown() }!!.join()
            assertTrue(done2.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(result!!.attempted)
            assertEquals(1, imported)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `同步写回目标在账号变更后拒绝写入`() {
        var current: String? = "accA"
        val stores = mutableMapOf<String, KeyValueStore>()
        val delegate = DesktopArchiveImportTarget(
            storeOf = { name -> stores.getOrPut(name) { InMemoryKeyValueStore() } },
            files = null,
            dataRoot = null,
            boundAccountId = "accA",
        )
        val target = com.xjtu.toolbox.desktop.archive.DesktopArchiveHost.AccountPinnedArchiveImportTarget(delegate, "accA") { current }
        target.removeKey("some_store", "k") // 账号一致：放行
        current = "accB"
        assertTrue(runCatching { target.removeKey("some_store", "k") }.isFailure)
        assertTrue(runCatching { target.putFile("", "x", "{}") }.isFailure)
        current = null
        assertTrue(runCatching { target.applyRowFile("", "x", "[]") }.isFailure)
    }

    @Test
    fun `回滚记录不会把另一账号分区的快照并进待提交记录`() {
        val storage = object : SyncRollbackStorage {
            var raw: String? = null
            override fun loadAll() = raw
            override fun saveAll(json: String) { raw = json }
        }
        val store = com.xjtu.toolbox.archive.sync.SyncRollbackStore(storage)
        val rowA = com.xjtu.toolbox.archive.sync.RollbackRowEntry("rows/a", "[1]")
        val rowB = com.xjtu.toolbox.archive.sync.RollbackRowEntry("rows/b", "[2]")
        store.record(com.xjtu.toolbox.archive.sync.RollbackEntry("a", 1, 1, rows = listOf(rowA), pending = true, rowAccountId = "accA"))
        store.record(com.xjtu.toolbox.archive.sync.RollbackEntry("b", 2, 2, rows = listOf(rowB), pending = true, rowAccountId = "accB"))
        val entries = com.xjtu.toolbox.util.AppJson.decodeFromString<List<com.xjtu.toolbox.archive.sync.RollbackEntry>>(storage.raw!!)
        assertEquals(2, entries.size)
        val b = entries.first { it.id == "b" }
        val a = entries.first { it.id == "a" }
        assertTrue(b.pending); assertEquals(listOf(rowB), b.rows); assertEquals("accB", b.rowAccountId)
        assertFalse(a.pending); assertEquals(listOf(rowA), a.rows); assertEquals("accA", a.rowAccountId)
        // 同分区重试仍合并
        store.record(com.xjtu.toolbox.archive.sync.RollbackEntry("b2", 3, 3, rows = listOf(rowA), pending = true, rowAccountId = "accB"))
        val again = com.xjtu.toolbox.util.AppJson.decodeFromString<List<com.xjtu.toolbox.archive.sync.RollbackEntry>>(storage.raw!!)
        assertEquals(2, again.size)
        assertEquals(2, again.first { it.pending }.rows.size)
    }

}

private class CountingSyncTransport(
    private val onGet: suspend (callIndex: Int) -> Unit = {},
) : SyncTransport {
    private val counter = java.util.concurrent.atomic.AtomicInteger(0)
    private val stateCounter = java.util.concurrent.atomic.AtomicInteger(0)
    val getCount: Int get() = counter.get()
    val stateGetCount: Int get() = stateCounter.get()

    override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> {
        val callIndex = counter.incrementAndGet()
        if (relativePath == com.xjtu.toolbox.archive.sync.SyncPaths.STATE_FILE) {
            stateCounter.incrementAndGet()
        }
        onGet(callIndex)
        return Result.failure(WebDavNotFoundException("404 $relativePath"))
    }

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

    override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> =
        Result.success(true)
}

private class InMemoryKeyValueStore : KeyValueStore {
    private val map = linkedMapOf<String, Any>()

    override fun getString(key: String): String? = map[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) {
        map[key] = value
    }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) {
        map[key] = value
    }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = (map[key] as? Set<String>)?.toSet()
    override fun putStringSet(key: String, value: Set<String>) {
        map[key] = value.toSet()
    }
    override fun remove(key: String) {
        map.remove(key)
    }
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() {
        map.clear()
    }
}
