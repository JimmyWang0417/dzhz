package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.compositionLocalOf

/** 这台设备能不能拿到系统壁纸（设置里要不要给「系统壁纸」这一项）。 */
val LocalSystemWallpaperAvailable = compositionLocalOf { false }

/** 窗口透出系统壁纸时，触摸事件要不要自己转给壁纸（老系统）。 */
val LocalLegacyWallpaperTouch = compositionLocalOf { false }
