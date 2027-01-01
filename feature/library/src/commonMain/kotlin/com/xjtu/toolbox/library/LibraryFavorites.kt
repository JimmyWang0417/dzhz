package com.xjtu.toolbox.library

import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class FavoriteSeat(val key: String) {
    val seatId: String get() = key.substringAfter('|')
    val areaCode: String? get() = key.substringBefore('|').takeIf { it != key }
}

@Serializable
internal data class FavoriteLocation(val campusId: String, val floorCode: String, val areaName: String)

@Serializable
internal data class FavoriteArrangement(
    val categories: List<String> = emptyList(),
    val categoryBySeat: Map<String, String> = emptyMap(),
    val shortcuts: List<String> = emptyList(),
    val locations: Map<String, FavoriteLocation> = emptyMap(),
) {
    fun saveCategory(oldName: String?, newName: String): FavoriteArrangement = when {
        newName.isBlank() || newName in categories -> this
        oldName == null -> copy(categories = categories + newName)
        oldName !in categories -> this
        else -> copy(
            categories = categories.map { if (it == oldName) newName else it },
            categoryBySeat = categoryBySeat.mapValues { if (it.value == oldName) newName else it.value },
        )
    }

    fun deleteCategory(name: String) = copy(
        categories = categories - name,
        categoryBySeat = categoryBySeat.filterValues { it != name },
    )

    fun withoutSeat(key: String) = copy(
        categoryBySeat = categoryBySeat - key,
        shortcuts = shortcuts - key,
        locations = locations - key,
    )
}

internal data class SavedLibraryFavorites(val keys: Set<String>, val arrangement: FavoriteArrangement) {
    val seats get() = keys.sorted().map(::FavoriteSeat)
    val shortcuts get() = arrangement.shortcuts.filter { it in keys }.map(::FavoriteSeat)
    fun category(seat: FavoriteSeat): String? = arrangement.categoryBySeat[seat.key]?.takeIf { it in arrangement.categories }
}

/**
 * [KEY_FAVORITES] 保持原有集合格式。没有分类记录的旧收藏直接归入「未分类」。
 * 更早的版本只保存座号，原区域无法推断，仍按旧规则在每个区域显示星标；
 * 只有用户确认具体区域后才替换成带区域的收藏。
 */
object LibraryFavorites {
    private const val PREF_NAME = "library_favorites"
    private const val KEY_FAVORITES = "favorite_seats"
    private const val KEY_ARRANGEMENT = "favorite_arrangement_v1"
    private val json = Json { ignoreUnknownKeys = true }

    private fun store(demo: Boolean) = keyValueStore(if (demo) "${PREF_NAME}_demo" else PREF_NAME)

    fun all(demo: Boolean = false): Set<String> = store(demo).getStringSet(KEY_FAVORITES).orEmpty()

    fun inArea(saved: Set<String>, areaCode: String): Set<String> = saved.mapNotNullTo(mutableSetOf()) { entry ->
        val seat = FavoriteSeat(entry)
        seat.seatId.takeIf { seat.areaCode == null || seat.areaCode == areaCode }
    }

    fun toggle(areaCode: String, seatId: String, demo: Boolean = false): Set<String> =
        toggle(areaCode, seatId, location = null, demo = demo).keys

    internal fun read(demo: Boolean): SavedLibraryFavorites {
        val keys = all(demo)
        val arrangement = store(demo).getString(KEY_ARRANGEMENT)?.let { encoded ->
            runCatching { json.decodeFromString<FavoriteArrangement>(encoded) }.getOrNull()
        } ?: FavoriteArrangement()
        return SavedLibraryFavorites(
            keys,
            arrangement.copy(
                categoryBySeat = arrangement.categoryBySeat.filterKeys { it in keys },
                shortcuts = arrangement.shortcuts.filter { it in keys }.distinct(),
                locations = arrangement.locations.filterKeys { it in keys },
            ),
        )
    }

    internal fun toggle(areaCode: String, seatId: String, location: FavoriteLocation?, demo: Boolean): SavedLibraryFavorites {
        val current = read(demo)
        val key = "$areaCode|$seatId"
        if (key in current.keys || seatId in current.keys) {
            return save(demo, current.keys - key - seatId, current.arrangement.withoutSeat(key).withoutSeat(seatId))
        }
        val locations = current.arrangement.locations
        return save(demo, current.keys + key, current.arrangement.copy(
            locations = if (location == null) locations else locations + (key to location),
        ))
    }

    internal fun remove(seat: FavoriteSeat, demo: Boolean): SavedLibraryFavorites {
        val current = read(demo)
        return save(demo, current.keys - seat.key, current.arrangement.withoutSeat(seat.key))
    }

    internal fun linkLegacy(seat: FavoriteSeat, areaCode: String, location: FavoriteLocation, demo: Boolean): SavedLibraryFavorites {
        val current = read(demo)
        if (seat.areaCode != null || seat.key !in current.keys) return current
        val key = "$areaCode|${seat.seatId}"
        val category = current.arrangement.categoryBySeat[key] ?: current.category(seat)
        val arrangement = current.arrangement.withoutSeat(seat.key)
        return save(demo, current.keys - seat.key + key, arrangement.copy(
            categoryBySeat = if (category == null) arrangement.categoryBySeat else arrangement.categoryBySeat + (key to category),
            locations = arrangement.locations + (key to location),
        ))
    }

    internal fun update(demo: Boolean, change: (SavedLibraryFavorites) -> FavoriteArrangement): SavedLibraryFavorites {
        val current = read(demo)
        return save(demo, current.keys, change(current))
    }

    private fun save(demo: Boolean, keys: Set<String>, arrangement: FavoriteArrangement): SavedLibraryFavorites {
        val prefs = store(demo)
        if (keys != all(demo)) prefs.putStringSet(KEY_FAVORITES, keys)
        val encoded = json.encodeToString(arrangement)
        if (encoded != prefs.getString(KEY_ARRANGEMENT)) prefs.putString(KEY_ARRANGEMENT, encoded)
        return SavedLibraryFavorites(keys, arrangement)
    }
}
