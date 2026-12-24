package com.xjtu.toolbox.ui.skin

import com.xjtu.toolbox.ui.components.rememberSkinWallpaperCover
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalPageVisible

/** 一张不动的小图，宽度由 [modifier] 给，高按比例。 */
@Composable
fun SkinPicture(art: SkinArt, modifier: Modifier = Modifier) {
    Spacer(modifier.aspectRatio(art.aspect).drawBehind { drawSkinArt(art, Offset.Zero, size.width) })
}

private val Still: State<Float> = mutableFloatStateOf(0f)

/** 主题的加载动画：主体不动，另一张图来回滚。页面看不见时停住，不白要新帧。 */
@Composable
fun SkinLoading(loader: SkinLoader, modifier: Modifier = Modifier) {
    val phase = if (LocalPageVisible.current.value) {
        rememberInfiniteTransition(label = "skinLoader").animateFloat(
            -1f, 1f, infiniteRepeatable(tween(760, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "skinLoaderRoll",
        )
    } else Still
    Spacer(
        modifier.width(96.dp).aspectRatio(loader.still.aspect).drawBehind {
            drawSkinArt(loader.still, Offset.Zero, size.width)
            val s = size.width / loader.still.box.width
            val w = loader.spinWidth * s
            val h = w / loader.spin.aspect
            // 滚过多远就转多少，看着是在滚而不是在滑
            val shift = phase.value * loader.travel * s
            val center = Offset((loader.center.x - loader.still.box.left) * s + shift, (loader.center.y - loader.still.box.top) * s)
            rotate(degrees = shift / (w / 2f) * 57.3f, pivot = center) {
                drawSkinArt(loader.spin, Offset(center.x - w / 2f, center.y - h / 2f), w)
            }
        },
    )
}

/** 主题头图的背景：渐变底加平铺小图案。主体不在这里，见 [skinHeroSubject]。 */
@Composable
fun SkinHeroBackground(hero: SkinHero, dark: Boolean, modifier: Modifier = Modifier) {
    val image = if (dark) hero.imageDark else hero.image
    if (image != null) {
        // 和自选头图一样从顶上对齐：头部高矮会变，少掉的是本来就淡没了的底部
        HeroCustomBackground(image.data, modifier, alignment = Alignment.TopCenter)
        return
    }
    Spacer(
        modifier.drawBehind {
            drawRect(Brush.verticalGradient(if (dark) hero.skyDark else hero.sky))
            (if (dark) hero.patternDark else hero.pattern)?.let { drawPattern(it) }
        },
    )
}

/**
 * 主题头图的主体，站在这个元素（大卡）的上沿往上探。挂在大卡上，卡缩放、滚动、下拉时它自然跟着走。
 * 下巴埋进上沿后面 [SkinHero.sink]，埋进去的部分不画：隔着玻璃会糊成一团色块，像污渍。
 */
fun Modifier.skinHeroSubject(hero: SkinHero?, dark: Boolean): Modifier {
    val base = hero?.subject ?: return this
    return drawSubject(hero, base, if (dark) hero.subjectDark ?: base else base)
}

private fun Modifier.drawSubject(hero: SkinHero, base: SkinArt, art: SkinArt): Modifier = drawBehind {
    // 深浅两张画布大小不同（夜里多了 z），按同一比例画，猫头才一样大
    val s = hero.subjectWidth.toPx() / base.box.width
    val left = size.width - hero.subjectEnd.toPx() + art.box.left * s
    val top = hero.sink.toPx() - art.box.height * s
    val width = art.box.width * s
    clipRect(left, top, left + width, bottom = 0f) { drawSkinArt(art, Offset(left, top), width) }
}

/** 主题的整屏背景。内容不动，录成一张纹理反复贴，滚动和切页时不重画那些路径。 */
@Composable
fun SkinWallpaperPicture(wallpaper: SkinWallpaper, modifier: Modifier = Modifier) {
    val tone = LocalSkinTone.current ?: return
    val image = if (tone.dark) wallpaper.imageDark else wallpaper.image
    if (image != null) {
        // 图是作者随便挑的，正文未必看得清：和用户自选壁纸一样，盖主题底色盖到看得清为止
        val cover = rememberSkinWallpaperCover(image.data, tone.background, tone.summary)
        Box(modifier) {
            HeroCustomBackground(image.data, Modifier.matchParentSize())
            Spacer(Modifier.matchParentSize().drawBehind { drawRect(tone.background, alpha = cover()) })
        }
        return
    }
    Spacer(
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
            (if (tone.dark) wallpaper.patternDark else wallpaper.pattern)?.let {
                drawPattern(it)
                // 到底下那片景之前淡出去，不和云、屋顶叠在一起
                val scene = size.height - (wallpaper.layers.filter { l -> l.at == LayerEdge.FLOOR }.maxOfOrNull { l -> l.lift + l.height } ?: 0f) * density
                if (scene < size.height) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = scene - 70f * density, endY = scene), blendMode = BlendMode.DstIn)
            }
            drawRect(Brush.verticalGradient(if (tone.dark) wallpaper.skyDark else wallpaper.sky), blendMode = BlendMode.DstOver)
            drawWallpaperLayers(wallpaper, tone)
        },
    )
}

private fun DrawScope.drawPattern(p: SkinPattern) {
    val w = p.size.toPx()
    val dx = p.gapX.toPx()
    val dy = p.gapY.toPx()
    var row = 0
    while (row * dy < size.height) {
        var x = -dx / 2f + if (row % 2 == 0) 0f else dx / 2f
        while (x < size.width) {
            drawSkinArt(p.art, Offset(x, row * dy + dy * 0.2f), w)
            x += dx
        }
        row++
    }
}
