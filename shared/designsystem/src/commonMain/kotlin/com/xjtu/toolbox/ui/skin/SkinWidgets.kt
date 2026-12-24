package com.xjtu.toolbox.ui.skin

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

/**
 * 主题头图。[cardTop] 是大卡上沿在图里的高度：主体站在那里，下巴埋进卡片后面 [SkinHero.sink]。
 */
@Composable
fun SkinHeroPicture(hero: SkinHero, dark: Boolean, cardTop: () -> Float, modifier: Modifier = Modifier) {
    Spacer(
        modifier.drawBehind {
            drawRect(Brush.verticalGradient(if (dark) hero.skyDark else hero.sky))
            (if (dark) hero.patternDark else hero.pattern)?.let { drawPattern(it) }
            val art = if (dark) hero.subjectDark else hero.subject
            // 深浅两张画布大小不同（夜里多了 z），按同一比例画，猫头才一样大
            val s = hero.subjectWidth.toPx() / hero.subject.box.width
            val w = art.box.width * s
            val left = size.width - hero.subjectEnd.toPx() + art.box.left * s
            val bottom = cardTop() + hero.sink.toPx()
            // 只画露在卡片上面的那截：埋进去的部分隔着玻璃会糊成一团色块，像污渍
            clipRect(bottom = cardTop().coerceAtLeast(0f)) {
                drawSkinArt(art, Offset(left, bottom - art.box.height * s), w)
            }
        },
    )
}

/** 主题的整屏背景。内容不动，录成一张纹理反复贴，滚动和切页时不重画那些路径。 */
@Composable
fun SkinWallpaperPicture(wallpaper: SkinWallpaper, modifier: Modifier = Modifier) {
    val tone = LocalSkinTone.current ?: return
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
