package com.xjtu.toolbox.ui.components

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalWindowInfo
import com.xjtu.toolbox.ui.theme.contrast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * 壁纸上的字怎么保证看得清：只有一条规矩——壁纸上盖一层主题底色，盖到正文字色够 4.5:1 为止。
 * 字、图标、状态栏一律照主题走，任何地方都不按壁纸换色。
 *
 * 每张壁纸量出一个「最多能露几成」的上限，设置里的不透明度滑条顶到它为止。
 * 上限深浅两套主题各算一遍、取更严的：同一张图只有一个上限，换主题不变。
 */

/** 这张壁纸的不透明度上限（百分比）。量出来之前先按 [LIMIT_DEFAULT]，同一张图量过一次就记住。 */
@Composable
fun rememberWallpaperOpacityLimit(image: String): Int {
    val frost = rememberFrostedImage(image)
    val window = LocalWindowInfo.current.containerSize
    val aspect = if (window.height > 0) window.width.toFloat() / window.height else 0.5f
    val key = image.hashCode() * 31 + image.length
    var limit by remember(key) { mutableIntStateOf(limitCache[key] ?: LIMIT_DEFAULT) }
    LaunchedEffect(frost, aspect) {
        val source = frost ?: return@LaunchedEffect
        val measured = withContext(Dispatchers.Default) { measureOpacityLimit(source, aspect) }
        limitCache[key] = measured
        limit = measured
    }
    return limit
}

/**
 * 壁纸上要盖多浓的主题底色：[opacity] 是用户调的不透明度，超过这张图的上限按上限算。
 * 返回值在绘制时读；上限量出来时缓慢过渡，拖滑条时立刻跟手。
 */
@Composable
fun rememberWallpaperCover(image: String, opacity: Int): () -> Float {
    val limit by animateIntAsState(rememberWallpaperOpacityLimit(image), tween(240), label = "wallpaperLimit")
    val shown by androidx.compose.runtime.rememberUpdatedState(opacity)
    return remember { { 1f - minOf(shown, limit) / 100f } }
}

/**
 * 主题自带的背景图要盖多浓：底色和字色都是主题自己的，按最淡的那档字（[ink] 传说明文字的颜色）算。
 * 没有滑条可调，所以不留下限，图太花就盖得很厚。
 */
@Composable
internal fun rememberSkinWallpaperCover(image: String, surface: Color, ink: Color): () -> Float {
    val frost = rememberFrostedImage(image)
    val window = LocalWindowInfo.current.containerSize
    val aspect = if (window.height > 0) window.width.toFloat() / window.height else 0.5f
    var limit by remember(image, surface, ink) { mutableIntStateOf(SKIN_LIMIT_DEFAULT) }
    LaunchedEffect(frost, aspect, surface, ink) {
        val source = frost ?: return@LaunchedEffect
        limit = withContext(Dispatchers.Default) { measureOpacityLimit(source, aspect, listOf(surface to ink), floor = 8) }
    }
    val shown = animateIntAsState(limit, tween(240), label = "skinWallpaperLimit")
    return remember { { 1f - shown.value / 100f } }
}

/** 屏幕上露出的那块壁纸，九成的位置上深浅两套正文都够 [TEXT_CONTRAST]，壁纸最多能留几成。 */
internal fun measureOpacityLimit(
    frost: ImageBitmap,
    viewAspect: Float,
    themes: List<Pair<Color, Color>> = THEMES,
    floor: Int = LIMIT_FLOOR,
): Int {
    val pixels = runCatching { frost.toPixelMap() }.getOrNull() ?: return LIMIT_DEFAULT
    // 壁纸按 Crop 铺满屏幕：只看露出来的中间那块
    val imageAspect = pixels.width.toFloat() / pixels.height
    val (w, h) = if (imageAspect > viewAspect) {
        (pixels.height * viewAspect).roundToInt().coerceAtLeast(1) to pixels.height
    } else {
        pixels.width to (pixels.width / viewAspect).roundToInt().coerceAtLeast(1)
    }
    val x0 = (pixels.width - w) / 2
    val y0 = (pixels.height - h) / 2
    val cover = themes.maxOf { (surface, ink) ->
        val needs = FloatArray(w * h) { i -> coverNeeded(pixels[x0 + i % w, y0 + i / w], surface, ink) }
        needs.sort()
        needs[((needs.size - 1) * 0.9f).roundToInt()]
    }
    return ((1f - cover) * 100f).toInt().coerceIn(floor, 100)
}

/** 这一格要盖多浓的 [surface]，[ink] 压在上面才够 [TEXT_CONTRAST]。 */
private fun coverNeeded(pixel: Color, surface: Color, ink: Color): Float {
    if (contrast(pixel, ink) >= TEXT_CONTRAST) return 0f
    var lo = 0f
    var hi = 1f
    repeat(8) {
        val mid = (lo + hi) / 2f
        if (contrast(lerp(pixel, surface, mid), ink) >= TEXT_CONTRAST) hi = mid else lo = mid
    }
    return hi
}

/** 浅色、深色两套的页面底色与正文色。深色底取取色主题里偏亮的那一档，按它算不会算少。 */
private val THEMES = listOf(Color(0xFFF0F1F2) to Color.Black, Color(0xFF141414) to Color.White)

private val limitCache = HashMap<Int, Int>()

/** 正文按 WCAG AA。 */
private const val TEXT_CONTRAST = 4.5f

/** 照片壁纸量出来多在这附近：没量完时先按它盖，量完再过渡过去，不会猛地一跳。 */
private const val LIMIT_DEFAULT = 50

/** 主题背景图量完之前按盖得较厚算：先看得清字，再慢慢露出图。 */
private const val SKIN_LIMIT_DEFAULT = 25

/** 上限的下限：滑条总得留出可调的一段。 */
private const val LIMIT_FLOOR = 30
