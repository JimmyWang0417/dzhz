package com.xjtu.toolbox.home

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.CampusHints
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.*

class CampusHintsTest {
    @Test fun acknowledgementsStayIndependentAndUseOriginalKeys() {
        val features = keyValueStore("test_hint_features")
        val old = keyValueStore("test_hint_legacy")
        val store = keyValueStore("test_hint_settings")
        val settings = SettingsStore(store)
        val hints = CampusHints(features, old)
        val stores = listOf(features, old, store)
        stores.forEach { it.clear() }
        try {
            assertTrue(hints.showLibraryHint())
            assertTrue(hints.showRoomTip(settings, demo = false))
            assertFalse(hints.showRoomTip(settings, demo = true))
            old.putBoolean("library", true)
            assertFalse(hints.showLibraryHint())
            assertTrue(hints.showRoomTip(settings, demo = false))
            old.clear()
            old.putBoolean("rooms", true)
            assertTrue(hints.showLibraryHint())
            assertFalse(hints.showRoomTip(settings, demo = false))
            old.clear()
            hints.acknowledgeLibrary()
            assertTrue(features.getBoolean("library_hint_shown", false))
            assertTrue(hints.showRoomTip(settings, demo = false))
            settings.hasReadEmptyRoomCdnTip = true
            val restored = CampusHints(features, old)
            assertFalse(restored.showLibraryHint())
            assertFalse(restored.showRoomTip(SettingsStore(store), demo = false))
            assertTrue(old.keys().isEmpty())
        } finally {
            stores.forEach { it.clear() }
        }
    }
}
