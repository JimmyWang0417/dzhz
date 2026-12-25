package com.xjtu.toolbox.settings

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/** Read the pre-migration flags without changing them. Acknowledgements use the original app keys. */
class CampusHints(
    private val features: KeyValueStore = keyValueStore("feature_hints"),
    private val legacy: KeyValueStore = keyValueStore("campus_hints"),
) {
    fun showLibraryHint(): Boolean =
        !features.getBoolean("library_hint_shown", false) && !legacy.getBoolean("library", false)

    fun acknowledgeLibrary() = features.putBoolean("library_hint_shown", true)

    fun showRoomTip(settings: SettingsStore, demo: Boolean): Boolean =
        !demo && !settings.hasReadEmptyRoomCdnTip && !legacy.getBoolean("rooms", false)
}
