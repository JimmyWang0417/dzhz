package com.xjtu.toolbox.campusmap

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class InMemoryKeyValueStore(private val failWrites: Boolean = false) : KeyValueStore {
    private val map = LinkedHashMap<String, Any?>()
    override fun getString(key: String): String? = map[key] as? String
    override fun putString(key: String, value: String?) {
        if (failWrites) error("disk full")
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) {
        if (failWrites) error("disk full")
        map[key] = value
    }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) {
        if (failWrites) error("disk full")
        map[key] = value
    }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = map[key] as? Set<String>
    override fun putStringSet(key: String, value: Set<String>) {
        if (failWrites) error("disk full")
        map[key] = value
    }
    override fun remove(key: String) { map.remove(key) }
    override fun contains(key: String): Boolean = key in map
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
}

class CampusMapUnderlayPrefsTest {

    @Test
    fun `first entry keeps underlay off and requests one-time confirmation`() {
        val prefs = InMemoryKeyValueStore()
        val state = CampusMapUnderlayPrefs.read(prefs)
        assertFalse(state.showUnderlay)
        assertTrue(state.shouldPrompt)
    }

    @Test
    fun `confirming ON persists enabled choice and disables future prompts`() {
        val prefs = InMemoryKeyValueStore()
        val saved = CampusMapUnderlayPrefs.saveChoice(prefs, enabled = true)
        assertEquals(UnderlayPrefState(showUnderlay = true, shouldPrompt = false), saved)
        assertTrue(prefs.getBoolean(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY, false))
        assertTrue(prefs.getBoolean(CampusMapUnderlayPrefs.UNDERLAY_PROMPTED_KEY, false))

        val reopened = CampusMapUnderlayPrefs.read(prefs)
        assertEquals(UnderlayPrefState(showUnderlay = true, shouldPrompt = false), reopened)
    }

    @Test
    fun `declining or dismissing keeps underlay off and never prompts again`() {
        val prefs = InMemoryKeyValueStore()
        val saved = CampusMapUnderlayPrefs.saveChoice(prefs, enabled = false)
        assertEquals(UnderlayPrefState(showUnderlay = false, shouldPrompt = false), saved)
        assertTrue(prefs.contains(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY))
        assertFalse(prefs.getBoolean(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY, true))
        assertTrue(prefs.getBoolean(CampusMapUnderlayPrefs.UNDERLAY_PROMPTED_KEY, false))

        val reopened = CampusMapUnderlayPrefs.read(prefs)
        assertEquals(UnderlayPrefState(showUnderlay = false, shouldPrompt = false), reopened)
    }

    @Test
    fun `existing persisted preference skips prompt and respects saved value`() {
        val prefsOn = InMemoryKeyValueStore().apply {
            putBoolean(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY, true)
        }
        assertEquals(UnderlayPrefState(showUnderlay = true, shouldPrompt = false), CampusMapUnderlayPrefs.read(prefsOn))

        val prefsOff = InMemoryKeyValueStore().apply {
            putBoolean(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY, false)
        }
        assertEquals(UnderlayPrefState(showUnderlay = false, shouldPrompt = false), CampusMapUnderlayPrefs.read(prefsOff))
    }

    @Test
    fun `write failure applies session choice and surfaces saveFailed without persisting`() {
        val prefs = InMemoryKeyValueStore(failWrites = true)

        val enabled = CampusMapUnderlayPrefs.saveChoice(prefs, enabled = true)
        assertEquals(UnderlayPrefState(showUnderlay = true, shouldPrompt = false, saveFailed = true), enabled)
        assertFalse(prefs.contains(CampusMapUnderlayPrefs.UNDERLAY_PREF_KEY))
        assertFalse(prefs.contains(CampusMapUnderlayPrefs.UNDERLAY_PROMPTED_KEY))
        assertTrue(CampusMapUnderlayPrefs.read(prefs).shouldPrompt)

        val offline = CampusMapUnderlayPrefs.saveChoice(prefs, enabled = false)
        assertEquals(UnderlayPrefState(showUnderlay = false, shouldPrompt = false, saveFailed = true), offline)
        assertTrue(CampusMapUnderlayPrefs.read(prefs).shouldPrompt)
    }
}
