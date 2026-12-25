package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/** Pure-KMP persistence and validation for HarmonyOS dynamic launcher shortcuts. */
internal object LauncherShortcutPreferences {
    const val STORE_NAME = "harmony_launcher_shortcuts"
    const val SELECTED_KEY = "selected_route_ids"
    const val MAX_COUNT = 4
    private val ROUTE_ID_PATTERN = Regex("[a-z_]{1,32}")

    val defaultIds: List<String> = AppServices.launcherDefaults.map { it.route.id }

    fun candidates(catalog: List<AppService> = AppServices.all): List<AppService> =
        catalog.filter { it.route.id.matches(ROUTE_ID_PATTERN) && it.route != AppRoute.SchoolLinks }

    fun sanitize(rawIds: List<String>, catalog: List<AppService> = candidates()): List<String> {
        val allowed = catalog.mapTo(HashSet()) { it.route.id }
        val filtered = rawIds.map(String::trim).filter { it in allowed }.distinct().take(MAX_COUNT)
        return filtered.ifEmpty { defaultIds.filter { it in allowed }.take(MAX_COUNT) }
    }

    fun selectedIds(
        store: KeyValueStore = keyValueStore(STORE_NAME),
        catalog: List<AppService> = candidates(),
    ): List<String> {
        val saved = store.getString(SELECTED_KEY) ?: return defaultIds.filter { id ->
            catalog.any { it.route.id == id }
        }.take(MAX_COUNT)
        return sanitize(saved.split(','), catalog)
    }

    fun saveIds(
        ids: List<String>,
        store: KeyValueStore = keyValueStore(STORE_NAME),
        catalog: List<AppService> = candidates(),
    ): List<String> {
        val valid = sanitize(ids, catalog)
        store.putString(SELECTED_KEY, valid.joinToString(","))
        return valid
    }

    fun toShortcutIdsCsv(routeIds: List<String>): String =
        sanitize(routeIds).joinToString(",") { "route-$it" }
}
