package com.xjtu.toolbox.server

import com.xjtu.toolbox.archive.ArchiveFileBackend
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.JvmFileBackend
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.platform.dataRootOverride
import java.io.File
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncRoutesTest {

    private class FakeSyncHost : ServeSyncHost {
        var serverUrl = "https://dav.example.com/dav"
        var remoteDir = "dzhz-backup"
        var username = "alice"
        var password = "fake-secret-value-000"
        var options = SyncOptions(enabled = false, intervalMinutes = 120)
        var tested = false
        var cleared = false
        var lastTrigger: SyncTrigger? = null
        var lastForce: Boolean? = null
        var lastCopiedSlot: DeviceFormFactor? = null

        override fun getConfig(): SyncConfigDto = SyncConfigDto(
            serverUrl = serverUrl,
            remoteDir = remoteDir,
            username = username,
            hasPassword = password.isNotEmpty(),
            lastUploadAtMs = 1_760_000_000_000L,
            lastUploadSizeBytes = 2048L,
            lastDownloadAtMs = 0L,
            lastEtag = "\"etag-1\"",
            autoSync = SyncAutoStateDto(
                enabled = options.enabled,
                intervalMinutes = options.intervalMinutes,
                syncSessions = options.syncSessions,
                syncMedia = options.syncMedia,
                syncProfile = options.syncProfile,
                pausedAuth = false,
                lastAtMs = 1_760_000_000_000L,
                lastRev = 3L,
                lastStatus = "ok",
                pendingConfirmReason = "",
                tested = tested,
                canUndo = true,
            ),
        )

        override fun saveConfig(
            serverUrl: String?,
            remoteDir: String?,
            username: String?,
            password: String?,
            keepPassword: Boolean,
            options: SyncOptions?,
        ): SyncConfigDto {
            if (serverUrl != null) {
                this.serverUrl = serverUrl
                if (remoteDir != null) this.remoteDir = remoteDir
                if (username != null) this.username = username
                this.password = password ?: if (keepPassword) this.password else ""
            }
            if (options != null) this.options = options
            return getConfig()
        }

        override fun clearConfig(): SyncConfigDto {
            cleared = true
            serverUrl = ""
            username = ""
            password = ""
            tested = false
            options = SyncOptions()
            return getConfig()
        }

        override suspend fun testConnection(): Result<RemoteBackupMeta> {
            tested = true
            return Result.success(RemoteBackupMeta(exists = true, fileName = "state.json", sizeBytes = 1024L, etag = "\"e2\""))
        }

        override suspend fun runSync(trigger: SyncTrigger, force: Boolean): SyncOutcome {
            lastTrigger = trigger
            lastForce = force
            return SyncOutcome.Synced(rev = 4L, uploaded = true, appliedKeys = 2, deletedKeys = 0, appliedFiles = 1, summary = "rev 4 done")
        }

        override suspend fun undoLastAutoSync(): Result<String> = Result.success("已撤销")

        override suspend fun listRemoteProfiles(): Result<Map<String, SyncProfileRef>> = Result.success(
            mapOf(DeviceFormFactor.MOBILE_COMPACT.slotId to SyncProfileRef("sha-1", 10L, "phone")),
        )

        override suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String> {
            lastCopiedSlot = slot
            return Result.success("已从 ${slot.slotId} 复制")
        }
    }

    @Test
    fun `config requires token and never exposes raw password`() {
        val fake = FakeSyncHost()
        val (server, harness) = startEndpointServer("test-token-123") { syncRoutes(fake) }
        try {
            val unauth = harness.get("/api/sync/config", bearer = null)
            assertEquals(401, unauth.statusCode())

            val resp = harness.get("/api/sync/config")
            assertEquals(200, resp.statusCode())
            assertFalse(resp.body().contains(fake.password), "响应不得包含原始密码")
            val data = envelopeData(resp)
            assertTrue(data.getValue("hasPassword").jsonPrimitive.boolean)
            assertNull(data["password"])
        } finally {
            server.stop(50, 200)
        }
    }

    @Test
    fun `save rejects public plaintext http keeps password and delete clears`() {
        val fake = FakeSyncHost()
        val (server, harness) = startEndpointServer("test-token-123") { syncRoutes(fake) }
        try {
            val bad = harness.postJson(
                "/api/sync/config",
                """{"serverUrl":"http://dav.example.com/dav/","remoteDir":"dzhz-backup"}""",
            )
            assertEquals(400, bad.statusCode())
            assertEquals(400, envelopeCode(bad))

            val saved = harness.postJson(
                "/api/sync/config",
                """{"serverUrl":"http://127.0.0.1:8080/dav/","keepPassword":true,"options":{"enabled":true,"intervalMinutes":30}}""",
            )
            assertEquals(200, saved.statusCode())
            assertEquals("fake-secret-value-000", fake.password)
            assertFalse(saved.body().contains("fake-secret-value-000"))
            val auto = envelopeData(saved).getValue("autoSync").jsonObject
            assertTrue(auto.getValue("enabled").jsonPrimitive.boolean)
            assertEquals(30, auto.getValue("intervalMinutes").jsonPrimitive.int)

            val cleared = harness.delete("/api/sync/config")
            assertEquals(200, cleared.statusCode())
            assertTrue(fake.cleared)
            assertFalse(envelopeData(cleared).getValue("hasPassword").jsonPrimitive.boolean)
        } finally {
            server.stop(50, 200)
        }
    }

    @Test
    fun `test run undo profiles and copy-profile round-trip via fake host`() {
        val fake = FakeSyncHost()
        val (server, harness) = startEndpointServer("test-token-123") { syncRoutes(fake) }
        try {
            val testResp = harness.postJson("/api/sync/test", "{}")
            assertEquals(200, testResp.statusCode())
            assertTrue(fake.tested)
            assertEquals("state.json", envelopeData(testResp).getValue("fileName").jsonPrimitive.content)

            val runResp = harness.postJson("/api/sync/run", """{"manualUpload":true,"force":true}""")
            assertEquals(200, runResp.statusCode())
            assertEquals(SyncTrigger.MANUAL_UPLOAD, fake.lastTrigger)
            assertEquals(true, fake.lastForce)
            assertEquals("SYNCED", envelopeData(runResp).getValue("status").jsonPrimitive.content)
            assertFalse(runResp.body().contains(fake.password))

            val undoResp = harness.postJson("/api/sync/undo", "{}")
            assertEquals(200, undoResp.statusCode())
            assertEquals("已撤销", envelopeData(undoResp).getValue("message").jsonPrimitive.content)

            val profilesResp = harness.get("/api/sync/profiles")
            assertEquals(200, profilesResp.statusCode())
            assertTrue("mobile-compact" in envelopeData(profilesResp).getValue("profiles").jsonObject)

            val badCopy = harness.postJson("/api/sync/copy-profile", """{"slotId":"unknown"}""")
            assertEquals(400, badCopy.statusCode())

            val copyResp = harness.postJson("/api/sync/copy-profile", """{"slotId":"mobile-compact"}""")
            assertEquals(200, copyResp.statusCode())
            assertEquals(DeviceFormFactor.MOBILE_COMPACT, fake.lastCopiedSlot)
        } finally {
            server.stop(50, 200)
        }
    }

    @Test
    fun `ServeHttps forwards injected syncHost to sync routes`() {
        val prevRoot = dataRootOverride
        val root = Files.createTempDirectory("xjtu-serve-https-sync-host").toFile()
        dataRootOverride = root
        val fake = FakeSyncHost().apply { serverUrl = "https://injected.example.com/dav" }
        var https: ServeHttps? = null
        try {
            val config = ServeConfig.parse(arrayOf("--https", "--port", "0"))
            val material = ServeTls.prepare(assertNotNull(config.tls), config.host)
            val token = "https-sync-token-123"
            https = ServeHttps.start(config, token, ServeSession(), material.context, syncHost = fake)

            val certificate = ServeTls.certificate(material.keyStore, material.alias)
            val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry(material.alias, certificate)
            }
            val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(trust)
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }
            val client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .sslContext(ssl)
                .proxy(ProxySelector.of(null))
                .build()
            val req = HttpRequest.newBuilder(URI.create("https://127.0.0.1:${https.port}/api/sync/config"))
                .header("Authorization", "Bearer $token")
                .GET()
                .build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, resp.statusCode())
            assertTrue(resp.body().contains("https://injected.example.com/dav"))
        } finally {
            https?.close()
            dataRootOverride = prevRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun `discoverSessionSuffixes and ServeSnapshotProvider include imported session directories on disk`() {
        val prevRoot = dataRootOverride
        val root = Files.createTempDirectory("xjtu-serve-session-discovery").toFile()
        val outside = Files.createTempDirectory("xjtu-serve-session-outside").toFile()
        dataRootOverride = root
        try {
            File(root, "agent_sessions").mkdirs()
            val importedDir = File(root, "agent_sessions_imported").apply { mkdirs() }
            File(importedDir, "convo_1.json").writeText("""{"id":"1"}""")
            File(root, "agent_sessions..").mkdirs()
            File(root, "agent_sessions_not_dir").writeText("ignored")
            runCatching { Files.createSymbolicLink(root.toPath().resolve("agent_sessions_escape"), outside.toPath()) }

            val suffixes = discoverSessionSuffixes(root, accountSuffixes = listOf("_local", "_imported"))
            assertTrue("_local" in suffixes)
            assertTrue("default" in suffixes)
            assertTrue("_" in suffixes)
            assertTrue("" in suffixes)
            assertTrue("_imported" in suffixes)
            assertEquals(suffixes.size, suffixes.distinct().size)
            assertFalse(".." in suffixes)
            assertFalse("_not_dir" in suffixes)
            assertFalse("_escape" in suffixes, "指向数据根外部的符号链接目录必须被忽略")

            var reads = 0
            val backend = JvmFileBackend(root)
            val counted = object : ArchiveFileBackend by backend {
                override fun read(suffix: String, relPath: String): String? {
                    reads++
                    return backend.read(suffix, relPath)
                }
            }
            val provider = ServeSnapshotProvider(root, fileBackend = { counted })
            assertTrue(provider.snapshot(includeSessions = false).files.isEmpty())
            assertEquals(0, reads)
            val files = provider.snapshot(includeSessions = true).files
            assertEquals(1, reads)
            assertEquals(provider.readFiles(), files)
            assertTrue(files.any { it.suffix == "_imported" && it.relPath == "agent_sessions/convo_1.json" && it.content == """{"id":"1"}""" })
        } finally {
            dataRootOverride = prevRoot
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun `serve 按行同步自建日程，不接收自己不读的课表缓存`() {
        val prevRoot = dataRootOverride
        val root = Files.createTempDirectory("xjtu-serve-courses").toFile()
        dataRootOverride = root
        try {
            val provider = ServeSnapshotProvider(root)
            val path = "courses/custom_courses.json"
            val target = provider.importTarget()
            val rows = """[{"id":1,"accountId":"a","courseName":"自习"}]"""
            assertTrue(target.applyRowFile("", path, rows))
            assertEquals(rows, target.readFile("", path))
            assertEquals(listOf(path to rows), provider.readFiles().map { it.relPath to it.content })
            // 解不开的不能当成没有日程，交给同步报错
            assertTrue(target.applyRowFile("", path, "[{"))
            assertEquals("[{", provider.readFiles().single().content)
            assertTrue(target.deleteRowFile("", path))
            assertNull(target.readFile("", path))
            assertTrue(provider.readFiles().isEmpty())

            assertTrue(provider.acceptsFile("", path))
            assertTrue(provider.acceptsFile("_a", "agent_sessions/convo_1.json"))
            assertFalse(provider.acceptsFile("_a", "schedule/exam.json"))
            File(root, "agent_sessions_imported").mkdirs()
            assertTrue(provider.ownsSuffix("_imported", emptyList()))
            assertFalse(provider.ownsSuffix("_other", emptyList()))
        } finally {
            dataRootOverride = prevRoot
            root.deleteRecursively()
        }
    }

    @Test
    fun `serve snapshot provider and import target declare unsupported binary and row families except custom courses`() {
        val root = Files.createTempDirectory("xjtu-serve-caps").toFile()
        try {
            val provider = ServeSnapshotProvider(root)
            assertFalse(provider.supportsBinaryFiles)
            assertTrue(provider.supportsSessions)

            val target = ServeArchiveImportTarget(root)
            assertTrue(target.supportsRowFamily("courses/custom_courses.json"))
            assertFalse(target.supportsRowFamily("jiaocai/jiaocai1_shelf.json"))
            assertFalse(target.supportsRowFamily("downloads/tasks.json"))
        } finally {
            root.deleteRecursively()
        }
    }
}
