package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.keyValueStore

/** Both mobile hosts use the original first-entry preference. */
class LmsFeatureHint {
    private val preferences = keyValueStore("feature_hints")

    val shouldShow: Boolean get() = !preferences.getBoolean("lms_hint_shown", false)

    fun acknowledge() {
        preferences.putBoolean("lms_hint_shown", true)
    }
}
