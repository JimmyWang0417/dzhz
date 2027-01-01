package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SportsRunPreferencesTest {
    private class FakeKeyValueStore : KeyValueStore {
        private val data = linkedMapOf<String, Any>()

        override fun getString(key: String): String? = data[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }

        override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) {
            data[key] = value
        }

        override fun getInt(key: String, default: Int): Int = data[key] as? Int ?: default
        override fun putInt(key: String, value: Int) {
            data[key] = value
        }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String): Set<String>? = data[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) {
            data[key] = value.toSet()
        }

        override fun remove(key: String) {
            data.remove(key)
        }

        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() {
            data.clear()
        }
    }

    @Test
    fun bgLocationBridgeDefaultsOffAndRoundTrips() {
        val store = FakeKeyValueStore()
        assertEquals("sports_run_preferences", SportsRunPreferences.STORE_NAME)
        assertEquals("bg_location_bridge", SportsRunPreferences.KEY_BG_LOCATION_BRIDGE)
        assertFalse(SportsRunPreferences.bgLocationBridgeEnabled(store))

        SportsRunPreferences.setBgLocationBridgeEnabled(true, store)
        assertTrue(SportsRunPreferences.bgLocationBridgeEnabled(store))

        SportsRunPreferences.setBgLocationBridgeEnabled(false, store)
        assertFalse(SportsRunPreferences.bgLocationBridgeEnabled(store))
    }
}
