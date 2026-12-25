package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.ProcessSnapshotStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginQuietStoreTest {
    @Test fun independentReadersSeePublishedAndClearedDeadlines() {
        val disk = mutableMapOf<String, String>()
        val writer = PluginQuietStore(View(disk))
        val reader = PluginQuietStore(View(disk))
        assertNull(reader.read(100))
        writer.set("test.first", 150)
        writer.set("other-plugin", 200)
        assertEquals(mapOf("test.first" to "150", "other-plugin" to "200"), disk)
        assertEquals(200L, reader.read(110))
        writer.set("other-plugin", null)
        assertEquals(150L, reader.read(110))
        assertNull(reader.read(150))
        assertTrue(disk.isEmpty())
    }

    @Test fun restartRetiresOrphansEvenAfterRegistryRemoval() {
        val disk = mutableMapOf("old" to "120", "live" to "110")
        PluginQuietStore(View(disk)).retainOwners(setOf("live"))
        assertEquals(mapOf("live" to "110"), disk)
        PluginQuietStore(View(disk)).retainOwners(emptySet())
        assertTrue(disk.isEmpty())
    }

    @Test fun malformedAndExpiredEntriesAreRemovedAtRead() {
        val disk = mutableMapOf("malformed" to "bad", "expired" to "42", "current" to "80")
        val reader = PluginQuietStore(View(disk))
        assertEquals(80L, reader.read(42))
        assertEquals(mapOf("current" to "80"), disk)
    }

    @Test fun revisionWriteFailureIsVisibleToLifecycleCaller() {
        val writer = PluginQuietStore(View(mutableMapOf(), fail = true))
        assertFailsWith<IllegalStateException> { writer.set("test.first", 200) }
        assertFailsWith<IllegalStateException> { writer.set("test.first", null) }
    }

    private class View(private val disk: MutableMap<String, String>, private val fail: Boolean = false) : ProcessSnapshotStore {
        private var snapshot = emptyMap<String, String>().toMutableMap()

        override fun <T> withFreshSnapshot(block: () -> T): T {
            snapshot = disk.toMutableMap()
            val result = block()
            if (fail) error("Persistence failed")
            disk.clear()
            disk.putAll(snapshot)
            return result
        }

        override fun getString(key: String) = snapshot[key]
        override fun putString(key: String, value: String?) {
            if (value == null) remove(key) else snapshot[key] = value
        }
        override fun keys() = snapshot.keys.toSet()
        override fun remove(key: String) { snapshot.remove(key) }
        override fun clear() = snapshot.clear()
        override fun contains(key: String) = snapshot.containsKey(key)
        override fun getBoolean(key: String, default: Boolean) = error("unused")
        override fun putBoolean(key: String, value: Boolean) = error("unused")
        override fun getInt(key: String, default: Int) = error("unused")
        override fun putInt(key: String, value: Int) = error("unused")
        override fun getStringSet(key: String): Set<String>? = error("unused")
        override fun putStringSet(key: String, value: Set<String>) = error("unused")
    }
}
