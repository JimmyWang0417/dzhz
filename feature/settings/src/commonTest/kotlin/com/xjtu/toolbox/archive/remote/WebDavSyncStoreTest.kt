package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavSyncStoreTest {

    private class MemoryKeyValueStore : KeyValueStore {
        val data = mutableMapOf<String, String>()
        val durableWrites = mutableListOf<Pair<String, String?>>()
        var failOnKey: String? = null
        var failMessage: String = "storage write failed"

        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }

        override fun putStringDurably(key: String, value: String?) {
            if (key == failOnKey) throw IllegalStateException(failMessage)
            durableWrites += key to value
            putString(key, value)
        }

        override fun getBoolean(key: String, default: Boolean): Boolean = data[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun getInt(key: String, default: Int): Int = data[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = data[key]?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()
        override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))
        override fun remove(key: String) {
            data.remove(key)
        }

        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() {
            data.clear()
        }
    }

    private val samplePassword = "test-dav-pass-123"
    private val paddedPassword = "  $samplePassword  "

    @Test
    fun `saveConfig splits config from credentials and preserves password whitespace`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig(
            serverUrl = "  https://dav.example.com/remote.php/webdav  ",
            remoteDir = "  my-backups  ",
            username = "  alice  ",
            password = paddedPassword,
        )

        assertEquals("https://dav.example.com/remote.php/webdav", config.getString(WebDavSyncStore.KEY_SERVER_URL))
        assertEquals("my-backups", config.getString(WebDavSyncStore.KEY_REMOTE_DIR))
        assertNull(config.getString(WebDavSyncStore.KEY_USERNAME))
        assertNull(config.getString(WebDavSyncStore.KEY_PASSWORD))

        assertEquals("alice", creds.getString(WebDavSyncStore.KEY_USERNAME))
        assertEquals(paddedPassword, creds.getString(WebDavSyncStore.KEY_PASSWORD))
        assertNull(creds.getString(WebDavSyncStore.KEY_SERVER_URL))

        assertEquals(2, config.durableWrites.size)
        assertEquals(2, creds.durableWrites.size)
        assertTrue(store.isConfigured())

        val loaded = store.load()
        assertEquals("https://dav.example.com/remote.php/webdav", loaded.serverUrl)
        assertEquals("my-backups", loaded.remoteDir)
        assertEquals("alice", loaded.username)
        assertEquals(paddedPassword, loaded.password)

        val davConfig = store.toWebDavConfig()
        assertEquals("https://dav.example.com/remote.php/webdav", davConfig.serverUrl)
        assertEquals("my-backups", davConfig.remoteDir)
        assertEquals("alice", davConfig.username)
        assertEquals(paddedPassword, davConfig.password)
        assertEquals(WebDavUrlPolicy.DEFAULT_FILE_NAME, davConfig.fileName)
    }

    @Test
    fun `missing remoteDir defaults while explicit root empty string is preserved`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        val store = WebDavSyncStore(config, creds)

        assertEquals(WebDavSyncRecord.DEFAULT_REMOTE_DIR, store.load().remoteDir)

        store.saveConfig("https://dav.example.com", "", "bob", samplePassword)
        assertEquals("", config.getString(WebDavSyncStore.KEY_REMOTE_DIR))
        assertEquals("", store.load().remoteDir)
        assertEquals("", store.toWebDavConfig().remoteDir)

        val blankSaved = saveValidatedConfig(store, "https://dav.example.com", "   ", "bob", samplePassword)
        assertEquals(WebDavSyncRecord.DEFAULT_REMOTE_DIR, blankSaved.getOrThrow().second)
        assertEquals(WebDavSyncRecord.DEFAULT_REMOTE_DIR, store.load().remoteDir)

        val rootSaved = saveValidatedConfig(store, "https://dav.example.com", "/", "bob", samplePassword)
        assertEquals("", rootSaved.getOrThrow().second)
        assertEquals("", store.load().remoteDir)
        assertEquals("", store.toWebDavConfig().remoteDir)

        val multiSlash = saveValidatedConfig(store, "https://dav.example.com", "///", "bob", samplePassword)
        assertEquals("", multiSlash.getOrThrow().second)
        assertEquals("", store.load().remoteDir)
    }

    @Test
    fun `saveConfig clears sync metadata only when destination changes`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://a.example.com", "dzhz-backup", "alice", "pass-1")
        store.recordUpload(sizeBytes = 512L, etag = "e1", nowMs = 1000L)
        store.recordDownload(nowMs = 2000L)

        // 仅修改密码时保留既有同步元数据
        store.saveConfig("https://a.example.com", "dzhz-backup", "alice", "pass-2")
        val afterPass = store.load()
        assertEquals(1000L, afterPass.lastUploadAtMs)
        assertEquals(512L, afterPass.lastUploadSizeBytes)
        assertEquals(2000L, afterPass.lastDownloadAtMs)
        assertEquals("e1", afterPass.lastEtag)

        // 修改 serverUrl 清空元数据
        store.saveConfig("https://b.example.com", "dzhz-backup", "alice", "pass-2")
        assertMetaCleared(store.load())

        // 修改 remoteDir 清空元数据
        store.recordUpload(sizeBytes = 1024L, etag = "e2", nowMs = 3000L)
        store.recordDownload(nowMs = 4000L)
        store.saveConfig("https://b.example.com", "", "alice", "pass-2")
        assertMetaCleared(store.load())

        // 修改 username 清空元数据
        store.recordUpload(sizeBytes = 2048L, etag = "e3", nowMs = 5000L)
        store.recordDownload(nowMs = 6000L)
        store.saveConfig("https://b.example.com", "", "carol", "pass-2")
        assertMetaCleared(store.load())
    }

    @Test
    fun `saveValidatedConfig returns failure and rolls back when storage fails`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        val store = WebDavSyncStore(config, creds)

        store.saveConfig("https://a.example.com", "dir-a", "alice", "old-pass")
        store.recordUpload(sizeBytes = 256L, etag = "e1", nowMs = 1000L)
        store.recordDownload(nowMs = 2000L)

        // 凭据密码写入失败：回滚用户名且不改 configStore 与元数据
        creds.failOnKey = WebDavSyncStore.KEY_PASSWORD
        val credFailure = saveValidatedConfig(store, "https://b.example.com", "dir-b", "bob", "new-pass")
        assertTrue(credFailure.isFailure)
        assertEquals("https://a.example.com", store.load().serverUrl)
        assertEquals("dir-a", store.load().remoteDir)
        assertEquals("alice", store.load().username)
        assertEquals("old-pass", store.load().password)
        assertEquals(1000L, store.load().lastUploadAtMs)
        assertEquals(2000L, store.load().lastDownloadAtMs)

        // 非敏感配置写入失败：回滚已写凭据与 serverUrl，不清空元数据
        creds.failOnKey = null
        config.failOnKey = WebDavSyncStore.KEY_REMOTE_DIR
        val cfgFailure = saveValidatedConfig(store, "https://b.example.com", "dir-b", "bob", "new-pass")
        assertTrue(cfgFailure.isFailure)
        assertEquals("https://a.example.com", store.load().serverUrl)
        assertEquals("dir-a", store.load().remoteDir)
        assertEquals("alice", store.load().username)
        assertEquals("old-pass", store.load().password)
        assertEquals(1000L, store.load().lastUploadAtMs)
        assertEquals(2000L, store.load().lastDownloadAtMs)
    }

    @Test
    fun `toString hides password`() {
        val filled = WebDavSyncRecord(
            serverUrl = "https://dav.example.com",
            username = "alice",
            password = samplePassword,
        )
        assertFalse(filled.toString().contains(samplePassword))
        assertTrue(filled.toString().contains("password=***"))

        val empty = WebDavSyncRecord(serverUrl = "https://dav.example.com", password = "")
        assertTrue(empty.toString().contains("password=,"))
    }

    @Test
    fun `recordUpload and recordDownload persist metadata durably`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        val store = WebDavSyncStore(config, creds)

        store.recordUpload(sizeBytes = 4096L, etag = "  \"abc-123\"  ", nowMs = 1_760_000_000_000L)
        store.recordDownload(nowMs = 1_760_000_123_000L)

        val loaded = store.load()
        assertEquals(1_760_000_000_000L, loaded.lastUploadAtMs)
        assertEquals(4096L, loaded.lastUploadSizeBytes)
        assertEquals("\"abc-123\"", loaded.lastEtag)
        assertEquals(1_760_000_123_000L, loaded.lastDownloadAtMs)
        assertEquals(4, config.durableWrites.size)
    }

    @Test
    fun `clear removes only module keys and resets isConfigured`() {
        val config = MemoryKeyValueStore()
        val creds = MemoryKeyValueStore()
        config.putString("unrelated_config", "keep")
        creds.putString("unrelated_cred", "keep")
        val store = WebDavSyncStore(config, creds)

        assertFalse(store.isConfigured())
        store.saveConfig("https://dav.example.com", "dzhz-backup", "alice", samplePassword)
        store.recordUpload(sizeBytes = 128L, etag = "e1", nowMs = 1000L)
        store.recordDownload(nowMs = 2000L)
        assertTrue(store.isConfigured())

        store.clear()

        assertFalse(store.isConfigured())
        assertEquals("keep", config.getString("unrelated_config"))
        assertEquals("keep", creds.getString("unrelated_cred"))
        assertEquals(setOf("unrelated_config"), config.keys())
        assertEquals(setOf("unrelated_cred"), creds.keys())
    }

    private fun assertMetaCleared(record: WebDavSyncRecord) {
        assertEquals(0L, record.lastUploadAtMs)
        assertEquals(0L, record.lastUploadSizeBytes)
        assertEquals(0L, record.lastDownloadAtMs)
        assertEquals("", record.lastEtag)
    }
}
