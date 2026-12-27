package com.xjtu.toolbox.home

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.Immutable
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.HomeLayoutRevision as SettingsRevision
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import io.github.dzhz.ui.background.rememberWallpaperCover
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.dzhz.ui.background.HeroCustomBackground
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.skin.SkinWallpaperPicture

/** 首页背景：主题底色、自选图片，或透出系统壁纸。 */
@Immutable
internal class HomeBackground(val mode: String, val image: String, val blur: Int, val opacity: Int) {
    val isPicture: Boolean get() = mode == HomeLayoutStore.BACKGROUND_IMAGE && image.isNotEmpty()
}

@Composable
internal fun rememberHomeBackground(layoutStore: HomeLayoutStore, revision: Int): HomeBackground {
    val settings = remember { SettingsStore() }
    val systemAvailable = LocalSystemWallpaperAvailable.current
    return remember(SettingsRevision.current, revision, systemAvailable) {
        val mode = settings.homeBackground.takeUnless { it == "system" && !systemAvailable } ?: HomeLayoutStore.BACKGROUND_SOLID
        HomeBackground(
            mode,
            // 只有选了图片才去读那串 Base64，完整壁纸能有几百 KB
            image = if (mode == HomeLayoutStore.BACKGROUND_IMAGE) settings.homeWallpaperImage else "",
            blur = settings.homeWallpaperBlur,
            opacity = layoutStore.backgroundOpacity,
        )
    }
}

/** 画首页背景，两种布局共用。图片上盖主题底色，盖到正文看得清为止（见 WallpaperCover）。 */
@Composable
internal fun HomeWallpaper(background: HomeBackground, modifier: Modifier = Modifier) {
    val surface = DzhzTheme.colors.page
    Box(modifier) {
        when {
            background.mode == "system" -> Box(Modifier.matchParentSize().background(surface.copy(alpha = 0.80f)))
            background.isPicture -> {
                HeroCustomBackground(imageData = background.image, modifier = Modifier.matchParentSize(), blur = background.blur)
                val cover = rememberWallpaperCover(background.image, background.opacity)
                Spacer(Modifier.matchParentSize().drawBehind { drawRect(surface, alpha = cover()) })
            }
            else -> {
                Box(Modifier.matchParentSize().background(surface))
                AppSkins.current?.look?.wallpaper?.let { SkinWallpaperPicture(it, Modifier.matchParentSize()) }
            }
        }
    }
}
