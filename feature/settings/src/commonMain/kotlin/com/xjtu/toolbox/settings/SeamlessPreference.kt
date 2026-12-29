package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import io.github.dzhz.ui.lists.SwitchPreference
import androidx.compose.material.icons.filled.Animation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/** The system protocol is optional. An unsupported device still uses the shared Compose transition. */
internal data class SeamlessPreferenceState(val protocol: Int, val selected: Boolean) {
    val supported get() = protocol > 0
    val checked get() = supported && selected
}

@Composable
internal fun SeamlessPreference(store: SettingsStore, protocol: Int) {
    val strings = SettingsStrings.current
    var selected by remember(store) { mutableStateOf(store.seamlessTransition) }
    val state = SeamlessPreferenceState(protocol, selected)
    SwitchPreference(
        title = strings.seamlessTitle,
        summary = if (state.supported) {
            strings.seamlessSupportedSummary
        } else {
            strings.seamlessUnsupportedSummary
        },
        checked = state.checked,
        enabled = state.supported,
        startAction = { SettingsIcon(Icons.Default.Animation, SettingsColors.Purple) },
        onCheckedChange = { v ->
            if (state.supported) {
                store.seamlessTransition = v
                selected = v
            }
        },
    )
}
