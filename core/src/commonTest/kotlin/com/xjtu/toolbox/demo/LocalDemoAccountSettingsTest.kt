package com.xjtu.toolbox.demo

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalDemoAccountSettingsTest {
    private class MemoryStore(var failDurableWrite: Boolean = false) : KeyValueStore {
        private val strings = mutableMapOf<String, String>()
        private val bools = mutableMapOf<String, Boolean>()
        private val ints = mutableMapOf<String, Int>()
        private val sets = mutableMapOf<String, Set<String>>()

        override fun getString(key: String): String? = strings[key]
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }
        override fun putStringDurably(key: String, value: String?) {
            if (failDurableWrite) error("disk full")
            putString(key, value)
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = bools[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { bools[key] = value }
        override fun getInt(key: String, default: Int): Int = ints[key] ?: default
        override fun putInt(key: String, value: Int) { ints[key] = value }
        override fun getStringSet(key: String): Set<String>? = sets[key]
        override fun putStringSet(key: String, value: Set<String>) { sets[key] = value.toSet() }
        override fun remove(key: String) {
            strings.remove(key)
            bools.remove(key)
            ints.remove(key)
            sets.remove(key)
        }
        override fun contains(key: String): Boolean = key in strings || key in bools || key in ints || key in sets
        override fun keys(): Set<String> = strings.keys + bools.keys + ints.keys + sets.keys
        override fun clear() {
            strings.clear()
            bools.clear()
            ints.clear()
            sets.clear()
        }
    }

    @Test
    fun unlockAndDisablePersistAcrossInstances() {
        val store = MemoryStore()
        val first = LocalDemoAccountSettings(store)

        assertFalse(first.enabled)
        assertFalse(first.added)
        assertFalse(first.demo)

        assertTrue(first.unlock())
        assertTrue(first.enabled)
        assertTrue(LocalDemoAccountSettings(store).enabled)

        assertTrue(first.disable())
        assertFalse(first.enabled)
        assertFalse(LocalDemoAccountSettings(store).enabled)
    }

    @Test
    fun demoAccountLifecyclePersistsCorrectly() {
        val store = MemoryStore()
        val settings = LocalDemoAccountSettings(store)

        assertFalse(settings.select())
        assertFalse(settings.remove())
        assertTrue(settings.leave())

        assertTrue(settings.add())
        assertTrue(settings.added)
        assertFalse(settings.demo)

        assertTrue(settings.select())
        assertTrue(settings.demo)
        assertTrue(LocalDemoAccountSettings(store).demo)

        assertTrue(settings.leave())
        assertTrue(settings.added)
        assertFalse(settings.demo)

        assertTrue(settings.remove())
        assertFalse(settings.added)
        assertFalse(settings.demo)
    }

    @Test
    fun failedDurableWriteLeavesStateUnchanged() {
        val store = MemoryStore(failDurableWrite = true)
        val settings = LocalDemoAccountSettings(store)

        assertFalse(settings.unlock())
        assertFalse(settings.enabled)
        assertFalse(settings.add())
        assertFalse(settings.added)
    }
}
