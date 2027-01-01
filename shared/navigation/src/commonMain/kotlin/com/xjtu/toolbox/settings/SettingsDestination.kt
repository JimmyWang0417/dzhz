package com.xjtu.toolbox.settings

import kotlinx.coroutines.flow.MutableStateFlow

enum class SettingsDestination {
    AGENT_MODEL, DATA_PRIVACY;

    companion object {
        val pending = MutableStateFlow<SettingsDestination?>(null)
    }
}
