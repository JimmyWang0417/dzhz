package com.xjtu.toolbox.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.glass.GlassWindow
import com.xjtu.toolbox.ui.glass.coui.DesktopGraphics
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 切主题铺开（#1220）：先留住旧画面，从起点铺开，跑不动着色器时淡过去；没有窗口时直接改。 */
@OptIn(ExperimentalComposeUiApi::class)
class ThemeRevealTest {
    @AfterTest fun reset() { DesktopGraphics.accelerated = false }

    private val color = mutableStateOf(Color.White)

    @Test fun withoutAWindowTheChangeStillHappens() {
        var changed = false
        ThemeReveal.change { changed = true }
        assertTrue(changed)
    }

    @Test fun newThemeSpreadsFromTheMiddle() = run(accelerated = true) { frame ->
        ThemeReveal.change(fromTouch = false) { color.value = Color.Black }
        val seen = (1..80).map { frame(it).let { map -> map[100, 200].red to map[3, 3].red } }
        assertTrue(seen.any { (center, corner) -> center < 0.2f && corner > 0.8f }, "没有从中间往外铺：$seen")
        assertEquals(0f to 0f, seen.last())
    }

    @Test fun softwareRenderingFades() = run(accelerated = false) { frame ->
        ThemeReveal.change { color.value = Color.Black }
        val seen = (1..60).map { frame(it).let { map -> map[100, 200].red to map[3, 3].red } }
        assertTrue(seen.any { (center, corner) -> center in 0.1f..0.9f && center == corner }, "没有整屏淡过去：$seen")
        assertEquals(0f to 0f, seen.last())
    }

    @Test fun reducedEffectsFadeEvenWithAcceleration() = run(accelerated = true, reduced = true) { frame ->
        ThemeReveal.change(fromTouch = false) { color.value = Color.Black }
        val seen = (1..60).map { frame(it).let { map -> map[100, 200].red to map[3, 3].red } }
        assertTrue(seen.any { (center, _) -> center in 0.1f..0.9f }, "没有淡入淡出：$seen")
        assertTrue(seen.all { (center, corner) -> center == corner }, "简化光效不该从中间铺开：$seen")
        assertEquals(0f to 0f, seen.last())
    }

    @Test fun holeEndsAsTheScreen() {
        val size = Size(400f, 800f)
        val end = revealHole(size, Offset(30f, 60f), 1f, cornerPx = 40f)
        assertEquals(size, end.rect.size)
        listOf(end.topLeft, end.topRight, end.bottomRight, end.bottomLeft).forEach { assertTrue(it in 39f..60f, "$it") }
        assertEquals(0f, revealHole(size, Offset(30f, 60f), 0f, 40f).rect.width)
    }

    private fun run(accelerated: Boolean, reduced: Boolean = false, test: ((Int) -> PixelMap) -> Unit) {
        DesktopGraphics.accelerated = accelerated
        val scene = ImageComposeScene(200, 400, Density(1f)) {
            GlassWindow(glass = true, reducedEffects = reduced) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.999f }) { Box(Modifier.fillMaxSize().background(color.value)) }
            }
        }
        try {
            fun frame(i: Int) = scene.render(i * 16_000_000L).use { image ->
                System.getenv("COUI_SCENE_DIR")?.let { if (accelerated && i in 4..40 step 6) File(it, "reveal-$i.png").writeBytes(image.encodeToData()!!.bytes) }
                image.toComposeImageBitmap().toPixelMap()
            }
            frame(0)
            test(::frame)
        } finally { scene.close() }
    }
}
