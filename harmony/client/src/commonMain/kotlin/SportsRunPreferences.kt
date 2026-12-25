package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/** 实时乐跑实验性开关偏好（纯 KMP，可由 JVM 单测注入存储替身）。 */
internal object SportsRunPreferences {
    const val STORE_NAME = "sports_run_preferences"
    const val KEY_BG_LOCATION_BRIDGE = "bg_location_bridge"

    private fun defaultStore(): KeyValueStore = keyValueStore(STORE_NAME)

    fun bgLocationBridgeEnabled(store: KeyValueStore = defaultStore()): Boolean =
        store.getBoolean(KEY_BG_LOCATION_BRIDGE, false)

    fun setBgLocationBridgeEnabled(enabled: Boolean, store: KeyValueStore = defaultStore()) {
        store.putBoolean(KEY_BG_LOCATION_BRIDGE, enabled)
    }
}
