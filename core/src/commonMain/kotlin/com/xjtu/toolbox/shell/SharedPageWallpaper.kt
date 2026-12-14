package com.xjtu.toolbox.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.home.HomeLayoutRevision as CardLayoutRevision
import com.xjtu.toolbox.home.HomeLayoutStore
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import com.xjtu.toolbox.ui.components.LocalLegacyWallpaperTouch
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.PageWallpaper

@Composable
fun rememberSharedPageWallpaper(): PageWallpaper? {
    val settings = remember { SettingsStore() }
    val systemAvailable = LocalSystemWallpaperAvailable.current
    val layout = remember { HomeLayoutStore() }
    return remember(HomeLayoutRevision.current, CardLayoutRevision.current, systemAvailable) {
        if (!settings.shareHomeWallpaper) return@remember null
        when (settings.homeBackground) {
            "image" -> settings.homeWallpaperImage.takeIf { it.isNotEmpty() }?.let {
                PageWallpaper(it, settings.homeWallpaperBlur, cardRefraction = layout.liquidRefraction, imageOpacity = layout.backgroundOpacity)
            }
            "system" -> PageWallpaper(image = "", blur = 0, system = true).takeIf { systemAvailable }
            else -> null
        }
    }
}

@Composable
fun PageWallpaper?.forRoute(route: AppRoute?): PageWallpaper? {
    val legacyTouch = LocalLegacyWallpaperTouch.current
    return takeIf {
        route?.usesSharedPageWallpaper() != false &&
            !(legacyTouch && it?.system == true && route == AppRoute.Accounts)
    }?.let { if (route == null) it else it.copy(depth = route.wallpaperDepth()) }
}

/**
 * 这一页在第几层：壁纸按它逐层退后（更淡、更糊），停下来时一眼看得出自己在哪一层。
 *
 * 层级是页面自己的属性，不是「点了几次进来的」：独立的功能不管从首页进还是从别的页面抄近道进
 * （校园卡顶栏的加餐券），都是 1；只有离开上一页就不成立的页面（某门课的内容、某条通知的正文）才是 2。
 */
fun AppRoute.wallpaperDepth(): Int = when (this) {
    AppRoute.Main -> 0
    is AppRoute.Lms -> if (courseId != null) 2 else 1
    is AppRoute.CommunityPost, is AppRoute.NoticeDetail,
    is AppRoute.Plugin, is AppRoute.PluginWeb, is AppRoute.PluginTools, is AppRoute.PluginDetail,
    AppRoute.Match -> 2
    else -> 1
}

fun AppRoute.usesSharedPageWallpaper(): Boolean = when (this) {
    AppRoute.Main, is AppRoute.Browser, is AppRoute.Jiaocai1Reader,
    AppRoute.QrScan, AppRoute.TermReport, AppRoute.Game2048, AppRoute.GameMerge,
    AppRoute.GameBlocks, AppRoute.GameHop, AppRoute.GameGomoku, AppRoute.GameGo,
    AppRoute.GameXiangqi -> false
    else -> true
}
