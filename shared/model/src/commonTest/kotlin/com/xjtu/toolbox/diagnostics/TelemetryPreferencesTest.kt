package com.xjtu.toolbox.diagnostics

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryPreferencesTest {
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
    fun availabilityGateMatchesAndroidRule() {
        assertFalse(telemetryAvailableFor(debug = false, preview = false, endpoint = null))
        assertFalse(telemetryAvailableFor(debug = false, preview = false, endpoint = ""))
        assertFalse(telemetryAvailableFor(debug = false, preview = false, endpoint = "   "))
        assertFalse(telemetryAvailableFor(debug = true, preview = false, endpoint = "https://telemetry.example.com"))
        assertTrue(telemetryAvailableFor(debug = true, preview = true, endpoint = "https://telemetry.example.com"))
        assertTrue(telemetryAvailableFor(debug = false, preview = true, endpoint = "https://telemetry.example.com"))
        assertTrue(telemetryAvailableFor(debug = false, preview = false, endpoint = "https://telemetry.example.com"))
    }

    @Test
    fun defaultsOffAndBlocksOptInWhenUnavailable() {
        val store = MemoryStore()
        val unconfigured = TelemetryPreferences(store = store, debug = false, preview = false, endpoint = null)

        assertFalse(unconfigured.isAvailable)
        assertFalse(unconfigured.isOptedIn)
        assertFalse(unconfigured.isEnabled)
        assertFalse(unconfigured.setOptIn(true))
        assertFalse(unconfigured.isOptedIn)
        assertFalse(unconfigured.isEnabled)

        val localDebug = TelemetryPreferences(
            store = store,
            debug = true,
            preview = false,
            endpoint = "https://telemetry.example.com",
        )
        assertFalse(localDebug.isAvailable)
        assertFalse(localDebug.setOptIn(true))
        assertFalse(localDebug.isEnabled)
    }

    @Test
    fun optInPersistsWhenAvailableAndRespectsGateIfEndpointRemoved() {
        val store = MemoryStore()
        val available = TelemetryPreferences(
            store = store,
            debug = false,
            preview = false,
            endpoint = "https://telemetry.example.com",
        )

        assertTrue(available.isAvailable)
        assertFalse(available.isOptedIn)
        assertFalse(available.isEnabled)

        assertTrue(available.setOptIn(true))
        assertTrue(available.isOptedIn)
        assertTrue(available.isEnabled)

        // Removing the endpoint immediately disables effective telemetry while allowing revocation.
        val removed = TelemetryPreferences(store = store, debug = false, preview = false, endpoint = null)
        assertFalse(removed.isAvailable)
        assertTrue(removed.isOptedIn)
        assertFalse(removed.isEnabled)
        assertTrue(removed.setOptIn(false))
        assertFalse(removed.isOptedIn)
        assertFalse(available.isEnabled)
    }

    @Test
    fun durableWriteFailureDoesNotFlipOptInState() {
        val store = MemoryStore(failDurableWrite = true)
        val prefs = TelemetryPreferences(
            store = store,
            debug = false,
            preview = false,
            endpoint = "https://telemetry.example.com",
        )

        assertFalse(prefs.setOptIn(true))
        assertFalse(prefs.isOptedIn)
        assertFalse(prefs.isEnabled)
    }
}
