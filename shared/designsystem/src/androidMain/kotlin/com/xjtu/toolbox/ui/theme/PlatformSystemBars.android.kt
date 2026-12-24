package com.xjtu.toolbox.ui.theme

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Composable
actual fun PlatformSystemBars(darkTheme: Boolean) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

@Composable
actual fun LightStatusBarIcons(light: Boolean) {
    val view = LocalView.current
    val dark = LocalIsDarkTheme.current
    if (view.isInEditMode) return
    // 离开时按那一刻的明暗还原：停在首页时系统可能刚转了深色，写死的话图标会变黑、看不见
    val nowDark by rememberUpdatedState(dark)
    DisposableEffect(view, light, dark) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (light) controller?.isAppearanceLightStatusBars = false
        onDispose { if (light) controller?.isAppearanceLightStatusBars = !nowDark }
    }
}
