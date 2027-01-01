package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.platform.keyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class WebAutoSyncTest {

    @Test
    fun `putKey with null timestamp removes stale written_at key`() {
        val mem = InMemoryKeyValueStore()
        val target = WebArchiveImportTarget(storeOf = { mem })
        val key = "dark_mode"
        val atKey = key + ArchiveCodec.WRITTEN_AT_SUFFIX

        target.putKey("app_settings", key, StoreValue.S("dark"), at = 1_760_000_000_000L)
        assertEquals("1760000000000", mem.getString(atKey))

        target.putKey("app_settings", key, StoreValue.S("light"), at = null)
        assertEquals("light", mem.getString(key))
        assertNull(mem.getString(atKey), "at == null 时必须移除旧的 #written_at")
    }

    @Test
    fun `ServeRemoteBackupHost parses config without leaking password to localStorage`() = runTest {
        val credLs = keyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE)
        val syncLs = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE)
        credLs.clear()
        syncLs.clear()
        try {
            val responseBody = """
                {
                  "code": 0,
                  "data": {
                    "serverUrl": "https://dav.example.com/dav",
                    "remoteDir": "dzhz-backup",
                    "username": "alice",
                    "hasPassword": true,
                    "lastUploadAtMs": 1760000000000,
                    "lastUploadSizeBytes": 4096,
                    "lastDownloadAtMs": 0,
                    "lastEtag": "\"e1\"",
                    "autoSync": {
                      "enabled": true,
                      "intervalMinutes": 30,
                      "syncSessions": true,
                      "syncMedia": false,
                      "syncProfile": true,
                      "pausedAuth": false,
                      "lastAtMs": 1760000000000,
                      "lastRev": 5,
                      "lastStatus": "synced",
                      "pendingConfirmReason": "",
                      "tested": true,
                      "canUndo": true
                    }
                  },
                  "message": null
                }
            """.trimIndent()
            val mockClient = HttpClient(
                MockEngine {
                    respond(
                        content = responseBody,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            )
            val host = createServeRemoteBackupHost(mockClient, baseUrl = "")
            assertTrue(host.persistCredentialsSupported)
            assertEquals(SERVE_SYNC_NOTICE, host.platformNotice)

            val cfg = host.refreshConfig().getOrThrow()
            assertEquals("https://dav.example.com/dav", cfg.serverUrl)
            assertEquals("alice", cfg.username)
            assertTrue(cfg.hasPassword)
            assertTrue(host.hasSavedPassword)
            assertTrue(cfg.autoSync.enabled)
            assertEquals(30, cfg.autoSync.intervalMinutes)
            assertFalse(cfg.autoSync.syncMedia)
            assertTrue(cfg.autoSync.tested)
            assertTrue(cfg.autoSync.canUndo)

            assertEquals("", host.store.load().password, "内存凭据仓不得缓存服务端密码")
            assertNull(credLs.getString("password"), "密码绝不能写入 localStorage")
            assertNull(syncLs.getString("server_url"), "serve 代理配置不应污染 localStorage")
        } finally {
            credLs.clear()
            syncLs.clear()
        }
    }

    @Test
    fun `ServeRemoteBackupHost proxySyncActions routes endpoints tracks configRevision and rejects raw archive io`() = runTest {
        val requests = mutableListOf<Triple<HttpMethod, String, String?>>()
        var failNext = false
        val configuredJson = """
            {
              "code": 0,
              "data": {
                "serverUrl": "https://dav.example.com/dav",
                "remoteDir": "dzhz-backup",
                "username": "alice",
                "hasPassword": true,
                "lastUploadAtMs": 1760000000000,
                "lastUploadSizeBytes": 4096,
                "lastDownloadAtMs": 0,
                "lastEtag": "\"e1\"",
                "autoSync": {
                  "enabled": true,
                  "intervalMinutes": 15,
                  "syncSessions": true,
                  "syncMedia": true,
                  "syncProfile": true,
                  "pausedAuth": false,
                  "lastAtMs": 1760000000000,
                  "lastRev": 5,
                  "lastStatus": "synced",
                  "pendingConfirmReason": "",
                  "tested": true,
                  "canUndo": true
                }
              },
              "message": null
            }
        """.trimIndent()
        val clearedJson = """
            {
              "code": 0,
              "data": {
                "serverUrl": "",
                "remoteDir": "dzhz-backup",
                "username": "",
                "hasPassword": false,
                "lastUploadAtMs": 0,
                "lastUploadSizeBytes": 0,
                "lastDownloadAtMs": 0,
                "lastEtag": "",
                "autoSync": {
                  "enabled": false,
                  "intervalMinutes": 120,
                  "syncSessions": true,
                  "syncMedia": true,
                  "syncProfile": true,
                  "pausedAuth": false,
                  "lastAtMs": 0,
                  "lastRev": 0,
                  "lastStatus": "",
                  "pendingConfirmReason": "",
                  "tested": false,
                  "canUndo": false
                }
              },
              "message": null
            }
        """.trimIndent()

        val mockClient = HttpClient(
            MockEngine { req ->
                val path = req.url.encodedPath
                val body = (req.body as? TextContent)?.text
                requests += Triple(req.method, path, body)
                val response = when {
                    failNext -> """{"code":1,"message":"boom"}"""
                    req.method == HttpMethod.Get && path == "/api/sync/config" -> configuredJson
                    req.method == HttpMethod.Post && path == "/api/sync/config" -> configuredJson
                    req.method == HttpMethod.Post && path == "/api/sync/test" ->
                        """{"code":0,"data":{"exists":true,"fileName":"state.json","sizeBytes":2048,"dirExists":true}}"""
                    req.method == HttpMethod.Delete && path == "/api/sync/config" -> clearedJson
                    req.method == HttpMethod.Post && path == "/api/sync/run" ->
                        """{"code":0,"data":{"status":"SYNCED","rev":6,"uploaded":true,"appliedKeys":1,"deletedKeys":0,"appliedFiles":0,"message":"ok"}}"""
                    req.method == HttpMethod.Post && path == "/api/sync/undo" ->
                        """{"code":0,"data":{"message":"已撤销"}}"""
                    req.method == HttpMethod.Get && path == "/api/sync/profiles" ->
                        """{"code":0,"data":{"profiles":{"mobile-compact":{"sha256":"sha-1","updatedAt":10,"updatedBy":"phone"}}}}"""
                    req.method == HttpMethod.Post && path == "/api/sync/copy-profile" ->
                        """{"code":0,"data":{"message":"已复制布局"}}"""
                    else -> error("unexpected request: ${req.method} $path")
                }
                respond(
                    content = response,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        )

        val host = createServeRemoteBackupHost(mockClient, baseUrl = "")
        val proxy = assertNotNull(host.proxySyncActions)
        assertEquals(0, host.configRevision)
        assertEquals(0, proxy.configRevision)
        assertFalse(proxy.hasSavedPassword)

        host.refreshConfig().getOrThrow()
        assertEquals(1, host.configRevision)
        assertEquals(1, proxy.configRevision)
        assertTrue(proxy.hasSavedPassword)

        proxy.saveConfig(
            serverUrl = "https://dav.example.com/dav",
            remoteDir = "dzhz-backup",
            username = "alice",
            password = null,
            keepPassword = true,
            options = SyncOptions(enabled = true, intervalMinutes = 15),
        ).getOrThrow()
        assertEquals(2, proxy.configRevision)

        val saveRequestsBeforeTest = requests.count { it.first == HttpMethod.Post && it.second == "/api/sync/config" }
        val meta = host.channel.testConnection().getOrThrow()
        assertTrue(meta.exists)
        assertEquals("state.json", meta.fileName)
        assertEquals(
            saveRequestsBeforeTest,
            requests.count { it.first == HttpMethod.Post && it.second == "/api/sync/config" },
            "testConnection 不应再次发送 POST /api/sync/config",
        )

        val synced = assertIs<SyncOutcome.Synced>(proxy.runSync(SyncTrigger.MANUAL_SYNC, force = true).getOrThrow())
        assertEquals(6L, synced.rev)
        assertEquals("已撤销", proxy.undoLastSync().getOrThrow())
        assertTrue(DeviceFormFactor.MOBILE_COMPACT.slotId in proxy.listProfiles().getOrThrow())
        assertEquals("已复制布局", proxy.copyProfileLayoutFrom(DeviceFormFactor.MOBILE_COMPACT).getOrThrow())

        proxy.clearConfig().getOrThrow()
        assertEquals(3, proxy.configRevision)
        assertFalse(proxy.hasSavedPassword)
        assertFalse(host.store.isConfigured())

        failNext = true
        assertTrue(host.refreshConfig().isFailure)
        assertEquals(3, proxy.configRevision, "失败刷新不应推进 configRevision")
        failNext = false

        val requestsBeforeRawIo = requests.size
        assertIs<UnsupportedOperationException>(host.channel.uploadArchive(byteArrayOf(1, 2, 3)).exceptionOrNull())
        assertIs<UnsupportedOperationException>(host.channel.downloadArchive().exceptionOrNull())
        assertEquals(requestsBeforeRawIo, requests.size, "uploadArchive/downloadArchive 不应发请求或静默丢弃字节")
    }

    @Test
    fun `static web host keeps auto_sync_enabled session-only and declares limited capabilities`() {
        val persistent = InMemoryKeyValueStore()
        persistent.putString("auto_sync_enabled", "true")
        val cred = InMemoryKeyValueStore()

        val firstSession = WebArchiveHost.createWebRemoteBackupHost(configStore = persistent, credentialStore = cred)
        assertFalse(firstSession.supportsSessionSyncToggle)
        assertNull(firstSession.proxySyncActions)
        assertFalse(firstSession.store.loadAutoSyncState().options.enabled, "重启会话后 auto_sync_enabled 必须默认关闭")
        assertNull(persistent.getString("auto_sync_enabled"), "历史残留的 auto_sync_enabled 必须从持久存储清除")

        firstSession.store.saveConfig("https://dav.example.com/dav", "dzhz-backup", "alice", "temp-pass")
        firstSession.store.saveAutoSyncOptions(SyncOptions(enabled = true, intervalMinutes = 45, syncMedia = false))
        assertTrue(firstSession.store.loadAutoSyncState().options.enabled, "当前会话内应可开启")
        assertNull(persistent.getString("auto_sync_enabled"), "auto_sync_enabled 绝不能写入持久存储")
        assertEquals("45", persistent.getString("auto_sync_interval_minutes"), "其余选项应照常持久化")

        // 模拟页面刷新：复用同一份 persistent 存储新建宿主
        val reloaded = WebArchiveHost.createWebRemoteBackupHost(configStore = persistent, credentialStore = InMemoryKeyValueStore())
        val reloadedOptions = reloaded.store.loadAutoSyncState().options
        assertFalse(reloadedOptions.enabled, "页面刷新后 auto_sync_enabled 必须回到关闭")
        assertEquals(45, reloadedOptions.intervalMinutes)
        assertFalse(reloadedOptions.syncMedia)

        assertFalse(WebArchiveHost.WebSyncSnapshotProvider.supportsBinaryFiles)
        assertFalse(WebArchiveHost.WebSyncSnapshotProvider.supportsSessions)
        with(WebArchiveHost.WebSyncSnapshotProvider) {
            assertTrue(ownsAccount("web:campus:2210000001", accounts()))
            assertFalse(ownsAccount("2210000001", accounts()))
            assertTrue(acceptsFile("", "courses/custom_courses.json"))
            assertFalse(acceptsFile("", "jiaocai/jiaocai1_shelf.json"))
            assertFalse(acceptsFile("_2210000001", "schedule/exam.json"))
            assertFalse(acceptsStore("score_report_cache", ""))
        }
        val target = WebArchiveImportTarget(storeOf = { InMemoryKeyValueStore() })
        assertTrue(target.supportsRowFamily("courses/custom_courses.json"))
        assertFalse(target.supportsRowFamily("jiaocai/jiaocai1_shelf.json"))
        assertFalse(target.supportsRowFamily("downloads/tasks.json"))
        assertFalse(target.supportsRowFamily("agent_sessions/convo_1.json"))
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `ServeRemoteBackupHost ignores refreshConfig superseded by saveConfig or clearConfig`() = runTest {
        fun configJson(serverUrl: String, username: String, hasPassword: Boolean): String = """
            {
              "code": 0,
              "data": {
                "serverUrl": "$serverUrl",
                "remoteDir": "dzhz-backup",
                "username": "$username",
                "hasPassword": $hasPassword,
                "lastUploadAtMs": 0,
                "lastUploadSizeBytes": 0,
                "lastDownloadAtMs": 0,
                "lastEtag": "",
                "autoSync": {
                  "enabled": false,
                  "intervalMinutes": 120,
                  "syncSessions": true,
                  "syncMedia": true,
                  "syncProfile": true,
                  "pausedAuth": false,
                  "lastAtMs": 0,
                  "lastRev": 0,
                  "lastStatus": "",
                  "pendingConfirmReason": "",
                  "tested": false,
                  "canUndo": false
                }
              },
              "message": null
            }
        """.trimIndent()

        val oldJson = configJson("https://old.example.com/dav", "alice", hasPassword = true)
        val savedJson = configJson("https://new.example.com/dav", "bob", hasPassword = false)
        val clearedJson = configJson("", "", hasPassword = false)

        var getStarted: CompletableDeferred<Unit>? = null
        var getRelease: CompletableDeferred<Unit>? = null
        var getResponse = oldJson
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                val response = when {
                    req.method == HttpMethod.Get && path == "/api/sync/config" -> {
                        getStarted?.complete(Unit)
                        getRelease?.await()
                        getResponse
                    }
                    req.method == HttpMethod.Post && path == "/api/sync/config" -> savedJson
                    req.method == HttpMethod.Delete && path == "/api/sync/config" -> clearedJson
                    else -> error("unexpected request: ${req.method} $path")
                }
                respond(
                    content = response,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val host = createServeRemoteBackupHost(HttpClient(engine), baseUrl = "")

        val saveReadStarted = CompletableDeferred<Unit>()
        val saveReadRelease = CompletableDeferred<Unit>()
        getStarted = saveReadStarted
        getRelease = saveReadRelease
        getResponse = oldJson
        val staleAfterSave = async { host.refreshConfig() }
        saveReadStarted.await()

        host.saveConfig(serverUrl = "https://new.example.com/dav", remoteDir = "dzhz-backup", username = "bob").getOrThrow()
        assertEquals(1, host.configRevision)
        assertEquals("https://new.example.com/dav", host.store.load().serverUrl)
        assertFalse(host.hasSavedPassword)

        saveReadRelease.complete(Unit)
        assertEquals("https://new.example.com/dav", staleAfterSave.await().getOrThrow().serverUrl)
        assertEquals("https://new.example.com/dav", host.store.load().serverUrl)
        assertFalse(host.hasSavedPassword)
        assertEquals(1, host.configRevision, "被 saveConfig 覆盖的旧刷新不应推进 configRevision")

        val clearReadStarted = CompletableDeferred<Unit>()
        val clearReadRelease = CompletableDeferred<Unit>()
        getStarted = clearReadStarted
        getRelease = clearReadRelease
        getResponse = savedJson
        val staleAfterClear = async { host.refreshConfig() }
        clearReadStarted.await()

        host.clearConfig().getOrThrow()
        assertEquals(2, host.configRevision)
        assertFalse(host.store.isConfigured())

        clearReadRelease.complete(Unit)
        assertEquals("", staleAfterClear.await().getOrThrow().serverUrl)
        assertFalse(host.store.isConfigured())
        assertFalse(host.hasSavedPassword)
        assertEquals(2, host.configRevision, "被 clearConfig 覆盖的旧刷新不应推进 configRevision")
    }

    @Test
    fun `WebArchiveImportTarget deleteRowFile clears custom courses and rejects unsupported paths or suffixes`() {
        val stores = mutableMapOf<String, InMemoryKeyValueStore>()
        val target = WebArchiveImportTarget(storeOf = { name -> stores.getOrPut(name) { InMemoryKeyValueStore() } })
        val courseStore = stores.getOrPut(WebScheduleHost.CUSTOM_COURSE_STORE) { InMemoryKeyValueStore() }
        val rows = """[{"id":1,"courseName":"测试"}]"""
        target.putFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, rows)
        assertEquals(rows, target.readFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL))

        assertFalse(target.deleteRowFile("_2253415556", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertFalse(target.deleteRowFile("", ArchiveRowFamilies.JIAOCAI_SHELF_REL))
        assertFalse(target.deleteRowFile("", ArchiveRowFamilies.DOWNLOAD_TASKS_REL))
        assertFalse(target.deleteRowFile("", "agent_sessions/index.json"))
        assertEquals(rows, target.readFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertEquals(setOf(WebScheduleHost.CUSTOM_COURSE_STORE), stores.keys)

        assertTrue(target.deleteRowFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertNull(courseStore.getString(ArchiveRowFamilies.Family.CUSTOM_COURSES.key))
        assertNull(target.readFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertTrue(target.deleteRowFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL), "表已空时幂等返回 true")
    }
}
