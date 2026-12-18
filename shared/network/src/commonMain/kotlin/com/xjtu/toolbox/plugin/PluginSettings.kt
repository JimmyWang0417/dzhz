package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.keyValueStore

/** Preserve the original isolated Android preference name and key on both mobile targets. */
object PluginCatalogSettings {
    const val DEFAULT_INDEX_URL = "https://dzhz.top/plugin-market.json"
    private const val KEY = "index_url"
    private val prefs get() = keyValueStore("plugin_settings")
    var url: String
        get() = prefs.getString(KEY).orEmpty().ifBlank { DEFAULT_INDEX_URL }
        set(value) = prefs.putString(KEY, value.trim())
}
