package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.SkinHero
import com.xjtu.toolbox.ui.skin.SkinHeroBackground
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 头图上的字色：主题自带的头图和「无」照主题走，其余看头图自己有多亮。 */
@Composable
fun heroInk(appearance: HeroAppearance, skin: SkinHero?): Color {
    val tone = LocalSkinTone.current
    return when {
        skin != null && skin.lightText -> Color.White
        skin != null && tone != null -> tone.ink
        appearance.background == "none" -> MiuixTheme.colorScheme.onSurface
        else -> appearance.contentColorOn(MiuixTheme.colorScheme.primary)
    }
}

/**
 * 头图本身，连同承字的暗色罩。首页和「首页头图」里的预览都用它，两处始终同款。
 *
 * [skin] 有值时画主题自带的那张；站在大卡上的主体不在这里，它跟着大卡走（见 `skinHeroSubject`）。
 */
@Composable
fun HeroPicture(
    appearance: HeroAppearance,
    mood: LiquidMood,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    skin: SkinHero? = null,
) = Box(modifier) {
    val fill = Modifier.matchParentSize()
    if (skin != null) {
        SkinHeroBackground(skin, LocalIsDarkTheme.current, fill)
        if (skin.lightText) Box(fill.background(CustomScrim))
        return@Box
    }
    val scrim = when (appearance.background) {
        // 不要头图：整页背景直接露出来
        "none" -> return@Box
        "solid" -> {
            Box(fill.background(appearance.solidColorOn(MiuixTheme.colorScheme.primary)))
            return@Box
        }
        "forest" -> {
            HeroForestBackground(fill)
            ForestScrim
        }
        "pixel" -> {
            HeroPixelBackground(fill, animated = animated)
            PixelScrim
        }
        "custom" -> {
            HeroCustomBackground(
                imageData = appearance.imageData, modifier = fill,
                blur = appearance.imageBlur, brightness = appearance.imageBrightness,
                // 头部高矮随待办行数变：矮的时候少掉的是本来就淡没了的底部
                alignment = Alignment.TopCenter,
            )
            CustomScrim
        }
        else -> {
            LiquidBackground(
                colors = mood.colors, seed = mood.seed, speed = mood.speed, crease = mood.crease,
                animated = mood.animated && animated, modifier = fill,
            )
            LiquidScrim
        }
    }
    Box(fill.background(scrim))
}

/**
 * 承托白字的暗色罩：[top] 压住状态栏和问好，[middle] 是大卡背后（大卡自己有玻璃），[title] 压住第一组的标题。
 * 再往下头图自己在淡出，罩子跟着收掉，不然浅色页面上会留一片灰。
 */
private fun heroScrim(top: Float, middle: Float, title: Float): Brush = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = top),
    0.4f to Color.Black.copy(alpha = middle),
    0.6f to Color.Black.copy(alpha = title),
    0.72f to Color.Black.copy(alpha = title),
    0.92f to Color.Transparent,
)

private val LiquidScrim = heroScrim(top = 0.34f, middle = 0.22f, title = 0.28f)
private val ForestScrim = heroScrim(top = 0.30f, middle = 0.18f, title = 0.30f)
private val PixelScrim = heroScrim(top = 0.22f, middle = 0.12f, title = 0.20f)
private val CustomScrim = heroScrim(top = 0.30f, middle = 0.18f, title = 0.26f)
