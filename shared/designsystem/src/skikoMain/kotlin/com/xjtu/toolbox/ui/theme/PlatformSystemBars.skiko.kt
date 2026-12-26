package com.xjtu.toolbox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.defaultSkikoWindow

@Composable
actual fun PlatformSystemBars(darkTheme: Boolean) {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow() ?: return
    LaunchedEffect(window, darkTheme) { window.setSystemBars(darkTheme) }
}

@Composable
actual fun LightStatusBarIcons(light: Boolean) {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow() ?: return
    DisposableEffect(window, light) {
        window.setLightStatusBarIcons(light)
        onDispose { window.setLightStatusBarIcons(null) }
    }
}
