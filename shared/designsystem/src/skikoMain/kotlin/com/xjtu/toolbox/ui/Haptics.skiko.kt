package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.LocalSkikoWindow

@Composable
actual fun rememberHaptics(): HapticsController {
    val window = LocalSkikoWindow.current
    return remember(window) {
        object : SemanticHaptics() {
            override fun play(feel: HapticFeel) {
                // Silent mode is checked by the native window before playback.
                if (window != null && HapticsPrefs.isEnabled()) window.haptic(feel)
            }
        }
    }
}
