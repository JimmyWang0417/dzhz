package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Each supported global store has one key. Never emit a partial store for v1 mirror imports. */
object PortablePreferences {
    private class Preference(val base: String, val key: String, private val labelProvider: () -> String) {
        val label: String get() = labelProvider()
        val path = ArchivePaths.storePath(base, "")
        init {
            val entry = ArchiveRegistry.allEntries().getValue(base)
            check(entry.scope == ArchiveRegistry.Scope.GLOBAL && entry.carrier == ArchiveRegistry.Carrier.PLAIN_KV)
            check(!ArchiveRegistry.isCredential(base) && !ArchiveRegistry.isExcluded(base))
        }
    }

    private val venues = Preference("venue_favorites", "favorite_venue_ids") { SettingsStrings.current.portablePrefVenues }.also {
        check(ArchiveRegistry.isStringSet(it.base, it.key))
    }
    private val preferences = listOf(
        Preference("haptics_prefs", "enabled") { SettingsStrings.current.portablePrefHaptics },
        Preference("jiaocai1_reader_prefs", "vertical_scroll") { SettingsStrings.current.portablePrefJiaocaiScroll },
        venues,
    )
    val paths = preferences.mapTo(mutableSetOf("manifest.json")) { it.path }.toSet()

    // VenueApiCore accepts positive Int IDs. VenueFavorites writes their canonical decimal strings.
    private fun validVenueId(text: String): Boolean {
        val id = text.toIntOrNull() ?: return false
        return id > 0 && text == id.toString()
    }

    private fun readValue(pref: Preference, local: ProcessSnapshotStore): StoreValue? {
        if (pref === venues) {
            val ids = try {
                local.getStringSet(pref.key)
            } catch (_: IllegalArgumentException) {
                null // Malformed JSON in a string-backed store.
            } catch (_: ClassCastException) {
                null
            } ?: return null
            return if (ids.all(::validVenueId)) StoreValue.SetValue(ids.toList()) else null
        }
        // Distinguish a real false from a malformed value that returned the default.
        val value = local.getBoolean(pref.key, false)
        return if (value == local.getBoolean(pref.key, true)) StoreValue.B(value) else null
    }

    fun export(
        platform: String, version: String, appearance: ProcessSnapshotStore? = null,
        store: (String) -> ProcessSnapshotStore,
    ): ByteArray? {
        val snapshots = preferences.mapNotNull { pref ->
            val local = store(pref.base)
            local.withFreshSnapshot {
                if (local.keys() != setOf(pref.key)) return@withFreshSnapshot null
                val value = readValue(pref, local) ?: return@withFreshSnapshot null
                StoreSnapshot(pref.base, mapOf(pref.key to value))
            }
        }
        val projection = appearance?.let(AppearanceImport::portable)
        if (snapshots.isEmpty() && projection == null) return null
        val entries = StoreArchive.export(emptyList(), platform, version, snapshots, emptyList()).toMutableMap()
        if (projection != null) entries[AppearanceImport.optionalPath] = projection
        return StoredArchiveZip.encode(entries)
    }

    internal class Addition(
        val label: String, private val store: ProcessSnapshotStore, private val key: String, private val value: StoreValue,
    ) {
        fun available() = store.withFreshSnapshot { !store.contains(key) }

        fun apply(current: () -> Boolean) = store.withFreshSnapshot {
            check(current() && !store.contains(key))
            when (value) {
                is StoreValue.B -> store.putBoolean(key, value.v)
                is StoreValue.SetValue -> store.putStringSet(key, value.v.toSet())
                else -> error(SettingsStrings.current.portablePrefUnsupportedType)
            }
            check(current())
        }
    }

    internal fun preview(entries: Map<String, String>, store: (String) -> ProcessSnapshotStore): List<Addition> {
        val source = archiveSourceOf(entries.filterKeys { it in paths })
        val inspection = StoreArchive.inspect(source)
        require(inspection is ArchiveInspection.Ok)
        return preferences.mapNotNull { pref ->
            val raw = source.readStore(pref.path)
            require((pref.base in inspection.manifest.stores) == (raw != null))
            if (raw == null) return@mapNotNull null
            val obj = AppJson.parseToJsonElement(raw).jsonObject
            require(obj["format"] == JsonPrimitive(ARCHIVE_STORE_FORMAT) && obj["version"] == JsonPrimitive(ARCHIVE_VERSION))
            require(obj["store"] == JsonPrimitive(pref.base) && obj["suffix"] == JsonPrimitive(""))
            val record = ArchiveCodec.decodeStore(raw).snapshot
            val value = record.keys[pref.key] ?: return@mapNotNull null
            val field = obj.getValue("keys").jsonObject[pref.key] as? JsonObject ?: return@mapNotNull null
            val label = if (pref === venues) {
                // The legacy decoder tolerates malformed arrays. Check every original element too.
                val ids = (value as? StoreValue.SetValue)?.v ?: return@mapNotNull null
                if (field["v"] != JsonArray(ids.map { JsonPrimitive(it) }) ||
                    !ids.all(::validVenueId) || ids.distinct().size != ids.size) return@mapNotNull null
                SettingsStrings.current.portablePrefVenuesCount(pref.label, ids.size)
            } else {
                val strings = SettingsStrings.current
                if (value !is StoreValue.B || field["v"] != JsonPrimitive(value.v)) return@mapNotNull null
                strings.archiveImportFlagState(pref.label, if (value.v) strings.optionOn else strings.optionOff)
            }
            Addition(label, store(pref.base), pref.key, value).takeIf { it.available() }
        }
    }

    /** Separate private files can commit independently. A retry must never overwrite a newer edit. */
    internal fun apply(
        additions: List<Addition>, appearanceCount: Int, current: () -> Boolean, applyAppearance: () -> Unit,
    ): Int {
        check(current() && additions.all { it.available() })
        if (appearanceCount > 0) applyAppearance()
        var written = appearanceCount
        for (addition in additions) {
            if (!current()) break
            try {
                addition.apply(current)
                written++
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                break
            }
        }
        return written
    }
}
