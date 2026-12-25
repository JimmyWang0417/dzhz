package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.platform.newJvmFileKeyValueStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SystemCalendarPreferencesTest {

    @Test
    fun preservesExistingKeysAndRefreshesAfterWriting() {
        val root = Files.createTempDirectory("xjtu-calendar-preferences").toFile()
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = root
        try {
            val store = newJvmFileKeyValueStore("system_calendar")
            val defaults = SystemCalendarPreferences(store)
            assertFalse(defaults.enabled)
            assertFalse(defaults.showInWidget)
            assertFalse(defaults.shareWithAgent)
            assertTrue(defaults.hiddenCalendars.isEmpty())

            store.putBoolean("enabled", true)
            store.putBoolean("show_in_widget", true)
            store.putBoolean("share_with_agent", true)
            store.putStringSet("hidden_calendars", setOf("12", "34"))

            val hiddenAtRefresh = mutableListOf<Set<String>>()
            val preferences = SystemCalendarPreferences(store) {
                hiddenAtRefresh += newJvmFileKeyValueStore("system_calendar")
                    .getStringSet("hidden_calendars").orEmpty()
            }
            assertTrue(preferences.enabled)
            assertTrue(preferences.showInWidget)
            assertTrue(preferences.shareWithAgent)
            assertEquals(setOf("12", "34"), preferences.hiddenCalendars)
            preferences.hiddenCalendars = setOf("34")
            preferences.enabled = false
            preferences.showInWidget = false
            preferences.shareWithAgent = false

            val reloaded = newJvmFileKeyValueStore("system_calendar")
            assertFalse(reloaded.getBoolean("enabled", true))
            assertFalse(reloaded.getBoolean("show_in_widget", true))
            assertFalse(reloaded.getBoolean("share_with_agent", true))
            assertEquals(List(4) { setOf("34") }, hiddenAtRefresh)
        } finally {
            keyValueStoreRootOverride = previousRoot
            root.deleteRecursively()
        }
    }
}
