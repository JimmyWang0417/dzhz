package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.WRITTEN_AT_SUFFIX
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginBlobCacheAndQuotaTest {
    private class MapPrefs : KeyValueStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = data[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) { data[key] = value.toString() }
        override fun getInt(key: String, default: Int): Int = data[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) { data[key] = value.toString() }
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) { data.remove(key) }
        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() { data.clear() }
    }

    @Test fun matrixContainsExactEightyEightCapabilitiesAliasesAndDenylist() {
        assertEquals(88, PluginCapabilityMatrix.ALL_CAPABILITY_IDS.size)
        assertEquals(88, PluginCapabilityMatrix.specs.size)
        assertEquals(14, PluginCapabilityMatrix.specs.map { it.group }.toSet().size)
        assertEquals("core.ui", PluginCapabilityMatrix.canonicalId("cap.back_handler"))
        assertEquals("cap.crypto", PluginCapabilityMatrix.canonicalId("cap.crypto"))
        assertEquals(29, PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS.size)
        assertEquals(12, PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES.size)
        assertTrue("host.payment_code" in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES)
        assertTrue("host.academic_mutation" in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES)
        assertEquals(21, PluginCapabilityMatrix.GRANULAR_SCHOOL_TOOL_CAPABILITIES.size)
        for ((capId, tools) in PluginCapabilityMatrix.GRANULAR_SCHOOL_TOOL_CAPABILITIES) {
            assertTrue(capId in PluginCapabilityMatrix.ALL_CAPABILITY_IDS, "Missing granular capability $capId")
            assertTrue(tools.isNotEmpty(), "Empty tool subset for $capId")
            assertTrue(tools.all { it in PluginCapabilityMatrix.READ_ONLY_SCHOOL_TOOLS }, "Unexpected tool in $capId: $tools")
        }
        val forbiddenRoutes = setOf(
            "payment_code", "accounts", "settings", "plugins", "plugin-detail",
            "plugin-web", "plugin-tools", "plugin", "browser", "qr_scan", "main",
        )
        for (bad in forbiddenRoutes) {
            assertFalse(bad in PluginCapabilityMatrix.SAFE_OPENABLE_ROUTE_IDS, "Route $bad must be excluded")
        }
        assertTrue(PluginCapabilityMatrix.CAP_SCREEN_GUARD !in PluginCapabilityMatrix.ALL_CAPABILITY_IDS)
        assertEquals(CapabilityAuthPolicy.RESERVED, PluginCapabilityMatrix.SCREEN_GUARD_SPEC.auth)
        PluginPlatform.entries.forEach { platform ->
            assertEquals(
                CapabilitySupport.UNSUPPORTED,
                PluginCapabilityMatrix.SCREEN_GUARD_SPEC.platforms[platform]?.status,
            )
        }
        assertTrue(PluginCapabilityMatrix.SENSITIVE_CAPABILITY_IDS.all { it in PluginCapabilityMatrix.ALL_CAPABILITY_IDS })
        val webSupported = PluginCapabilityMatrix.supportedIdsFor(PluginPlatform.WEB, hostVersion = 999)
        assertFalse("cap.cas_site" in webSupported)
        assertFalse("cap.http_wifi_bind" in webSupported)
        assertFalse("cap.campus_browser" in webSupported)
        assertFalse("cap.qr_scan_pick" in webSupported)
        assertFalse("cap.reader_page_grant" in webSupported)
        assertTrue("core.ui" in webSupported)
        assertTrue("core.campus_time" in webSupported)
        assertTrue("cap.campus_map" in webSupported)
        assertTrue("cap.pinyin_search" in webSupported)
        assertTrue("cap.archive_read" in webSupported)
    }

    @Test fun blobCacheEnforcesOwnershipIsolationAndDefensiveCopies() {
        var seq = 0
        val cache = PluginBlobCache(
            maxBytesPerPlugin = 100L,
            nowMs = { 1234L },
            idGenerator = { "blob_${++seq}" },
        )
        val raw = byteArrayOf(1, 2, 3, 4, 5)
        val stat = cache.put("plugin.alpha", raw, mimeType = "application/octet-stream", name = "data.bin")
        raw[0] = 99 // Mutating caller buffer must not mutate cache.

        assertEquals(5L, stat.size)
        assertEquals(1234L, stat.createdAtMs)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), cache.readRange("plugin.alpha", stat.blobId, 0L, 10))
        assertContentEquals(byteArrayOf(2, 3), cache.readRange("plugin.alpha", stat.blobId, 1L, 2))
        assertContentEquals(ByteArray(0), cache.readRange("plugin.alpha", stat.blobId, 10L, 2))

        // Plugin B cannot inspect, append, read, or release Plugin A's blob.
        assertNull(cache.stat("plugin.beta", stat.blobId))
        assertNull(cache.readRange("plugin.beta", stat.blobId, 0L, 5))
        assertNull(cache.append("plugin.beta", stat.blobId, byteArrayOf(6)))
        assertFalse(cache.release("plugin.beta", stat.blobId))
        assertEquals(5L, cache.usedBytes("plugin.alpha"))
        assertEquals(0L, cache.usedBytes("plugin.beta"))

        assertTrue(cache.release("plugin.alpha", stat.blobId))
        assertFalse(cache.release("plugin.alpha", stat.blobId))
        assertEquals(0L, cache.usedBytes("plugin.alpha"))
    }

    @Test fun blobCacheEvictsLruWithinOwnNamespaceOnly() {
        var seq = 0
        val cache = PluginBlobCache(
            maxBytesPerPlugin = 10L,
            nowMs = { 100L },
            idGenerator = { "b_${++seq}" },
        )
        val a1 = cache.put("plugin.alpha", ByteArray(4) { 1 })
        val a2 = cache.put("plugin.alpha", ByteArray(4) { 2 })
        val b1 = cache.put("plugin.beta", ByteArray(8) { 9 })

        // Access a1 so a2 becomes the LRU victim.
        assertNotNull(cache.readRange("plugin.alpha", a1.blobId, 0L, 1))
        val a3 = cache.put("plugin.alpha", ByteArray(4) { 3 })

        assertNotNull(cache.stat("plugin.alpha", a1.blobId))
        assertNull(cache.stat("plugin.alpha", a2.blobId))
        assertNotNull(cache.stat("plugin.alpha", a3.blobId))
        assertNotNull(cache.stat("plugin.beta", b1.blobId))
        assertEquals(8L, cache.usedBytes("plugin.alpha"))

        // Append protects target blob while evicting oldest sibling.
        val appended = cache.append("plugin.alpha", a3.blobId, ByteArray(4) { 4 })
        assertEquals(8L, appended?.size)
        assertNull(cache.stat("plugin.alpha", a1.blobId))
        assertEquals(8L, cache.usedBytes("plugin.alpha"))

        assertFailsWith<IllegalArgumentException> { cache.put("plugin.alpha", ByteArray(11)) }
        assertFailsWith<IllegalArgumentException> { cache.append("plugin.alpha", a3.blobId, ByteArray(3)) }
        assertFailsWith<IllegalArgumentException> { cache.put("../bad", ByteArray(1)) }
        assertFailsWith<IllegalArgumentException> {
            cache.readRange("plugin.alpha", a3.blobId, 0L, PluginBlobCache.MAX_RANGE_BYTES + 1)
        }
    }

    @Test fun storageQuotaStoreCountsUtf8IsolatesNamespacesAndPreservesExistingOnOverflow() {
        val backing = mutableMapOf<String, MapPrefs>()
        val factory: (String) -> KeyValueStore = { name -> backing.getOrPut(name) { MapPrefs() } }

        val alpha = PluginStorageQuotaStore("plugin.alpha", storeFactory = factory, maxTotalBytes = 20)
        val beta = PluginStorageQuotaStore("plugin.beta", storeFactory = factory, maxTotalBytes = 20)
        assertEquals("plugin_kv_s0-plugin-alpha", alpha.storeName)
        assertEquals("plugin_kv_s0-plugin-beta", beta.storeName)

        // "k1" (2) + "你好" (6 UTF-8 bytes) = 8 bytes.
        alpha.write("k1", "你好")
        assertEquals(8, alpha.usedBytes())
        assertEquals("你好", alpha.read("k1"))
        assertNull(beta.read("k1"))

        // Simulate sidecar timestamp key injected by platform backend.
        backing.getValue(alpha.storeName).data["k1$WRITTEN_AT_SUFFIX"] = "999"
        assertEquals(listOf("k1"), alpha.keys())
        assertEquals(8, alpha.usedBytes())

        // Overwrite exceeding 20 bytes must fail without corrupting existing value.
        assertFailsWith<IllegalArgumentException> { alpha.write("k1", "1234567890123456789") }
        assertEquals("你好", alpha.read("k1"))
        assertEquals(8, alpha.usedBytes())

        // Valid overwrite succeeds.
        alpha.write("k1", "123456789012345678") // 2 + 18 = 20 bytes exact.
        assertEquals(20, alpha.usedBytes())

        // Reserved suffix and empty/control keys rejected.
        assertFailsWith<IllegalArgumentException> { alpha.write("", "v") }
        assertFailsWith<IllegalArgumentException> { alpha.write("x$WRITTEN_AT_SUFFIX", "v") }
        assertFailsWith<IllegalArgumentException> { alpha.write("a\nb", "v") }

        beta.write("b", "ok")
        alpha.clear()
        assertNull(alpha.read("k1"))
        assertEquals(0, alpha.usedBytes())
        assertEquals("ok", beta.read("b"))
    }

    @Test fun webStylePrefixStoresDoNotCollideAcrossParentAndChildPluginIds() {
        val localStorage = mutableMapOf<String, String>()
        class FlatPrefixPrefs(private val name: String) : KeyValueStore {
            private val pfx = "xjtu-toolbox.$name."
            override fun getString(key: String): String? = localStorage[pfx + key]
            override fun putString(key: String, value: String?) {
                if (value == null) localStorage.remove(pfx + key) else localStorage[pfx + key] = value
            }
            override fun getBoolean(key: String, default: Boolean): Boolean = default
            override fun putBoolean(key: String, value: Boolean) = Unit
            override fun getInt(key: String, default: Int): Int = default
            override fun putInt(key: String, value: Int) = Unit
            override fun getStringSet(key: String): Set<String>? = null
            override fun putStringSet(key: String, value: Set<String>) = Unit
            override fun remove(key: String) { localStorage.remove(pfx + key) }
            override fun contains(key: String): Boolean = pfx + key in localStorage
            override fun keys(): Set<String> = localStorage.keys
                .filter { it.startsWith(pfx) }
                .map { it.removePrefix(pfx) }
                .toSet()
            override fun clear() {
                localStorage.keys.filter { it.startsWith(pfx) }.toList().forEach { localStorage.remove(it) }
            }
        }
        val factory: (String) -> KeyValueStore = { name -> FlatPrefixPrefs(name) }
        val parent = PluginStorageQuotaStore("plugin.alpha", storeFactory = factory)
        val child = PluginStorageQuotaStore("plugin.alpha.beta", storeFactory = factory)

        parent.write("beta.secret", "parent-value")
        child.write("secret", "child-value")

        assertEquals("parent-value", parent.read("beta.secret"))
        assertEquals("child-value", child.read("secret"))
        assertEquals(listOf("beta.secret"), parent.keys())
        assertEquals(listOf("secret"), child.keys())

        parent.clear()
        assertNull(parent.read("beta.secret"))
        assertEquals("child-value", child.read("secret"))
    }

    @Test fun blobCacheBoundsEntryCountAndRejectsOversizedMetadata() {
        var seq = 0
        val cache = PluginBlobCache(
            maxBytesPerPlugin = 1024L,
            maxEntriesPerPlugin = 2,
            nowMs = { 10L },
            idGenerator = { "e_${++seq}" },
        )
        val b1 = cache.put("plugin.alpha", ByteArray(0), name = "one")
        val b2 = cache.put("plugin.alpha", ByteArray(0), name = "two")
        val b3 = cache.put("plugin.alpha", ByteArray(0), name = "three")

        assertNull(cache.stat("plugin.alpha", b1.blobId))
        assertNotNull(cache.stat("plugin.alpha", b2.blobId))
        assertNotNull(cache.stat("plugin.alpha", b3.blobId))

        assertFailsWith<IllegalArgumentException> {
            cache.put("plugin.alpha", ByteArray(0), name = "n".repeat(PluginBlobCache.MAX_BLOB_NAME_BYTES + 1))
        }
        assertFailsWith<IllegalArgumentException> {
            cache.put("plugin.alpha", ByteArray(0), mimeType = "x".repeat(PluginBlobCache.MAX_MIME_TYPE_BYTES + 1))
        }
        assertFailsWith<IllegalArgumentException> {
            cache.put("plugin.alpha", ByteArray(0), name = "bad\nname")
        }
    }

    @Test fun nonTransactionalStoreRefusesDirectBulkReplacementBeforeClearingLiveData() {
        val store = MapPrefs()
        store.putString("original", "saved")
        assertFailsWith<UnsupportedOperationException> {
            store.replaceAllDurably(linkedMapOf("first" to "one", "second" to "two"))
        }
        assertEquals(mapOf("original" to "saved"), store.data)
    }

    @Test fun storageImportIsAtomicOnFailureAndSupportsShrinkingMerge() {
        val backing = mutableMapOf<String, MapPrefs>()
        var failWriteKey: String? = null
        val factory: (String) -> KeyValueStore = { name ->
            val raw = backing.getOrPut(name) { MapPrefs() }
            object : KeyValueStore by raw {
                override fun putStringDurably(key: String, value: String?) {
                    if (key == failWriteKey) error("disk_full")
                    raw.putString(key, value)
                }
            }
        }
        val store = PluginStorageQuotaStore("plugin.alpha", storeFactory = factory, maxTotalBytes = 10)
        store.write("a", "1234567") // 8 bytes

        // Mid-import failure must preserve original snapshot untouched.
        failWriteKey = "k2"
        assertFailsWith<IllegalStateException> {
            store.importEntries(linkedMapOf("k1" to "x", "k2" to "y"), replace = true)
        }
        assertEquals("x", backing.getValue(PluginStorageQuotaStore.slotStoreNameFor("plugin.alpha", 1)).getString("k1"))
        assertEquals("1234567", store.read("a"))
        assertNull(store.read("k1"))
        assertEquals(listOf("a"), store.keys())

        // Shrinking key "a" while adding "b" fits final quota even though growing "b" first would overflow.
        failWriteKey = null
        store.importEntries(linkedMapOf("b" to "1234", "a" to "1"), replace = false)
        assertEquals("1", store.read("a"))
        assertEquals("1234", store.read("b"))
        assertNull(store.read("k1"))
        assertEquals(7, store.usedBytes())
    }

    @Test fun importStagesAndClearsEachSlotInOneBulkDurableCommitInOrder() {
        val memory = mutableMapOf<String, MutableMap<String, String>>()
        val disk = mutableMapOf<String, MutableMap<String, String>>()
        val ops = mutableListOf<String>()
        val clearCalls = mutableListOf<String>()

        fun makeBulkStore(name: String): KeyValueStore {
            val mem = memory.getOrPut(name) { mutableMapOf() }
            val persisted = disk.getOrPut(name) { mutableMapOf() }
            return object : KeyValueStore {
                override fun getString(key: String): String? = mem[key]
                override fun putString(key: String, value: String?) {
                    if (value == null) mem.remove(key) else mem[key] = value
                }
                override fun putStringDurably(key: String, value: String?) {
                    ops += "put:$name:$key"
                    if (value == null) mem.remove(key) else mem[key] = value
                    if (name == PluginStorageQuotaStore.metaStoreNameFor("plugin.alpha") && key == "slot") {
                        val targetSlot = PluginStorageQuotaStore.slotStoreNameFor("plugin.alpha", if (value == "1") 1 else 0)
                        val oldSlot = PluginStorageQuotaStore.slotStoreNameFor("plugin.alpha", if (value == "1") 0 else 1)
                        // Active slot must stay intact until pointer switch completes.
                        assertTrue(!disk[oldSlot].isNullOrEmpty(), "Old active slot $oldSlot was cleared before pointer switch")
                        assertTrue(oldSlot != targetSlot)
                    }
                    persisted.clear()
                    persisted.putAll(mem)
                }
                override fun replaceAllDurably(entries: Map<String, String>) {
                    ops += "replace:$name:${entries.size}"
                    mem.clear()
                    mem.putAll(entries)
                    persisted.clear()
                    persisted.putAll(entries)
                }
                override fun getBoolean(key: String, default: Boolean): Boolean = default
                override fun putBoolean(key: String, value: Boolean) = Unit
                override fun getInt(key: String, default: Int): Int = default
                override fun putInt(key: String, value: Int) = Unit
                override fun getStringSet(key: String): Set<String>? = null
                override fun putStringSet(key: String, value: Set<String>) = Unit
                override fun remove(key: String) { mem.remove(key) }
                override fun contains(key: String): Boolean = key in mem
                override fun keys(): Set<String> = mem.keys.toSet()
                override fun clear() {
                    clearCalls += name
                    mem.clear()
                }
            }
        }

        val store = PluginStorageQuotaStore("plugin.alpha", storeFactory = ::makeBulkStore, maxTotalBytes = 1024)
        val slot0Name = PluginStorageQuotaStore.slotStoreNameFor("plugin.alpha", 0)
        val slot1Name = PluginStorageQuotaStore.slotStoreNameFor("plugin.alpha", 1)
        val metaName = PluginStorageQuotaStore.metaStoreNameFor("plugin.alpha")

        // Seed slot 0 with data and slot 1 with an unflushed async clear() (stale disk entry).
        store.write("a", "v0")
        assertEquals(mapOf("a" to "v0"), disk[slot0Name]?.toMap())
        disk.getOrPut(slot1Name) { mutableMapOf() }["stale"] = "old"
        memory.getOrPut(slot1Name) { mutableMapOf() }.clear()

        // Multi-key import: 1 bulk stage on slot 1, 1 pointer switch, 1 bulk clear on slot 0.
        ops.clear()
        val batch = linkedMapOf("k1" to "1", "k2" to "2", "k3" to "3")
        store.importEntries(batch, replace = true)
        assertEquals(
            listOf(
                "replace:$slot1Name:3",
                "put:$metaName:slot",
                "replace:$slot0Name:0",
            ),
            ops,
        )
        assertTrue(clearCalls.isEmpty())
        assertEquals(batch, disk[slot1Name]?.toMap())
        assertTrue(disk[slot0Name].isNullOrEmpty())

        // Empty import: 1 bulk empty stage on slot 0, 1 pointer switch, 1 bulk clear on slot 1.
        disk.getOrPut(slot0Name) { mutableMapOf() }["stale2"] = "old2"
        memory.getOrPut(slot0Name) { mutableMapOf() }.clear()
        ops.clear()
        store.importEntries(emptyMap(), replace = true)
        assertEquals(
            listOf(
                "replace:$slot0Name:0",
                "put:$metaName:slot",
                "replace:$slot1Name:0",
            ),
            ops,
        )
        assertTrue(clearCalls.isEmpty())
        assertTrue(disk[slot0Name].isNullOrEmpty())
        assertTrue(disk[slot1Name].isNullOrEmpty())
        assertTrue(store.keys().isEmpty())
        assertEquals(0, store.usedBytes())
    }

    @Test fun shardAndMetaTablesNeverCollideAcrossDistinctPluginIds() {
        val backing = mutableMapOf<String, MapPrefs>()
        val factory: (String) -> KeyValueStore = { name -> backing.getOrPut(name) { MapPrefs() } }

        // Hyphenated IDs remain rejected by PLUGIN_ID_PATTERN.
        for (invalidId in listOf("plugin.alpha-s1", "plugin.alpha-meta")) {
            assertFailsWith<IllegalArgumentException>("Expected invalid pluginId: $invalidId") {
                PluginStorageQuotaStore(invalidId, storeFactory = factory)
            }
        }

        val ids = listOf(
            "plugin.alpha",
            "plugin.alpha.s1",
            "plugin.alpha.meta",
            "plugin.alpha_s1",
            "plugin.alpha_meta",
            "plugin..s1",
            "plugin..meta",
            "s0.plugin",
            "s1.plugin",
            "m.plugin",
        )
        val allNames = mutableSetOf<String>()
        for (id in ids) {
            val s0 = PluginStorageQuotaStore.slotStoreNameFor(id, 0)
            val s1 = PluginStorageQuotaStore.slotStoreNameFor(id, 1)
            val meta = PluginStorageQuotaStore.metaStoreNameFor(id)
            assertEquals(PluginStorageQuotaStore.storeNameFor(id), s0)
            assertTrue(s0.startsWith(PluginStorageQuotaStore.STORE_PREFIX))
            assertTrue(s1.startsWith(PluginStorageQuotaStore.STORE_PREFIX))
            assertTrue(meta.startsWith(PluginStorageQuotaStore.STORE_PREFIX))
            assertTrue(allNames.add(s0), "Collision on slot0 for $id: $s0")
            assertTrue(allNames.add(s1), "Collision on slot1 for $id: $s1")
            assertTrue(allNames.add(meta), "Collision on meta for $id: $meta")
        }

        val stores = ids.associateWith { PluginStorageQuotaStore(it, storeFactory = factory, maxTotalBytes = 128) }
        // Promote plugin.alpha onto slot 1 so both slot1 and metaStore actively hold state.
        stores.getValue("plugin.alpha").importEntries(mapOf("a" to "alpha-v2"), replace = true)
        for (id in ids) {
            if (id != "plugin.alpha") {
                stores.getValue(id).write("a", "val-$id")
            }
        }
        // Verify full isolation across read, quota accounting, and keys.
        assertEquals("alpha-v2", stores.getValue("plugin.alpha").read("a"))
        for (id in ids) {
            if (id != "plugin.alpha") {
                assertEquals("val-$id", stores.getValue(id).read("a"))
                assertEquals("a".length + "val-$id".length, stores.getValue(id).usedBytes())
            }
        }
        // Clearing plugin.alpha (both slots + meta) must not affect plugin.alpha.s1 / .meta / others.
        stores.getValue("plugin.alpha").clear()
        assertNull(stores.getValue("plugin.alpha").read("a"))
        assertEquals(0, stores.getValue("plugin.alpha").usedBytes())
        for (id in ids) {
            if (id != "plugin.alpha") {
                assertEquals("val-$id", stores.getValue(id).read("a"))
                assertEquals(listOf("a"), stores.getValue(id).keys())
            }
        }
    }
}
