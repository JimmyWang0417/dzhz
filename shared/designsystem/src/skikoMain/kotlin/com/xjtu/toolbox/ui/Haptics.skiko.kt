package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.defaultSkikoWindow

@Composable
internal actual fun rememberHapticsAllowed(): () -> Boolean {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow()
    return remember(window) {
        { HapticsPrefs.isEnabled() && window?.isRingerSilent != true }
    }
}

@Composable
actual fun rememberHaptics(): HapticsController {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow()
    return remember(window) {
        object : SemanticHaptics() {
            override fun play(feel: HapticFeel) {
                if (window != null && HapticsPrefs.isEnabled() && !window.isRingerSilent) window.haptic(feel)
            }
        }
    }
}
