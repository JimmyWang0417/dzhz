package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.heroart.HeroPixelBackground
import com.xjtu.toolbox.ui.heroart.HeroForestBackground
import com.xjtu.toolbox.ui.heroart.LiquidBackground
import com.xjtu.toolbox.ui.heroart.LiquidMood
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.singletonState
import io.github.dzhz.ui.background.HeroFrame
import io.github.dzhz.ui.head.HeadImage
import io.github.dzhz.ui.skin.SkinHero
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.heroart.LiquidColors
import com.xjtu.toolbox.ui.heroart.LiquidPalettes
import kotlinx.datetime.LocalDateTime

/** 首页量到的 [HeroFrame]；设置页里的弹窗拿不到首页，从这里读。 */
object HeroFrames {
    var current by singletonState { mutableStateOf(HeroFrame.Phone) }
}

/** 设置里选的头图换成组件库认的那种；[skin] 有值时用主题自带的那张。 */
@Composable
fun rememberHeadImage(appearance: HeroAppearance, skin: SkinHero?, nextStartAt: LocalDateTime?, examSoon: Boolean): HeadImage {
    val primary = DzhzTheme.colors.accent
    val dark = LocalIsDarkTheme.current
    return remember(appearance, skin, nextStartAt, examSoon, primary, dark) {
        when {
            skin != null -> HeadImage.Skin(skin)
            appearance.background == "none" -> HeadImage.None
            appearance.background == "solid" -> HeadImage.Solid(appearance.solidColorOn(primary))
            appearance.background == "forest" -> HeadImage.Drawn("forest") { HeroForestBackground() }
            appearance.background == "pixel" -> HeadImage.Drawn("pixel", moving = true, shade = 0.7f) { animated -> HeroPixelBackground(animated = animated) }
            appearance.background == "custom" -> HeadImage.Photo(appearance.imageData, appearance.imageBlur, appearance.imageBrightness)
            else -> {
                val now = nowOnCampus()
                val mood = appearance.applyTo(LiquidMood.at(now, primary, dark, tensionOf(now, nextStartAt, examSoon)), primary)
                HeadImage.Drawn(mood, moving = true) { animated ->
                    LiquidBackground(mood.colors, seed = mood.seed, speed = mood.speed, crease = mood.crease, animated = mood.animated && animated)
                }
            }
        }
    }
}

/** 手头的事有多急：下一项一刻钟内开始算 1，三小时外算 0；有临近的考试再紧一档。 */
private fun tensionOf(now: LocalDateTime, nextStartAt: LocalDateTime?, examSoon: Boolean): Float {
    val minutes = nextStartAt?.takeIf { it.date == now.date }?.let { (it.hour - now.hour) * 60 + it.minute - now.minute }
    val rush = minutes?.let { 1f - ((it - 15) / 165f).coerceIn(0f, 1f) } ?: 0f
    return (rush + if (examSoon) 0.3f else 0f).coerceIn(0f, 1f)
}

/**
 * 用户显式选过的项盖过自动结果，`auto` 的保持自动。
 *
 * @param primary 主题色：`palette = custom` 但没挑过色时（`colorHex` 空串）液体配色跟着它走
 */
internal fun HeroAppearance.applyTo(automatic: LiquidMood, primary: Color = automatic.colors.mid): LiquidMood {
    val colors = when (palette) {
        // 午夜蓝是原版头卡那组手工调好的三色，白字按它校过，不再压暗
        "midnight" -> LiquidPalettes.ClassicMidnight
        "orchid" -> LiquidMood.readable(LiquidPalettes.Orchid)
        "blossom" -> LiquidMood.readable(LiquidPalettes.Blossom)
        "lagoon" -> LiquidMood.readable(LiquidPalettes.Lagoon)
        "honey" -> LiquidMood.readable(LiquidPalettes.Honey)
        "custom" -> solidColorOn(primary).let { LiquidMood.readable(LiquidColors(lerp(it, Color.Black, 0.7f), it, lerp(it, Color.White, 0.6f))) }
        else -> automatic.colors
    }
    return automatic.copy(
        colors = colors,
        seed = if (seed < 0) automatic.seed else seed / 100f,
        speed = when (motion) {
            "gentle" -> 0.35f
            "flowing" -> 0.85f
            "lively" -> 1.6f
            else -> automatic.speed
        },
        crease = when (motion) {
            "gentle" -> 0.25f
            "flowing" -> 0.65f
            "lively" -> 1.25f
            else -> automatic.crease
        },
        animated = motion != "still",
    )
}
