package com.xjtu.toolbox.cache

import com.xjtu.toolbox.archive.ArchiveStoreBackend
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpgradeCachesTest {
    private class Memory(private val broken: Boolean = false) : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = Unit
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() { if (broken) error("disk") else values.clear() }
    }

    private val meta = Memory()
    private val stores = mutableMapOf(
        "schedule_cache_1" to Memory(), "schedule_cache_2" to Memory(),
        "schedule_diff_1" to Memory(), "custom_courses" to Memory(), "self_todos_1" to Memory(), "campus_card_1" to Memory(),
    )
    private val backend = object : ArchiveStoreBackend {
        override fun storeNames() = stores.keys.toList()
        override fun readStore(rawName: String) = null
    }

    private fun launch(build: String) = UpgradeCaches.sweepStores(build, backend, meta) { stores.getValue(it) }
    private fun fill() = stores.values.forEach { it.values["k"] = "v" }
    private fun kept() = stores.filterValues { it.values.isNotEmpty() }.keys

    @Test
    fun newBuildClearsEveryAccountsCacheOnceAndNothingElse() {
        fill()
        assertTrue(launch("6.7.0"))
        assertEquals(setOf("schedule_diff_1", "custom_courses", "self_todos_1", "campus_card_1"), kept())
        fill()
        assertFalse(launch("6.7.0"))
        assertEquals(stores.keys, kept())
        assertTrue(launch("6.7.1"))
    }

    @Test
    fun unwritableRecordDoesNotStopTheLaunch() {
        assertTrue(UpgradeCaches.sweep("6.7.0", null, { error("disk full") }) { true })
    }

    @Test
    fun failedClearIsRetriedOnTheNextLaunch() {
        fill()
        val healthy = stores.getValue("schedule_cache_2")
        stores["schedule_cache_2"] = Memory(broken = true)
        assertFalse(launch("6.7.0"))
        stores["schedule_cache_2"] = healthy
        assertTrue(launch("6.7.0"))
        assertTrue(healthy.values.isEmpty())
    }
}
