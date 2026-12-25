package com.xjtu.toolbox.server

import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.platform.KeyValueStore
import java.net.InetAddress
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ServeWebDavDestinationGuardTest {

    private class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String): Set<String>? = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
        override fun contains(key: String): Boolean = key in map
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private fun ip(s: String) = InetAddress.getByName(s) // 仅字面量，不触发 DNS

    private fun resolverOf(map: Map<String, List<String>>): (String) -> List<InetAddress> =
        { h -> map[h]?.map(::ip) ?: throw java.net.UnknownHostException(h) }

    private val publicResolver = resolverOf(mapOf("dav.example.com" to listOf("93.184.216.34")))

    @Test
    fun `blocks loopback link-local metadata private and ULA literals`() {
        val g = ServeWebDavDestinationGuard(allowPrivate = { false }, resolve = { listOf(ip(it)) })
        listOf(
            "https://127.0.0.1/dav", "https://[::1]/dav", "https://169.254.169.254/latest",
            "https://10.0.0.5/dav", "https://172.16.3.4/dav", "https://192.168.1.2/dav",
            "https://100.64.0.1/dav", "https://0.0.0.0/dav", "https://[fd00::1]/dav", "https://[fe80::1]/dav",
            "https://[::ffff:127.0.0.1]/dav",
        ).forEach { url ->
            val e = assertFailsWith<IllegalArgumentException>(url) { g.check(url).getOrThrow() }
            assertTrue(e.message!!.contains("DZHZ_SERVE_ALLOW_PRIVATE_WEBDAV"), url)
        }
    }

    @Test
    fun `allows public host and rejects when any resolved address is private`() {
        assertTrue(ServeWebDavDestinationGuard({ false }, publicResolver).check("https://dav.example.com/dav").isSuccess)
        val mixed = resolverOf(mapOf("evil.example" to listOf("93.184.216.34", "127.0.0.1"), "localhost" to listOf("127.0.0.1")))
        val g = ServeWebDavDestinationGuard({ false }, mixed)
        assertTrue(g.check("https://evil.example/dav").isFailure)
        assertTrue(g.check("https://localhost:8443/dav").isFailure)
    }

    @Test
    fun `fails closed when host cannot be resolved or url invalid`() {
        val g = ServeWebDavDestinationGuard({ false }, publicResolver)
        assertTrue(g.check("https://nx.example/dav").isFailure)
        assertTrue(g.check("not a url").isFailure)
    }

    @Test
    fun `operator opt-in allows private destinations`() {
        val g = ServeWebDavDestinationGuard({ true }, resolverOf(emptyMap()))
        assertTrue(g.check("https://192.168.1.2/dav").isSuccess)
        assertTrue(g.check("https://127.0.0.1/dav").isSuccess)
    }

    private fun host(guard: ServeWebDavDestinationGuard, config: MemoryStore = MemoryStore()): Pair<DefaultServeSyncHost, WebDavSyncStore> {
        val syncStore = WebDavSyncStore(config, MemoryStore())
        val dir = Files.createTempDirectory("serve-guard").toFile().apply { deleteOnExit() }
        return DefaultServeSyncHost(dir, config, syncStore, destinationGuard = guard) to syncStore
    }

    @Test
    fun `saveConfig rejects private destination before writing anything`() {
        val (h, store) = host(ServeWebDavDestinationGuard({ false }) { host -> listOf(ip(host)) })
        assertFailsWith<IllegalArgumentException> {
            h.saveConfig("https://169.254.169.254/dav", null, "u", "p", false, null)
        }
        assertEquals("", store.load().serverUrl)
    }

    @Test
    fun `testConnection and runSync refuse a stored private destination`() = runBlocking {
        val config = MemoryStore()
        // 先在放行模式下存入（模拟升级前遗留配置），再切回默认严格模式。
        var allow = true
        val (h, _) = host(ServeWebDavDestinationGuard({ allow }) { host -> listOf(ip(host)) }, config)
        h.saveConfig("https://127.0.0.1:8443/dav", null, "u", "p", false, null)
        allow = false

        assertTrue(h.testConnection().exceptionOrNull() is IllegalArgumentException)
        assertTrue(h.listRemoteProfiles().isFailure)
        assertTrue(h.undoLastAutoSync().isFailure)
        val out = h.runSync(SyncTrigger.MANUAL_SYNC, false)
        assertTrue(out is SyncOutcome.Skipped, "got $out")
        Unit
    }
}
