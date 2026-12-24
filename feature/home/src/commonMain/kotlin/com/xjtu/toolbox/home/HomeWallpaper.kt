package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import com.xjtu.toolbox.ui.components.rememberWallpaperCover
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.SkinWallpaperPicture
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 整页壁纸：没选图时是主题色铺开的大渐变（很浅，正文和底栏照常清楚）；选了图就铺图片，
 * 上面盖主题底色，盖到正文看得清为止（见 WallpaperCover）。
 *
 * 只有经典分类卡这一屏用它。
 */
@Composable
internal fun HomeWallpaper(
    mode: String,
    imageData: String,
    modifier: Modifier = Modifier,
    blur: Int = 0,
    /** 用户调的壁纸不透明度（百分比）；超过这张图的上限按上限算。 */
    opacity: Int = 100,
) {
    val dark = LocalIsDarkTheme.current
    val surface = MiuixTheme.colorScheme.surface
    val primary = MiuixTheme.colorScheme.primary
    Box(modifier) {
        if (mode == "system" && LocalSystemWallpaperAvailable.current) {
            Box(Modifier.matchParentSize().background(surface.copy(alpha = 0.80f)))
        } else if (mode == "solid" || mode == "system") {
            // 主题色底就是页面底色本身（浅 #F0F1F2 / 深 #000000），不再混一档主题色，
            // 这样经典分类卡和卡片组两种布局的「主题色」背景与其余页面完全一致。
            Box(Modifier.matchParentSize().background(surface))
            AppSkins.current?.wallpaper?.let { SkinWallpaperPicture(it, Modifier.matchParentSize()) }
        } else if (imageData.isNotEmpty()) {
            HeroCustomBackground(
                imageData = imageData,
                modifier = Modifier.matchParentSize(),
                blur = blur,
            )
            val cover = rememberWallpaperCover(imageData, opacity)
            Spacer(Modifier.matchParentSize().drawBehind { drawRect(surface, alpha = cover()) })
        } else {
            Box(
                Modifier.matchParentSize().background(
                    Brush.linearGradient(
                        listOf(
                            lerp(surface, primary, if (dark) 0.30f else 0.22f),
                            lerp(surface, primary, if (dark) 0.18f else 0.10f),
                            lerp(surface, primary, if (dark) 0.08f else 0.04f),
                            surface,
                        ),
                        start = Offset.Zero,
                        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                    ),
                ),
            )
        }
    }
}
