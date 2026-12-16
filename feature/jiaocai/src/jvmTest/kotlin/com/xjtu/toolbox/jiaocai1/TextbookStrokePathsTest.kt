package com.xjtu.toolbox.jiaocai1

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class TextbookStrokePathsTest {
    // 纯 jvm 测试里 Compose 的图形实现要等第一个 scene 起来才注册，先起一个空的
    init {
        ImageComposeScene(1, 1).close()
    }

    private fun Path.covers(x: Float, y: Float) = asSkiaPath().contains(x, y)

    /** 真画一遍：NonZero 并集算错时重叠处会被抵消成透明洞，contains 之外再用像素兜底。 */
    private fun renderAlpha(width: Int, height: Int, build: () -> Path): (Int, Int) -> Int {
        lateinit var bitmap: Bitmap
        val scene = ImageComposeScene(width, height, Density(1f)) {
            Canvas(Modifier.fillMaxSize()) { drawPath(build(), Color.Black) }
        }
        try {
            bitmap = Bitmap.makeFromImage(scene.render())
        } finally {
            scene.close()
        }
        return { x, y -> bitmap.getColor(x, y) ushr 24 }
    }

    @Test
    fun pressureOutlineFillsTheUnionOfDotsAndSegments() {
        // 来回折返的急弯：梯形与圆大面积重叠，绕向不一致的话重叠处会被 NonZero 抵消成洞
        val points = listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(10f, 4f), Offset(100f, 8f))
        val path = pressureStrokeOutline(points, listOf(3f, 5f, 5f, 3f))

        assertTrue(path.covers(50f, 0f), "first segment body")
        assertTrue(path.covers(100f, 0f), "sharp joint")
        assertTrue(path.covers(103.5f, 0f), "round cap beyond the joint")
        assertTrue(path.covers(55f, 2f), "where segments overlap")
        assertTrue(path.covers(10f, 4f), "second joint")
        assertTrue(path.covers(-2.5f, 0f), "start cap")
        assertFalse(path.covers(50f, 20f), "outside the stroke")
        assertFalse(path.covers(-6f, 0f), "beyond the start cap")

        val alpha = renderAlpha(120, 30) {
            pressureStrokeOutline(points.map { it + Offset(10f, 10f) }, listOf(3f, 5f, 5f, 3f))
        }
        for (x in 12..108) assertEquals(255, alpha(x, 10), "solid along the first segment at x=$x")
        assertEquals(255, alpha(65, 12), "solid where segments overlap")
        assertEquals(0, alpha(60, 25), "nothing outside")
    }

    @Test
    fun pressureChangesTheStrokeWidth() {
        val points = listOf(Offset(0f, 0f), Offset(100f, 0f))
        val light = pressureStrokeOutline(points, listOf(pressureHalfWidth(10f, 0f), pressureHalfWidth(10f, 0f)))
        val heavy = pressureStrokeOutline(points, listOf(pressureHalfWidth(10f, 1f), pressureHalfWidth(10f, 1f)))

        assertFalse(light.covers(50f, 5f))
        assertTrue(heavy.covers(50f, 5f))
        assertEquals(2.75f, pressureHalfWidth(10f, 0f))
        assertEquals(8.25f, pressureHalfWidth(10f, 1f))
    }

    @Test
    fun pressureOutlineClosesTheGapAtGentleJoints() {
        val path = pressureStrokeOutline(
            listOf(Offset(10f, 20f), Offset(40f, 20f), Offset(70f, 26f)),
            listOf(4f, 4f, 4f),
        )
        assertTrue(path.covers(40.39f, 16.025f), "the round join covers the gap between the two strips")
        assertFalse(path.covers(40.39f, 15.5f))
    }

    @Test
    fun degenerateStrokesStillDrawADot() {
        val same = Offset(20f, 20f)
        val path = pressureStrokeOutline(listOf(same, same, same), listOf(4f, 4f, 4f))
        assertTrue(path.covers(20f, 23f))
        assertFalse(path.covers(20f, 25f))
    }

    @Test
    fun smoothPathPassesThroughBothEnds() {
        val bounds = smoothStrokePath(listOf(Offset(0f, 0f), Offset(50f, 40f), Offset(100f, 0f))).getBounds()
        assertEquals(0f, bounds.left)
        assertEquals(100f, bounds.right)
        assertTrue(bounds.bottom in 1f..40f)
    }

    @Test
    fun cacheReusesPathsUntilPointsOrPageSizeChange() {
        val cache = TextbookStrokeCache()
        val points = listOf(Offset(0f, 0f), Offset(0.5f, 0.5f))
        val pressures = listOf(0.5f, 0.5f)
        var built = 0
        fun get(p: List<Offset> = points) = cache.path("a", p, pressures, 2f) { built++; Path() }

        cache.retain(Size(100f, 100f), listOf("a"))
        val first = get()
        assertSame(first, get())
        assertEquals(1, built)

        assertNotSame(first, get(points.toList()))
        assertEquals(2, built)

        cache.retain(Size(200f, 100f), listOf("a"))
        get(); get()
        assertEquals(3, built)
    }
}
