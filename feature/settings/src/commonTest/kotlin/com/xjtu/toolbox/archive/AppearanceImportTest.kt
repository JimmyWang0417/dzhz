package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.HomeLayoutStore
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.*

class AppearanceImportTest {
    private val path = ArchivePaths.storePath("app_settings", "")
    private fun archive() = StoreArchive.export(
        accounts = emptyList(), createdBy = "android", appVersion = "test",
        stores = listOf(StoreSnapshot("app_settings", linkedMapOf(
            "dark_mode" to StoreValue.S("dark"),
            "nav_bar_style" to StoreValue.S("classic"),
            "dynamic_color" to StoreValue.B(true),
            "seamless_transition" to StoreValue.B(false),
            "reduced_effects" to StoreValue.B(true),
            "network_mode" to StoreValue.S("ignored"),
            "private" to StoreValue.S("ignored"),
        ))), files = listOf(ArchiveFile("", "schedule/other.json", "{}")),
    )

    @Test fun portableProjectionCanOnlyFillMissingSafeAppearancePreferences() {
        val local = Store().apply {
            putString("hero_palette", "custom")
            putString("hero_color_hex_light", "#abc")
            putBoolean("custom_color_enabled", true)
            putString("custom_color_hex_dark", "#123")
            putString("network_mode", "secret")
            putString("hero_image", "secret")
            putString("dark_mode", "dark")
        }
        val projection = requireNotNull(AppearanceImport.portable(local))
        assertFalse("secret" in projection)
        val entries = portable() + (AppearanceImport.optionalPath to projection)
        val target = Store().apply { putString("dark_mode", "light") }
        val plan = AppearanceImport.preview(entries, target)
        assertEquals(4, plan.count)
        plan.applyTo(target)
        assertEquals("light", target.getString("dark_mode"))
        assertEquals("#AABBCC", target.getString("hero_color_hex_light"))
        assertEquals("custom", target.getString("hero_palette"))
        assertEquals("#112233", target.getString("custom_color_hex_dark"))
        assertTrue(target.getBoolean("custom_color_enabled", false))
        assertEquals(0, AppearanceImport.preview(entries, target).count)
        assertFails { AppearanceImport.preview(archive() + (AppearanceImport.optionalPath to projection), Store()) }
        assertFails { AppearanceImport.preview(portable() + (AppearanceImport.optionalPath to "{}"), Store()) }
        val unsafe = preferences("network_mode" to StoreValue.S("bad"), "eula_accepted_version" to StoreValue.I(7))
        assertEquals(0, AppearanceImport.preview(portable() + (AppearanceImport.optionalPath to unsafe.getValue(path)), Store()).count)
    }

    @Test fun activeCustomColorsUseSharedNormalizationAndLegacyFallback() {
        val input = preferences(
            "custom_color_enabled" to StoreValue.B(true),
            "custom_color_hex" to StoreValue.S("#abc"),
            "custom_color_hex_dark" to StoreValue.S("345678"),
            "dynamic_color" to StoreValue.B(false),
            "color_from_home_wallpaper" to StoreValue.B(false),
        )
        val store = Store()
        val pending = AppearanceImport.preview(input, store)
        assertTrue(store.keys().isEmpty())
        assertEquals(3, pending.count)
        assertTrue(pending.labels.any { "#AABBCC" in it })
        pending.applyTo(store)
        val settings = SettingsStore(store)
        assertEquals("#AABBCC", settings.themeSeedHex(false))
        assertEquals("#345678", settings.themeSeedHex(true))
        assertEquals(0, AppearanceImport.preview(input, store).count)
    }

    @Test fun customThemeNeverMixesCompetingSourcesOrLateEdits() {
        val enabled = "custom_color_enabled" to StoreValue.B(true)
        val color = "custom_color_hex_light" to StoreValue.S("abc")
        for (other in listOf(
            "dynamic_color" to StoreValue.B(true), "color_from_home_wallpaper" to StoreValue.B(true),
            "custom_color_hex_dark" to StoreValue.S("xyz"), "custom_color_hex" to StoreValue.I(123),
        )) assertEquals(0, AppearanceImport.preview(preferences(enabled, color, other), Store()).count)
        val input = preferences(enabled, color)
        for (key in listOf("custom_color_enabled", "dynamic_color", "color_from_home_wallpaper", "custom_color_hex_dark")) {
            val store = Store()
            val pending = AppearanceImport.preview(input, store)
            if (key.endsWith("dark")) store.putString(key, "#334455") else store.putBoolean(key, false)
            assertFails { pending.applyTo(store) }
            assertEquals(setOf(key), store.keys())
            assertEquals(0, AppearanceImport.preview(input, store).count)
        }
    }

    @Test fun exportPreviewContainsOnlyTheOriginalFiveSettings() {
        val keys = mapOf("dark_mode" to "dark", "nav_bar_style" to "classic", "dynamic_color" to "true",
            "seamless_transition" to "true", "reduced_effects" to "false")
        assertEquals(keys.keys, AppearanceImport.project(keys + ("unrelated" to "ignored"))!!.keys.keys)
        assertNull(AppearanceImport.project(mapOf("unrelated" to "ignored", "dark_mode" to "unknown",
            "dynamic_color" to "not-a-bool")))
    }

    @Test fun mergeRequiresConfirmationAndNeverUpdatesExistingValues() {
        val store = Store()
        store.putBoolean("dynamic_color", false)
        val preview = AppearanceImport.preview(archive(), store)
        assertEquals(3, preview.count)
        assertEquals(setOf("dynamic_color"), store.keys())
        assertFalse(preview.labels.any { "ignored" in it })
        preview.applyTo(store)
        assertEquals(4, store.keys().size)
        assertFalse(store.getBoolean("dynamic_color", true))
        assertEquals("dark", store.getString("dark_mode"))
        assertFalse(store.contains("network_mode"))
        assertEquals(0, AppearanceImport.preview(archive(), store).count)
    }

    @Test fun competingEditAbortsWholePreview() {
        val store = Store()
        val preview = AppearanceImport.preview(archive(), store)
        store.putString("nav_bar_style", "floating")
        assertFails { preview.applyTo(store) }
        assertEquals(mapOf<String, Any>("nav_bar_style" to "floating"), store.values.toMap())
    }

    @Test fun invalidValuesNeverTurnIntoFalseOrUnrecognizedStyle() {
        val input = archive().toMutableMap()
        input[path] = input.getValue(path).replace("\"dark\"", "\"unexpected\"")
            .replace("\"v\":true", "\"v\":\"oops\"")
        val store = Store()
        AppearanceImport.preview(input, store).applyTo(store)
        assertEquals(setOf("nav_bar_style"), store.keys())
    }

    @Test fun noSettingsInBackupIsDifferentFromTruncation() {
        val store = Store()
        val empty = StoreArchive.export(emptyList(), "android", "test", emptyList(), emptyList())
        assertEquals(0, AppearanceImport.preview(empty, store).count)
        assertFails { AppearanceImport.preview(archive() - path, store) }
    }

    @Test fun unsupportedColorSourceAndSystemTransitionDoNotChangePreferences() {
        for (other in listOf("custom_color_enabled", "color_from_home_wallpaper")) {
            val store = Store()
            val input = StoreArchive.export(emptyList(), "android", "test", listOf(StoreSnapshot(
                "app_settings", mapOf(other to StoreValue.B(true), "dynamic_color" to StoreValue.B(true),
                    "seamless_transition" to StoreValue.B(true)),
            )), emptyList())
            assertEquals(0, AppearanceImport.preview(input, store).count)
            val pending = AppearanceImport.preview(archive(), store)
            store.putBoolean(other, true)
            assertFails { pending.applyTo(store) }
            assertEquals(setOf(other), store.keys())
        }
    }

    @Test fun wrongManifestOrMismatchedNamespaceFailsWithoutWriting() {
        val input = archive()
        val store = Store()
        assertFails { AppearanceImport.preview(input - "manifest.json", store) }
        for (raw in listOf(
            input.getValue(path).replace("\"app_settings\"", "\"other\""),
            input.getValue(path).replace("\"suffix\":\"\"", "\"suffix\":\"_someone\""),
            input.getValue(path).replace("\"version\":1", "\"version\":2"),
        )) assertFails { AppearanceImport.preview(input + (path to raw), store) }
        assertTrue(store.keys().isEmpty())
    }

    private fun navigation(
        store: Store, bar: String, start: String, rules: BottomBarRules = BottomBarRules(),
    ): AppearanceImport {
        val entries = StoreArchive.export(emptyList(), "android", "test", listOf(StoreSnapshot(
            "app_settings", mapOf("bottom_bar_tabs" to StoreValue.S(bar), "default_tab" to StoreValue.S(start)),
        )), emptyList())
        return AppearanceImport.preview(entries, store, AccountType.UNDERGRADUATE, rules)
    }

    @Test fun confirmReorderedTabsAndCanonicalStartupChoiceTogether() {
        val store = Store()
        val plan = navigation(store, "zyxf,schedule", "services")
        assertEquals(2, plan.count)
        assertEquals(2, plan.labels.size)
        assertTrue(store.keys().isEmpty())
        plan.applyTo(store)
        assertEquals("zyxf,schedule", SettingsStore(store).bottomBar)
        assertEquals(SettingsStore.TAB_TOOLS, SettingsStore(store).defaultTab)
        assertEquals(0, navigation(store, "schedule", "home").count)
    }

    @Test fun unsupportedOrDuplicateRoutesNeverTurnIntoDefaults() {
        for (bar in listOf("agent", "payment_code", "schedule,schedule", "bad", "schedule,unknown", "schedule,")) {
            assertEquals(0, navigation(Store(), bar, "unknown").count)
        }
        val limited = BottomBarRules(openableRouteIds = setOf("schedule"))
        assertEquals(0, navigation(Store(), "zyxf", "unknown", limited).count)
        assertEquals(0, navigation(Store(), "zyxf", "services", limited).count)
        assertEquals(0, navigation(Store(), "schedule,zyxf", "unknown", BottomBarRules(emptySet())).count)
    }

    @Test fun existingStartupAndLocalBarAreRespected() {
        val store = Store()
        store.putString("default_tab", "COURSES")
        assertEquals(0, navigation(store, "zyxf", "home").count)
        store.clear()
        store.putString("bottom_bar_tabs", "schedule")
        assertEquals(0, navigation(store, "zyxf", "services").count)
        val plan = navigation(store, "zyxf", "profile")
        assertEquals(1, plan.count)
        store.putString("bottom_bar_tabs", "zyxf")
        assertFails { plan.applyTo(store) }
        assertFalse(store.contains("default_tab"))
    }

    @Test fun accountChangeInvalidatesPreviewBeforeFirstWrite() {
        val store = Store()
        val plan = navigation(store, "schedule", "schedule")
        assertEquals(2, plan.count)
        assertFails { plan.applyTo(store) { false } }
        assertTrue(store.keys().isEmpty())
    }

    @Test fun cancelledBeforeCommitRollsBackNavigation() {
        val store = Store()
        val plan = navigation(store, "schedule", "schedule")
        var checks = 0
        assertFails { plan.applyTo(store) { ++checks == 1 } }
        assertEquals(2, checks)
        assertTrue(store.keys().isEmpty())
    }

    private fun preferences(vararg values: Pair<String, StoreValue>) = StoreArchive.export(
        emptyList(), "android", "test", listOf(StoreSnapshot("app_settings", mapOf(*values))), emptyList(),
    )

    @Test fun displayFlagsAndHeroChoicesRoundTripThroughTheSharedSettingsReader() {
        val input = preferences(
            "hero_seed" to StoreValue.I(9999),
            "hero_color_hex_light" to StoreValue.S("#acf"),
            "hero_color_hex_dark" to StoreValue.S("#334455"),
            "schedule_attendance_badge" to StoreValue.B(false),
            "show_channel_banner" to StoreValue.B(false),
            "hero_image_data" to StoreValue.S("private"),
            "network_mode" to StoreValue.S("vpn"),
            "eula_accepted" to StoreValue.B(true),
        )
        val store = Store()
        assertEquals(4, AppearanceImport.preview(input, store).count)
        val plan = AppearanceImport.preview(input, store, hasChannelBanner = true)
        assertEquals(5, plan.count)
        assertTrue(store.keys().isEmpty())
        assertTrue(plan.labels.any { "#AACCFF" in it })
        assertFalse(plan.labels.any { "private" in it })
        plan.applyTo(store)
        val settings = SettingsStore(store)
        assertEquals(9999, settings.heroSeed)
        assertEquals("#AACCFF", settings.heroColorHex(false))
        assertEquals("#334455", settings.heroColorHex(true))
        assertFalse(settings.scheduleAttendanceBadge)
        assertFalse(settings.showChannelBanner)
        assertEquals(5, store.keys().size)
        assertEquals(0, AppearanceImport.preview(input, store, hasChannelBanner = true).count)
    }

    @Test fun colorFallbackAndCompetingChangesPreserveTheLocalTheme() {
        val input = preferences(
            "hero_color_hex_light" to StoreValue.S("#112233"),
            "hero_seed" to StoreValue.I(-1),
        )
        val store = Store()
        val plan = AppearanceImport.preview(input, store)
        store.putString("hero_color_hex", "#ABCDEF")
        assertFails { plan.applyTo(store) }
        assertFalse(store.contains("hero_seed"))
        val retry = AppearanceImport.preview(input, store)
        assertEquals(listOf("头卡形状 · 每天变化"), retry.labels)
        retry.applyTo(store)
        assertEquals("#ABCDEF", SettingsStore(store).heroColorHex(false))
        val legacy = preferences("hero_color_hex" to StoreValue.S("#123456"))
        val cleared = Store().apply { putString("hero_color_hex_dark", "") }
        assertEquals(0, AppearanceImport.preview(legacy, cleared).count)
        val first = Store()
        AppearanceImport.preview(legacy, first).applyTo(first)
        assertEquals("#123456", SettingsStore(first).heroColorHex(true))
    }

    @Test fun invalidSeedAndColorValuesNeverBecomeDefaultsOrPreviewText() {
        for (seed in listOf(StoreValue.I(-2), StoreValue.I(10000), StoreValue.S("1"), StoreValue.L(5L))) {
            val input = preferences(
                "hero_seed" to seed,
                "hero_color_hex" to StoreValue.S("private"),
                "hero_color_hex_light" to StoreValue.S("#ABC\n"),
                "hero_color_hex_dark" to StoreValue.I(123456),
                "schedule_attendance_badge" to StoreValue.S("true"),
            )
            assertEquals(0, AppearanceImport.preview(input, Store()).count)
        }
        val malformed = preferences("hero_seed" to StoreValue.I(123)).toMutableMap()
        malformed[path] = malformed.getValue(path).replace("\"v\":123", "\"v\":\"123\"")
        assertEquals(0, AppearanceImport.preview(malformed, Store()).count)
    }

    @Test fun homePresetsAndDisplaySwitchesMergeAfterPreview() {
        val input = preferences(
            "hero_background" to StoreValue.S("pixel"), "hero_motion" to StoreValue.S("gentle"),
            "hero_palette" to StoreValue.S("orchid"), "home_layout" to StoreValue.S("widgets"),
            "show_quick_actions" to StoreValue.B(true), "browser_follow_dark" to StoreValue.B(false),
            "schedule_open_week_view" to StoreValue.B(true), "hero_image_data" to StoreValue.S("private"),
            "network_mode" to StoreValue.S("vpn"),
        )
        val store = Store()
        val plan = AppearanceImport.preview(input, store)
        assertTrue(store.keys().isEmpty())
        assertEquals(7, plan.labels.size)
        assertTrue(plan.labels.any { "像素" in it })
        plan.applyTo(store)
        assertEquals(7, store.keys().size)
        assertEquals(SettingsStore.HOME_LAYOUT_CARDS, store.getString("home_layout"))
        assertFalse(store.getBoolean("browser_follow_dark", true))
        assertFalse(store.contains("network_mode"))
        assertFalse(store.contains("hero_image_data"))
        assertEquals(0, AppearanceImport.preview(input, store).count)
    }

    @Test fun unsupportedPresetsAndIllTypedSwitchesAreIgnored() {
        val input = preferences(
            "hero_background" to StoreValue.S("custom"), "hero_palette" to StoreValue.S("custom"),
            "hero_motion" to StoreValue.S("unknown"), "home_layout" to StoreValue.S("unknown"),
            "show_quick_actions" to StoreValue.S("true"), "browser_follow_dark" to StoreValue.B(true),
        ).toMutableMap()
        input[path] = input.getValue(path).replace("\"v\":true", "\"v\":\"true\"")
        assertEquals(0, AppearanceImport.preview(input, Store()).count)
    }

    @Test fun homeCardPreferencesRoundTripWithoutImageOrLayout() {
        val local = Store()
        HomeLayoutStore(local).apply {
            cardCorner = 0
            liquidRefraction = false
            backgroundBlur = 10
            backgroundOpacity = 70
            backgroundImage = "private image"
            backgroundMode = HomeLayoutStore.BACKGROUND_IMAGE
        }
        local.putString("home_cards_layout", "private layout")
        val projection = assertNotNull(AppearanceImport.portable(local))
        assertFalse("private" in projection)
        val entries = portable() + (AppearanceImport.optionalPath to projection)
        val target = Store()
        val plan = AppearanceImport.preview(entries, target)
        assertEquals(setOf("首页卡片圆角 · 0 dp", "首页卡片液态折射 · 关闭", "首页背景模糊 · 10 dp", "首页背景不透明度 · 70%"), plan.labels.toSet())
        assertTrue(target.keys().isEmpty())
        plan.applyTo(target)
        HomeLayoutStore(target).apply {
            assertEquals(0, cardCorner)
            assertFalse(liquidRefraction)
            assertEquals(10, backgroundBlur)
            assertEquals(70, backgroundOpacity)
            assertEquals("", backgroundImage)
            assertEquals(HomeLayoutStore.BACKGROUND_SOLID, backgroundMode)
        }
        assertFalse(target.contains("home_cards_layout"))
        assertEquals(0, AppearanceImport.preview(entries, target).count)
        val reimport = Store().apply { HomeLayoutStore(this).backgroundOpacity = 55 }
        val next = AppearanceImport.preview(entries, reimport)
        assertEquals(3, next.count)
        next.applyTo(reimport)
        assertEquals(55, HomeLayoutStore(reimport).backgroundOpacity)
    }

    @Test fun homeCardImportRejectsMalformedValuesAndConcurrentEdits() {
        val invalid = preferences(
            HomeLayoutStore.KEY_CARD_CORNER to StoreValue.I(41),
            HomeLayoutStore.KEY_BACKGROUND_BLUR to StoreValue.I(-1),
            HomeLayoutStore.KEY_BACKGROUND_OPACITY to StoreValue.I(101),
            HomeLayoutStore.KEY_LIQUID_REFRACTION to StoreValue.S("true"),
        )
        val store = Store()
        assertEquals(0, AppearanceImport.preview(invalid, store).count)
        val valid = preferences(
            HomeLayoutStore.KEY_CARD_CORNER to StoreValue.I(15),
            HomeLayoutStore.KEY_BACKGROUND_OPACITY to StoreValue.I(60),
        )
        val tampered = valid.getValue(path).replace("\"v\":15", "\"v\":\"15\"")
        assertEquals(listOf("首页背景不透明度 · 60%"), AppearanceImport.preview(valid + (path to tampered), store).labels)
        val plan = AppearanceImport.preview(valid, store)
        HomeLayoutStore(store).cardCorner = 22
        assertFails { plan.applyTo(store) }
        assertEquals(setOf(HomeLayoutStore.KEY_CARD_CORNER), store.keys())
        assertEquals(22, HomeLayoutStore(store).cardCorner)
    }

    @Test fun pinnedShortcutsMustMatchTheEntireVisibleListAndKeepOrder() {
        val key = SettingsStore.KEY_PINNED_QUICK_ROUTES
        val catalog = com.xjtu.toolbox.home.AppServices.homeFor(AccountType.UNDERGRADUATE)
        val items = catalog.distinctBy { it.route.id }.take(9)
        assertEquals(9, items.size)
        fun preview(store: Store, raw: String, rules: BottomBarRules = BottomBarRules()) =
            AppearanceImport.preview(preferences(key to StoreValue.S(raw)), store, AccountType.UNDERGRADUATE, rules)
        val store = Store()
        val raw = items.take(8).reversed().joinToString("\n") { it.route.id }
        for (invalid in listOf("", "unknown", "$raw\n", "$raw\n${items.last().route.id}",
            "${items.first().route.id}\n${items.first().route.id}")) {
            assertEquals(0, preview(store, invalid).count)
        }
        assertEquals(0, preview(store, raw, BottomBarRules(emptySet())).count)
        assertEquals(0, AppearanceImport.preview(preferences(key to StoreValue.S(raw)), store).count)
        val plan = preview(store, raw)
        assertTrue(plan.labels.single().endsWith(items.first().title))
        plan.applyTo(store)
        assertEquals(raw, store.getString(key))
        assertEquals(0, preview(store, items.last().route.id).count)
    }

    @Test fun concurrentHomeEditCancelsAllChanges() {
        val store = Store()
        val plan = AppearanceImport.preview(preferences(
            "home_layout" to StoreValue.S("classic"), "hero_motion" to StoreValue.S("gentle"),
        ), store)
        store.putString("hero_motion", "still")
        assertFails { plan.applyTo(store) }
        assertEquals(setOf("hero_motion"), store.keys())
    }

    private val haptics = "haptics_prefs"
    private val reader = "jiaocai1_reader_prefs"
    private fun portable() = StoreArchive.export(emptyList(), "android", "test", listOf(
        StoreSnapshot(haptics, mapOf("enabled" to StoreValue.B(false))),
        StoreSnapshot(reader, mapOf("vertical_scroll" to StoreValue.B(true))),
    ), emptyList())

    @Test fun portableImportIsTypedAndDoesNotOverwriteAnEdit() {
        val stores = mapOf(haptics to Store(), reader to Store())
        val additions = PortablePreferences.preview(portable(), stores::getValue)
        assertEquals(listOf("触感反馈 · 关闭", "教材纵向滚动 · 开启"), additions.map { it.label })
        stores.getValue(reader).putBoolean("vertical_scroll", false)
        assertFails { PortablePreferences.apply(additions, 0, { true }) {} }
        assertTrue(stores.getValue(haptics).keys().isEmpty())
        val retry = PortablePreferences.preview(portable(), stores::getValue)
        assertEquals(1, PortablePreferences.apply(retry, 0, { true }) {})
        assertFalse(stores.getValue(haptics).getBoolean("enabled", true))
        assertFalse(stores.getValue(reader).getBoolean("vertical_scroll", true))
    }

    @Test fun malformedAndIncompletePortableStoresNeverTurnIntoDefaults() {
        val path = ArchivePaths.storePath(haptics, "")
        val entries = portable()
        val malformed = entries + (path to entries.getValue(path).replace("\"v\":false", "\"v\":\"false\""))
        assertEquals(1, PortablePreferences.preview(malformed) { Store() }.size)
        assertFails { PortablePreferences.preview(entries - path) { Store() } }
        assertFails { PortablePreferences.preview(entries + (path to entries.getValue(path).replace(haptics, reader))) { Store() } }
        val mixed = Store().apply { putBoolean("enabled", true); putString("unknown", "private") }
        assertNull(PortablePreferences.export("test", "1") { mixed })
        assertNull(PortablePreferences.export("test", "1") { Store().apply { putString("enabled", "bad") } })
    }

    @Test fun secondFileFailureReportsPartialImportAndRetryOnlyAddsMissingFlag() {
        val first = Store()
        val second = Store()
        val broken = object : ProcessSnapshotStore by second {
            override fun putBoolean(key: String, value: Boolean) = error("write failed")
        }
        val plan = PortablePreferences.preview(portable()) { if (it == haptics) first else broken }
        assertFails { PortablePreferences.apply(plan, 0, { false }) {} }
        assertTrue(first.keys().isEmpty())
        assertEquals(1, PortablePreferences.apply(plan, 0, { true }) {})
        val retry = PortablePreferences.preview(portable()) { if (it == haptics) first else second }
        assertEquals(listOf("教材纵向滚动 · 开启"), retry.map { it.label })
        assertEquals(1, PortablePreferences.apply(retry, 0, { true }) {})
        assertTrue(second.getBoolean("vertical_scroll", false))
    }

    private val venues = "venue_favorites"
    private val favoriteIds = "favorite_venue_ids"
    private fun venueArchive(ids: Set<String>) = StoreArchive.export(emptyList(), "android", "test", listOf(
        StoreSnapshot(venues, mapOf(favoriteIds to StoreValue.SetValue(ids.toList()))),
    ), emptyList())

    @Test fun venueSetsAreTypedAndAnExplicitEmptySelectionIsNotMissing() {
        for (ids in listOf(emptySet(), setOf("42"), setOf("12", "3"))) {
            val store = Store()
            val entries = venueArchive(ids)
            val additions = PortablePreferences.preview(entries) { assertEquals(venues, it); store }
            assertEquals("场馆收藏 · ${ids.size} 个", additions.single().label)
            assertFalse(store.contains(favoriteIds))
            assertEquals(1, PortablePreferences.apply(additions, 0, { true }) {})
            assertEquals(ids, store.getStringSet(favoriteIds))
            assertTrue(PortablePreferences.preview(venueArchive(setOf("99"))) { store }.isEmpty())
        }
    }

    @Test fun changedFavoritesAbortPreviewBeforeAnyOtherStoreIsWritten() {
        val local = Store()
        val entries = venueArchive(setOf("42"))
        val additions = PortablePreferences.preview(entries) { local }
        local.putStringSet(favoriteIds, emptySet())
        var touched = false
        assertFails { PortablePreferences.apply(additions, 1, { true }) { touched = true } }
        assertFalse(touched)
        assertEquals(emptySet(), local.getStringSet(favoriteIds))
        local.clear()
        var checks = 0
        assertFails { additions.single().apply { ++checks < 2 } }
        assertFalse(local.contains(favoriteIds))
    }

    @Test fun malformedVenueCollectionsNeverBecomeValidOrEmptyFavorites() {
        val entries = venueArchive(setOf("42"))
        val path = ArchivePaths.storePath(venues, "")
        assertTrue(path in PortablePreferences.paths)
        val raw = entries.getValue(path)
        for (bad in listOf("42", "null", "[42]", "[{}]", "[\"42\",null]", "[\"42\",\"42\"]",
            "[\"0\"]", "[\"-1\"]", "[\"042\"]", "[\"2147483648\"]", "[\"42\",\"private\"]")) {
            val changed = raw.replace("[\"42\"]", bad)
            assertNotEquals(raw, changed)
            assertTrue(PortablePreferences.preview(entries + (path to changed)) { Store() }.isEmpty())
        }
        val wrongTag = raw.replace("\"t\":\"set\"", "\"t\":\"s\"")
        assertTrue(PortablePreferences.preview(entries + (path to wrongTag)) { Store() }.isEmpty())
        assertFails { PortablePreferences.preview(entries - path) { Store() } }
    }

    @Test fun venueExportNeverProjectsAPartialOrMalformedStore() {
        val local = Store()
        fun export() = PortablePreferences.export("harmony", "test") { if (it == venues) local else Store() }
        assertNull(export())
        local.putString(favoriteIds, "not a set")
        assertNull(export())
        local.putStringSet(favoriteIds, setOf("42", "private"))
        assertNull(export())
        local.putStringSet(favoriteIds, setOf("42"))
        local.putString("unknown", "private")
        assertNull(export())
        local.remove("unknown")
        assertNotNull(export())
    }

    private class Store : ProcessSnapshotStore {
        val values = mutableMapOf<String, Any>()
        override fun <T> withFreshSnapshot(block: () -> T): T {
            val previous = values.toMap()
            return try { block() } catch (error: Throwable) {
                values.clear()
                values.putAll(previous)
                throw error
            }
        }
        override fun contains(key: String) = key in values
        override fun keys() = values.keys.toSet()
        override fun remove(key: String) { values.remove(key) }
        override fun clear() = values.clear()
        override fun putString(key: String, value: String?) { if (value == null) remove(key) else values[key] = value }
        override fun getString(key: String) = values[key] as? String
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
        override fun getBoolean(key: String, default: Boolean) = values[key] as? Boolean ?: default
        override fun putInt(key: String, value: Int) { values[key] = value }
        override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
        override fun putStringSet(key: String, value: Set<String>) { values[key] = value.toSet() }
        override fun getStringSet(key: String) = (values[key] as? Set<*>)?.map { it as String }?.toSet()
    }
}
