package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.HeroAppearance
import kotlin.test.*

class HeroPaletteImportTest {
    private fun archive(vararg colors: Pair<String, StoreValue>) = StoreArchive.export(
        emptyList(), "android", "test", listOf(StoreSnapshot("app_settings", mapOf(
            "hero_background" to StoreValue.S("custom"),
            "hero_image_data" to StoreValue.S("private"),
            "hero_palette" to StoreValue.S("custom"),
            *colors,
        ))), emptyList(),
    )

    private fun withStore(block: (ProcessSnapshotStore) -> Unit) {
        val kv = keyValueStore("test_hero_palette_${System.nanoTime()}")
        val store = object : ProcessSnapshotStore, KeyValueStore by kv {
            override fun <T> withFreshSnapshot(block: () -> T) = block()
        }
        try { block(store) } finally { kv.clear() }
    }

    @Test fun restoresAndroidPaletteAndLegacyFallbackWithoutImage() = withStore { store ->
        val input = archive("hero_color_hex" to StoreValue.S("abc"), "hero_color_hex_dark" to StoreValue.S("#123456"))
        val plan = AppearanceImport.preview(input, store)
        assertEquals(3, plan.count)
        assertTrue(plan.labels.contains("头卡配色 · 自选色"))
        assertFalse(plan.labels.any { "private" in it })
        assertTrue(store.keys().isEmpty())
        plan.applyTo(store)
        assertEquals(setOf("hero_palette", "hero_color_hex", "hero_color_hex_dark"), store.keys())
        val settings = SettingsStore(store)
        val light = HeroAppearance.read(settings, dark = false)
        assertEquals("custom", light.palette)
        assertEquals("#AABBCC", light.colorHex)
        assertEquals("#123456", HeroAppearance.read(settings, dark = true).colorHex)
        assertEquals(0, AppearanceImport.preview(input, store).count)
    }

    @Test fun neverActivatesAnIncompleteOrMixedPalette() = withStore { store ->
        val light = "hero_color_hex_light" to StoreValue.S("#abc")
        assertEquals(0, AppearanceImport.preview(archive(), store).count)
        val malformed = archive(light, "hero_color_hex_dark" to StoreValue.I(42))
        assertEquals(listOf("头卡浅色底色 · #AABBCC"), AppearanceImport.preview(malformed, store).labels)
        val input = archive(light)
        val plan = AppearanceImport.preview(input, store)
        assertEquals(2, plan.count)
        store.putString("hero_color_hex_dark", "#112233")
        assertFails { plan.applyTo(store) }
        assertEquals(setOf("hero_color_hex_dark"), store.keys())
        AppearanceImport.preview(input, store).applyTo(store)
        assertFalse(store.contains("hero_palette"))
        assertEquals("#112233", store.getString("hero_color_hex_dark"))
    }
}
