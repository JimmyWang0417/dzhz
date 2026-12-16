package com.xjtu.toolbox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.xjtu.toolbox.harmony.Host

@Composable
actual fun PlatformSystemBars(darkTheme: Boolean) {
    LaunchedEffect(darkTheme) { Host.post("deviceBars", if (darkTheme) "dark" else "light") }
}
