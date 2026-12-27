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
import io.github.dzhz.ui.background.PageWallpaper
import com.xjtu.toolbox.ui.skin.AppSkins

@Composable
fun rememberSharedPageWallpaper(): PageWallpaper? {
    val settings = remember { SettingsStore() }
    val systemAvailable = LocalSystemWallpaperAvailable.current
    val layout = remember { HomeLayoutStore() }
    val skin = AppSkins.current?.look?.wallpaper
    val own = remember(HomeLayoutRevision.current, CardLayoutRevision.current, systemAvailable) {
        if (!settings.shareHomeWallpaper) return@remember null
        when (settings.homeBackground) {
            "image" -> settings.homeWallpaperImage.takeIf { it.isNotEmpty() }?.let {
                PageWallpaper(it, settings.homeWallpaperBlur, cardRefraction = layout.liquidRefraction, imageOpacity = layout.backgroundOpacity)
            }
            "system" -> PageWallpaper(image = "", blur = 0, system = true).takeIf { systemAvailable }
            else -> null
        }
    }
    // 用户自己的壁纸没铺到这一页时，底下是主题的那张
    return own ?: remember(skin) { skin?.let { PageWallpaper(image = "", blur = 0, skin = it) } }
}

/** [onBar]：这一页是底栏上的一格，和首页同在 0 层，不按 [wallpaperDepth] 退后。 */
@Composable
fun PageWallpaper?.forRoute(route: AppRoute?, onBar: Boolean = false): PageWallpaper? {
    val legacyTouch = LocalLegacyWallpaperTouch.current
    return takeIf {
        route?.usesSharedPageWallpaper() != false &&
            !(legacyTouch && it?.system == true && route == AppRoute.Accounts)
    }?.let { if (route == null || onBar) it else it.copy(depth = route.wallpaperDepth()) }
}

/**
 * 这一页压栈打开时在第几层：壁纸按它逐层退后（更淡、更糊），停下来时一眼看得出自己在哪一层。
 * 底栏上的页和首页一样是 0 层（见 [forRoute] 的 onBar），这里只管压栈打开的页。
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
