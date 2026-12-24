package com.xjtu.toolbox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle

/**
 * iOS：状态栏明暗跟窗口的 `overrideUserInterfaceStyle` 走，让 App 内主题与状态栏文字颜色一致
 * （App 主题与系统深浅色不同步时，默认样式会出现深底黑字）。
 */
@Composable
actual fun PlatformSystemBars(darkTheme: Boolean) {
    SideEffect {
        UIApplication.sharedApplication.keyWindow?.overrideUserInterfaceStyle =
            if (darkTheme) UIUserInterfaceStyle.UIUserInterfaceStyleDark else UIUserInterfaceStyle.UIUserInterfaceStyleLight
    }
}

/** 改窗口的明暗会连主题一起翻，单改状态栏文字要动视图控制器，先不做。 */
@Composable
actual fun LightStatusBarIcons(light: Boolean) = Unit
