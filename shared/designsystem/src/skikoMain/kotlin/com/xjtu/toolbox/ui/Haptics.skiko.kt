package com.xjtu.toolbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.defaultSkikoWindow

/** 静音由系统和原生窗口自己管，这里只看设置。 */
@Composable
internal actual fun rememberHapticsAllowed(): () -> Boolean = HapticsPrefs::isEnabled

@Composable
actual fun rememberHaptics(): HapticsController {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow()
    return remember(window) {
        object : SemanticHaptics() {
            override fun play(feel: HapticFeel) {
                // 静音模式由原生窗口在播放前检查。
                if (window != null && HapticsPrefs.isEnabled()) window.haptic(feel)
            }
        }
    }
}
