package com.xjtu.toolbox.archive

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.HomeLayoutStore
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.*

/** A merge-only view of a standard archive. Never retain the manifest, account IDs or unknown settings. */
class AppearanceImport private constructor(
    private val changes: Map<String, StoreValue>,
    private val tabs: TabImport? = null,
) {
    val count get() = changes.size + (tabs?.changes?.size ?: 0)
    val labels get() = SettingsStrings.current.let { s ->
        changes.map { (key, value) ->
            when (value) {
                is StoreValue.B -> {
                    val label = if (key == customEnabled) s.customThemeColorTitle else importFlags.getValue(key).invoke()
                    s.archiveImportFlagState(label, if (value.v) s.optionOn else s.optionOff)
                }
                is StoreValue.S -> if (key in colorLabels) s.archiveImportChoiceValue(colorLabels.getValue(key).invoke(), value.v)
                    else importChoices.getValue(key).getValue(value.v).invoke()
                is StoreValue.I -> if (key == "hero_seed") {
                    if (value.v == -1) s.archiveImportHeroSeedDaily else s.archiveImportHeroSeedFixed(value.v)
                } else {
                    val q = importQuantities.getValue(key)
                    s.archiveImportChoiceValue(q.label(), "${value.v}${q.unit}")
                }
                else -> error(s.archiveImportUnsupportedSetting)
            }
        } + tabs?.labels.orEmpty()
    }

    /** Confirm the displayed change set as one transaction. Edits made during the preview win. */
    fun applyTo(store: ProcessSnapshotStore, current: () -> Boolean = { true }) {
        val s = SettingsStrings.current
        store.withFreshSnapshot {
            check(current() && tabs?.unchanged(store) != false) { s.archiveImportAccountOrTabsChanged }
            check(changes.none { (key, value) -> occupied(store, key, value) }) { s.archiveImportSettingsChanged }
            tabs?.changes?.forEach { (key, value) -> store.putString(key, value) }
            changes.forEach { (key, value) ->
                when (value) {
                    is StoreValue.S -> store.putString(key, value.v)
                    is StoreValue.B -> store.putBoolean(key, value.v)
                    is StoreValue.I -> store.putInt(key, value.v)
                    else -> error(s.archiveImportUnsupportedSetting)
                }
            }
            if (SettingsStore.KEY_APP_LANGUAGE in changes) {
                AppLocale.reloadFromStore()
            }
            check(current()) { s.archiveImportCancelled }
        }
    }

    companion object {
        private const val base = SettingsStore.APP_SETTINGS_FILE
        private val path = ArchivePaths.storePath(base, "")
        internal const val optionalPath = "optional/appearance.json"
        val paths = setOf("manifest.json", path, optionalPath)
        // The offline export preview can describe a system transition even on a host
        // that cannot restore that transition. It must never be treated as a full backup.
        private val choices: Map<String, Map<String, () -> String>> = mapOf(
            "dark_mode" to mapOf(
                SettingsStore.DARK_MODE_SYSTEM to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceDarkMode, SettingsStrings.current.archiveImportChoiceDarkSystem) },
                SettingsStore.DARK_MODE_LIGHT to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceDarkMode, SettingsStrings.current.archiveImportChoiceDarkLight) },
                SettingsStore.DARK_MODE_DARK to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceDarkMode, SettingsStrings.current.archiveImportChoiceDarkDark) },
            ),
            "nav_bar_style" to mapOf(
                SettingsStore.NAV_STYLE_CLASSIC to { SettingsStrings.current.archiveImportNavClassic },
                SettingsStore.NAV_STYLE_FLOATING to { SettingsStrings.current.archiveImportNavFloating },
            ),
            SettingsStore.KEY_APP_LANGUAGE to mapOf(
                SettingsStore.APP_LANGUAGE_SYSTEM to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceLanguage, CommonStrings.current.languageSystem) },
                SettingsStore.APP_LANGUAGE_ZH_CN to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceLanguage, CommonStrings.current.languageZhCn) },
                SettingsStore.APP_LANGUAGE_EN to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportChoiceLanguage, CommonStrings.current.languageEn) },
            ),
        )
        private val flags: Map<String, () -> String> = mapOf(
            "dynamic_color" to { SettingsStrings.current.archiveImportFlagDynamicColor },
            "reduced_effects" to { SettingsStrings.current.archiveImportFlagReducedEffects },
        )

        fun project(values: Map<String, String>): StoreSnapshot? {
            val selected = buildMap<String, StoreValue> {
                for ((key, options) in choices) {
                    values[key]?.takeIf { it in options }?.let { put(key, StoreValue.S(it)) }
                }
                for (key in flags.keys + "seamless_transition") {
                    values[key]?.toBooleanStrictOrNull()?.let { put(key, StoreValue.B(it)) }
                }
            }
            return StoreSnapshot(base, selected).takeIf { selected.isNotEmpty() }
        }

        private val otherColorSources = listOf("custom_color_enabled", "color_from_home_wallpaper")
        // Import independently of the smaller in-memory export projection. No image payloads.
        private fun presets(title: () -> String, options: List<Pair<String, () -> String>>): Map<String, () -> String> =
            options.associate { it.first to { SettingsStrings.current.archiveImportChoiceValue(title(), it.second()) } }

        private val heroStyles: List<Pair<String, () -> String>> = listOf(
            "liquid" to { SettingsStrings.current.archiveImportHeroStyleLiquid },
            "pixel" to { SettingsStrings.current.archiveImportHeroStylePixel },
            "forest" to { SettingsStrings.current.archiveImportHeroStyleForest },
            "solid" to { SettingsStrings.current.archiveImportHeroStyleSolid },
            "custom" to { SettingsStrings.current.archiveImportHeroStyleCustom },
            "none" to { SettingsStrings.current.optionNone },
        )
        private val heroPalettes: List<Pair<String, () -> String>> = listOf(
            "auto" to { SettingsStrings.current.archiveImportHeroPaletteAuto },
            "midnight" to { SettingsStrings.current.archiveImportHeroPaletteMidnight },
            "orchid" to { SettingsStrings.current.archiveImportHeroPaletteOrchid },
            "blossom" to { SettingsStrings.current.archiveImportHeroPaletteBlossom },
            "lagoon" to { SettingsStrings.current.archiveImportHeroPaletteLagoon },
            "honey" to { SettingsStrings.current.archiveImportHeroPaletteHoney },
            "custom" to { SettingsStrings.current.archiveImportHeroPaletteCustom },
        )
        private val heroMotions: List<Pair<String, () -> String>> = listOf(
            "auto" to { SettingsStrings.current.archiveImportHeroPaletteAuto },
            "gentle" to { SettingsStrings.current.archiveImportHeroMotionGentle },
            "flowing" to { SettingsStrings.current.archiveImportHeroMotionFlowing },
            "lively" to { SettingsStrings.current.archiveImportHeroMotionLively },
            "still" to { SettingsStrings.current.archiveImportHeroMotionStill },
        )

        private val importChoices: Map<String, Map<String, () -> String>> = choices + mapOf(
            "home_layout" to mapOf(
                SettingsStore.HOME_LAYOUT_CLASSIC to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportHomeLayout, SettingsStrings.current.archiveImportHomeLayoutClassic) },
                SettingsStore.HOME_LAYOUT_CARDS to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportHomeLayout, SettingsStrings.current.archiveImportHomeLayoutCards) },
                "widgets" to { SettingsStrings.current.archiveImportChoiceValue(SettingsStrings.current.archiveImportHomeLayout, SettingsStrings.current.archiveImportHomeLayoutCards) },
            ),
            "hero_background" to presets({ SettingsStrings.current.archiveImportHeroBackground }, heroStyles.filterNot { it.first == "custom" }),
            "hero_palette" to presets({ SettingsStrings.current.archiveImportHeroPalette }, heroPalettes),
            "hero_motion" to presets({ SettingsStrings.current.archiveImportHeroMotion }, heroMotions),
        )
        private val importFlags: Map<String, () -> String> = flags + mapOf(
            "show_quick_actions" to { SettingsStrings.current.archiveImportFlagQuickActions },
            "show_channel_banner" to { SettingsStrings.current.archiveImportFlagChannelBanner },
            "browser_follow_dark" to { SettingsStrings.current.archiveImportFlagBrowserDark },
            "schedule_attendance_badge" to { SettingsStrings.current.archiveImportFlagAttendanceBadge },
            "schedule_open_week_view" to { SettingsStrings.current.archiveImportFlagOpenWeekView },
            HomeLayoutStore.KEY_LIQUID_REFRACTION to { SettingsStrings.current.archiveImportFlagLiquidRefraction },
        )
        private data class Quantity(val label: () -> String, val range: IntRange, val unit: String)
        private val importQuantities = mapOf(
            HomeLayoutStore.KEY_CARD_CORNER to Quantity({ SettingsStrings.current.archiveImportQtyCardCorner }, HomeLayoutStore.CARD_CORNER_MIN..HomeLayoutStore.CARD_CORNER_MAX, " dp"),
            HomeLayoutStore.KEY_BACKGROUND_BLUR to Quantity({ SettingsStrings.current.archiveImportQtyBgBlur }, HomeLayoutStore.BACKGROUND_BLUR_MIN..HomeLayoutStore.BACKGROUND_BLUR_MAX, " dp"),
            HomeLayoutStore.KEY_BACKGROUND_OPACITY to Quantity({ SettingsStrings.current.archiveImportQtyBgOpacity }, HomeLayoutStore.BACKGROUND_OPACITY_MIN..HomeLayoutStore.BACKGROUND_OPACITY_MAX, "%"),
        )
        private const val legacyColor = "hero_color_hex"
        private val heroColors: Map<String, () -> String> = mapOf(
            legacyColor to { SettingsStrings.current.archiveImportHeroColorDefault },
            "hero_color_hex_light" to { SettingsStrings.current.archiveImportHeroColorLight },
            "hero_color_hex_dark" to { SettingsStrings.current.archiveImportHeroColorDark },
        )

        private const val customEnabled = "custom_color_enabled"
        private val themeColors: Map<String, () -> String> = mapOf(
            "custom_color_hex" to { SettingsStrings.current.archiveImportThemeColorDefault },
            "custom_color_hex_light" to { SettingsStrings.current.archiveImportThemeColorLight },
            "custom_color_hex_dark" to { SettingsStrings.current.archiveImportThemeColorDark },
        )
        private val colorLabels = heroColors + themeColors
        private val themeKeys = themeColors.keys + otherColorSources + "dynamic_color"

        // Keep source selection and the legacy fallback together. Never combine archive colors
        // with a local palette or silently switch a wallpaper-based theme to system colors.
        private fun activeTheme(keys: Map<String, StoreValue>, raw: JsonObject): Map<String, StoreValue> {
            fun matches(key: String, expected: Boolean) =
                keys[key] == StoreValue.B(expected) && (raw[key] as? JsonObject)?.get("v") == JsonPrimitive(expected)
            if (!matches(customEnabled, true)) return emptyMap()
            for (key in listOf("dynamic_color", "color_from_home_wallpaper")) {
                if (key in raw && !matches(key, false)) return emptyMap()
            }
            val result = mutableMapOf<String, StoreValue>()
            for (key in themeColors.keys) {
                if (key !in raw) continue
                val original = (keys[key] as? StoreValue.S)?.v ?: return emptyMap()
                if ((raw[key] as? JsonObject)?.get("v") != JsonPrimitive(original) ||
                    original.length !in 3..7 || original != original.trim()) return emptyMap()
                val normalized = SettingsStore.normalizeThemeColor(original)
                if (normalized.isEmpty()) return emptyMap()
                result[key] = StoreValue.S(normalized)
            }
            if (result.isEmpty()) return emptyMap()
            result[customEnabled] = StoreValue.B(true)
            return result
        }

        private fun occupied(store: ProcessSnapshotStore, key: String, value: StoreValue) =
            occupied(key, value, store::contains) { store.getBoolean(it, false) }

        private fun occupied(
            key: String, value: StoreValue, contains: (String) -> Boolean, enabled: (String) -> Boolean,
        ): Boolean =
            contains(key) || when (key) {
                "hero_palette" -> value == StoreValue.S("custom") && heroColors.keys.any(contains)
                customEnabled, in themeColors -> themeKeys.any(contains)
                "dynamic_color" -> otherColorSources.any(enabled)
                // Both theme variants fall back to the legacy key. Preserve that choice even if a
                // variant is absent, and never change what a locally cleared variant falls back to.
                legacyColor -> heroColors.keys.any(contains)
                in heroColors -> contains(legacyColor)
                else -> false
            }

        // No account-dependent tabs, free text, routes, wallpaper data or network settings.
        // This is deliberately outside global/stores so even old MIRROR readers cannot delete keys.
        internal fun portable(store: ProcessSnapshotStore): String? = store.withFreshSnapshot {
            val selected = buildMap<String, StoreValue> {
                for ((key, options) in importChoices) {
                    store.getString(key)?.takeIf { it in options }?.let { put(key, StoreValue.S(it)) }
                }
                for (key in importFlags.keys + otherColorSources) {
                    if (!store.contains(key)) continue
                    val value = store.getBoolean(key, false)
                    if (store.getBoolean(key, true) == value) put(key, StoreValue.B(value))
                }
                val seed = store.getInt("hero_seed", -2)
                if (seed in -1..9999) put("hero_seed", StoreValue.I(seed))
                for ((key, quantity) in importQuantities) {
                    val value = store.getInt(key, Int.MIN_VALUE)
                    if (value in quantity.range) put(key, StoreValue.I(value))
                }
                for (key in colorLabels.keys) {
                    val text = store.getString(key) ?: continue
                    val color = SettingsStore.normalizeThemeColor(text)
                    if (color.isNotEmpty()) put(key, StoreValue.S(color))
                }
            }
            fun encode(keys: Map<String, StoreValue>) = ArchiveCodec.encodeStore(StoreSnapshot(base, keys), base, "")
            val safe = decode(encode(selected), false).missing({ false }, { false })
            if (safe.isEmpty()) null else encode(safe)
        }

        internal fun conflicts(key: String, value: StoreValue, local: Map<String, StoreValue>) =
            occupied(key, value, local::containsKey) { local[it] == StoreValue.B(true) }

        internal fun optionalAdditions(raw: String, local: Map<String, StoreValue>): StoreSnapshot {
            val parsed = decode(raw, false)
            val additions = parsed.missing(local::containsKey) { local[it] == StoreValue.B(true) }
            return StoreSnapshot(base, additions)
        }

        private class Parsed(
            val keys: Map<String, StoreValue>, val values: JsonObject, val supported: Map<String, StoreValue>,
        ) {
            fun missing(contains: (String) -> Boolean, enabled: (String) -> Boolean): Map<String, StoreValue> {
                val missing = supported.filterNot { (key, value) -> occupied(key, value, contains, enabled) }.toMutableMap()
                // A custom palette uses the saved hex values, unlike a custom background image.
                // Do not enable it with missing or malformed colors, or a mixture of two palettes.
                if (missing["hero_palette"] == StoreValue.S("custom")) {
                    val colors = heroColors.keys.filter { it in values }
                    if (colors.isEmpty() || !missing.keys.containsAll(colors)) missing.remove("hero_palette")
                }
                if (themeKeys.none(contains)) missing.putAll(activeTheme(keys, values))
                for (key in heroColors.keys) {
                    val color = missing[key] as? StoreValue.S ?: continue
                    missing[key] = StoreValue.S(SettingsStore.normalizeThemeColor(color.v))
                }
                if (missing["home_layout"] == StoreValue.S("widgets")) {
                    missing["home_layout"] = StoreValue.S(SettingsStore.HOME_LAYOUT_CARDS)
                }
                return missing
            }
        }

        private fun decode(raw: String, hasChannelBanner: Boolean): Parsed {
            val obj = AppJson.parseToJsonElement(raw).jsonObject
            require(obj["format"] == JsonPrimitive(ARCHIVE_STORE_FORMAT) && obj["version"] == JsonPrimitive(ARCHIVE_VERSION))
            require(obj["store"] == JsonPrimitive(base) && obj["suffix"] == JsonPrimitive(""))
            val values = obj.getValue("keys").jsonObject
            val record = ArchiveCodec.decodeStore(raw).snapshot
            val hasOtherSource = otherColorSources.any { key ->
                key in record.keys && record.keys[key] != StoreValue.B(false)
            }
            val supported = record.keys.filter { (key, value) ->
                if (key == "dynamic_color" && hasOtherSource) return@filter false
                if (key == "show_channel_banner" && !hasChannelBanner) return@filter false
                when (key) {
                    "hero_seed" -> value is StoreValue.I && value.v in -1..9999 &&
                        values[key]?.jsonObject?.get("v") == JsonPrimitive(value.v)
                    in importQuantities -> value is StoreValue.I && value.v in importQuantities.getValue(key).range &&
                        values[key]?.jsonObject?.get("v") == JsonPrimitive(value.v)
                    in heroColors -> value is StoreValue.S && value.v.length in 3..7 && value.v == value.v.trim() &&
                        SettingsStore.normalizeThemeColor(value.v).isNotEmpty() &&
                        values[key]?.jsonObject?.get("v") == JsonPrimitive(value.v)
                    in importChoices -> value is StoreValue.S && value.v in importChoices.getValue(key) &&
                        values[key]?.jsonObject?.get("v") == JsonPrimitive(value.v)
                    in importFlags -> value is StoreValue.B && values[key]?.jsonObject?.get("v") == JsonPrimitive(value.v)
                    else -> false
                }
            }
            return Parsed(record.keys, values, supported)
        }

        fun preview(
            entries: Map<String, String>,
            store: ProcessSnapshotStore,
            accountType: AccountType? = null,
            rules: BottomBarRules = BottomBarRules(),
            hasChannelBanner: Boolean = false,
        ): AppearanceImport {
            val source = archiveSourceOf(entries.filterKeys { it in paths })
            val check = StoreArchive.inspect(source)
            require(check is ArchiveInspection.Ok)
            val text = source.readStore(path)
            require((base in check.manifest.stores) == (text != null))
            val optional = source.readOptional(optionalPath)
            require(text == null || optional == null)
            val parsed = decode(text ?: optional ?: return AppearanceImport(emptyMap()), text != null && hasChannelBanner)
            return store.withFreshSnapshot {
                val tabs = if (text != null && accountType != null)
                    TabImport.preview(parsed.keys, parsed.values, store, accountType, rules) else null
                val missing = parsed.missing(store::contains) { store.getBoolean(it, false) }
                AppearanceImport(missing, tabs)
            }
        }
    }
}
