package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.keyValueStore

/**
 * 插件页自己的偏好：在线市场的「索引地址」，留空就用默认市场。
 *
 * 单独一份存储，不放进 App 的设置：插件是可选功能，清掉它不该牵连主设置。存储名和键名沿用安卓旧版的，改了会丢用户填过的地址。
 */
object PluginCatalogSettings {
    const val DEFAULT_INDEX_URL = "https://dzhz.top/plugin-market.json"
    private const val KEY = "index_url"
    private val prefs get() = keyValueStore("plugin_settings")
    var url: String
        get() = prefs.getString(KEY).orEmpty().ifBlank { DEFAULT_INDEX_URL }
        set(value) = prefs.putString(KEY, value.trim())
}
