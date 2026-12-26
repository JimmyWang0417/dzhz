package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WebDavRemoteStateTest {

    @Test
    fun `previewGuard cancels stale job and rejects stale token`() {
        val guard = PreviewGuard()
        val firstToken = guard.token
        val firstJob = Job()
        guard.mirrorJob = firstJob
        assertTrue(guard.isCurrent(firstToken))

        val secondToken = guard.advanceAndCancel()
        assertNotEquals(firstToken, secondToken)
        assertTrue(firstJob.isCancelled)
        assertFalse(guard.isCurrent(firstToken))
        assertTrue(guard.isCurrent(secondToken))

        val secondJob = Job()
        guard.mirrorJob = secondJob
        guard.clearJobIfCurrent(firstToken)
        assertSame(secondJob, guard.mirrorJob)

        guard.clearJobIfCurrent(secondToken)
        assertEquals(null, guard.mirrorJob)
        assertFalse(secondJob.isCancelled)
    }

    @Test
    fun `formatRemoteDirForInput maps root empty string to slash`() {
        assertEquals("/", formatRemoteDirForInput(""))
        assertEquals("dzhz-backup", formatRemoteDirForInput("dzhz-backup"))
        assertEquals("nested/dir", formatRemoteDirForInput("nested/dir"))
    }

    @Test
    fun `isSameDestination compares url dir and username only`() {
        val record = WebDavSyncRecord(
            serverUrl = "https://dav.example.com",
            remoteDir = "",
            username = "alice",
            password = "old",
        )
        val same = WebDavConfig(
            serverUrl = "https://dav.example.com",
            remoteDir = "",
            username = "alice",
            password = "new",
            fileName = "other.zip",
        )
        assertTrue(isSameDestination(record, same))
        assertFalse(isSameDestination(record, same.copy(serverUrl = "https://other.example.com")))
        assertFalse(isSameDestination(record, same.copy(remoteDir = "dzhz-backup")))
        assertFalse(isSameDestination(record, same.copy(username = "bob")))
    }

    @Test
    fun `formatRemoteMeta distinguishes auto-created backup dir`() {
        val missingRootDir = com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta(
            exists = false,
            fileName = "dzhz-archive.zip",
            dirExists = false,
        )
        assertEquals("连接成功，主目录可用；首次上传时将自动创建备份目录", formatRemoteMeta(missingRootDir))
        assertEquals("连接成功，远端目录尚未存在备份文件", formatRemoteMeta(missingRootDir.copy(dirExists = true)))
    }

    @Test
    fun `previewBackupFileUrl resolves default subdir and explicit root`() {
        assertEquals(
            "https://dav.jianguoyun.com/dav/dzhz-backup/dzhz-archive.zip",
            previewBackupFileUrl("https://dav.jianguoyun.com/dav/", "").getOrThrow(),
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/dzhz-archive.zip",
            previewBackupFileUrl("https://dav.jianguoyun.com/dav", "/").getOrThrow(),
        )
        assertTrue(previewBackupFileUrl("https://dav.jianguoyun.com/dav", "../bad").isFailure)
    }

    @Test
    fun `serverUrlInputError only warns on http or invalid urls`() {
        assertNull(serverUrlInputError("", evaluateServerUrl("")))
        assertNull(serverUrlInputError("https://dav.example.com/dav", evaluateServerUrl("https://dav.example.com/dav")))

        val publicHttp = serverUrlInputError("http://dav.example.com/dav", evaluateServerUrl("http://dav.example.com/dav"))
        assertTrue(publicHttp != null && "HTTPS" in publicHttp)

        val localHttp = serverUrlInputError("http://192.168.1.2/dav", evaluateServerUrl("http://192.168.1.2/dav"))
        assertTrue(localHttp != null && "局域网" in localHttp)

        val upperHttp = serverUrlInputError("HTTP://", evaluateServerUrl("HTTP://"))
        assertTrue(upperHttp != null && "HTTPS" in upperHttp)

        val malformed = serverUrlInputError("dav.example.com", evaluateServerUrl("dav.example.com"))
        assertTrue(malformed != null && "地址格式不正确" in malformed)
    }

    @Test
    fun `remoteDirInputError and displayRemoteDir handle empty root and traversal`() {
        assertNull(remoteDirInputError(""))
        assertNull(remoteDirInputError("/"))
        assertNull(remoteDirInputError("dzhz-backup"))
        assertTrue(remoteDirInputError("../bad") != null)

        assertEquals("/", displayRemoteDir(""))
        assertEquals("/", displayRemoteDir(" / "))
        assertEquals("dzhz-backup", displayRemoteDir("dzhz-backup"))
        assertEquals("nested/dir", displayRemoteDir("/nested/dir/"))
    }

    @Test
    fun `resolveWebDavScreenMode covers unconfigured configured and editing`() {
        assertEquals(WebDavScreenMode.UNCONFIGURED, resolveWebDavScreenMode(isConfigured = false, editingConfig = false))
        assertEquals(WebDavScreenMode.UNCONFIGURED, resolveWebDavScreenMode(isConfigured = false, editingConfig = true))
        assertEquals(WebDavScreenMode.CONFIGURED, resolveWebDavScreenMode(isConfigured = true, editingConfig = false))
        assertEquals(WebDavScreenMode.EDITING, resolveWebDavScreenMode(isConfigured = true, editingConfig = true))
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `in-flight applyImport keeps preview across owner and sibling dispose until completion`() =
        kotlinx.coroutines.test.runTest {
            var discarded = 0
            val applyStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseApply = kotlinx.coroutines.CompletableDeferred<Unit>()
            val store = WebDavSyncStore(EmptyKv(), EmptyKv()).apply {
                saveConfig("https://dav.example.com/dav", "dzhz-backup", "alice", "secret")
            }
            val host = object : RemoteBackupHost {
                override val store = store
                override val channel = object : RemoteBackupChannel {
                    override val id = "fake"
                    override val displayName = "Fake"
                    override suspend fun testConnection() =
                        Result.success(com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta(exists = true, fileName = "b.zip"))
                    override suspend fun fetchMetadata() =
                        Result.success(com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta(exists = true, fileName = "b.zip"))
                    override suspend fun uploadArchive(zipBytes: ByteArray) =
                        Result.success(com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta(exists = true, fileName = "b.zip"))
                    override suspend fun downloadArchive() = Result.success(byteArrayOf(1, 2, 3))
                }
                override val platformNotice: String? = null
                override val persistCredentialsSupported: Boolean = true
                override suspend fun exportArchiveZip(): Result<ByteArray> = Result.success(byteArrayOf())
                override suspend fun planRemoteZip(
                    zipBytes: ByteArray,
                    mode: com.xjtu.toolbox.archive.ArchiveImportMode,
                ): com.xjtu.toolbox.archive.ArchivePlanOutcome =
                    com.xjtu.toolbox.archive.ArchivePlanOutcome.Ok(
                        com.xjtu.toolbox.archive.ArchiveImportPlan(
                            mode = mode,
                            diff = com.xjtu.toolbox.archive.ArchiveImportDiff(),
                            steps = emptyList(),
                        ),
                    )
                override suspend fun applyRemotePlan(
                    plan: com.xjtu.toolbox.archive.ArchiveImportPlan,
                ): com.xjtu.toolbox.archive.ImportResult {
                    applyStarted.complete(Unit)
                    releaseApply.await()
                    return com.xjtu.toolbox.archive.ImportResult.Ok(
                        keysWritten = 1,
                        keysKept = 0,
                        filesWritten = 0,
                    )
                }
                override fun discardRemotePreview() {
                    discarded++
                }
            }
            val controllerA = WebDavBackupController(host, this, onConfigChanged = {}, onRestored = {})
            controllerA.initialize(0)
            controllerA.pull()
            advanceUntilIdle()
            assertTrue(
                controllerA.mergePlan != null,
                "status=${controllerA.status}, busy=${controllerA.isBusy}, pending=${controllerA.pendingZipBytes?.size}",
            )
            assertEquals(3, controllerA.pendingZipBytes?.size)

            controllerA.applyImport(com.xjtu.toolbox.archive.ArchiveImportMode.MERGE)
            runCurrent()
            applyStarted.await()
            assertTrue(controllerA.importBusy)

            controllerA.dispose()
            assertEquals(0, discarded)
            assertEquals(3, controllerA.pendingZipBytes?.size)

            val controllerB = WebDavBackupController(host, this, onConfigChanged = {}, onRestored = {})
            controllerB.dispose()
            assertEquals(0, discarded)

            releaseApply.complete(Unit)
            advanceUntilIdle()
            assertFalse(controllerA.importBusy)
            assertEquals(1, discarded)
            assertNull(controllerA.pendingZipBytes)

            controllerA.dispose()
            assertEquals(1, discarded)
        }
}

private class EmptyKv : com.xjtu.toolbox.platform.KeyValueStore {
    private val map = mutableMapOf<String, Any>()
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
    override fun contains(key: String): Boolean = key in map
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
}
