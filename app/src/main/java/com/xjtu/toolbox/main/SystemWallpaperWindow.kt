package com.xjtu.toolbox.main

import android.graphics.PixelFormat
import android.os.Build
import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.LocalLegacyWallpaperTouch
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperShowing

@Composable
internal fun SystemWallpaperWindow(content: @Composable () -> Unit) {
    val showing = remember { mutableStateOf(false) }
    CompositionLocalProvider(
        LocalSystemWallpaperAvailable provides true,
        LocalSystemWallpaperShowing provides showing,
        LocalLegacyWallpaperTouch provides (Build.VERSION.SDK_INT < 34),
    ) {
        // 窗口是运行中才改成半透明格式的，渲染器仍按不透明窗口处理、每帧不清缓冲区：半透明的地方
        // 会一直叠着前几帧的残留（内容一动就拖影，叠久了壁纸也被糊死）。透壁纸时每帧先自己清一遍
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (showing.value) drawRect(Color.Black, blendMode = BlendMode.Clear)
            },
        ) { content() }
    }
}

@Composable
internal fun ApplySystemWallpaper(window: Window, pageUsesWallpaper: Boolean) {
    val settings = remember { SettingsStore() }
    val systemMode = remember(HomeLayoutRevision.current) { settings.homeBackground == "system" }
    val useWallpaper = systemMode && pageUsesWallpaper
    val showing = LocalSystemWallpaperShowing.current as? MutableState<Boolean>
    DisposableEffect(window, useWallpaper) {
        val decor = window.decorView
        val background = decor.background
        val format = window.attributes.format
        if (useWallpaper) {
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setFormat(PixelFormat.TRANSLUCENT)
            if (Build.VERSION.SDK_INT >= 34) {
                window.attributes = window.attributes.apply { setWallpaperTouchEventsEnabled(false) }
            }
            window.addFlags(FLAG_SHOW_WALLPAPER)
            showing?.value = true
        }
        onDispose {
            if (useWallpaper) {
                showing?.value = false
                window.clearFlags(FLAG_SHOW_WALLPAPER)
                window.setFormat(format)
                window.setBackgroundDrawable(background)
            }
        }
    }
}
