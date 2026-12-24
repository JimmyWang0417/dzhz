package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap

/**
 * 网格渐变和像素头图的着色器在 Skia 上编得过、颜色落对地方、时间一走画面就变。
 * 离屏 CPU 渲染，不开窗口。想看图时给环境变量 `COUI_SCENE_DIR` 指一个目录。
 */
@OptIn(ExperimentalComposeUiApi::class)
class ShaderBackgroundTest {
    @Test fun meshPutsEachColorAtItsVertexAndDrifts() {
        val grid = listOf(
            listOf(Color.Red, Color.Green, Color.Blue),
            listOf(Color.Yellow, Color.White, Color.Cyan),
            listOf(Color.Magenta, Color.Black, Color.Gray),
        )
        val phase = mutableFloatStateOf(Math.PI.toFloat() / 2)
        val (before, after) = twoFrames("mesh", { phase.floatValue += 2f }) {
            ShaderMesh(assertNotNull(rememberMeshShader(), "着色器没编译过"), Modifier, grid) { phase.floatValue }
        }
        val last = W - 1
        val bottom = H - 1
        for ((x, y, color) in listOf(
            Triple(0, 0, Color.Red), Triple(W / 2, 0, Color.Green), Triple(last, 0, Color.Blue),
            Triple(0, H / 2, Color.Yellow), Triple(last, H / 2, Color.Cyan),
            Triple(0, bottom, Color.Magenta), Triple(last, bottom, Color.Gray),
        )) assertNear(color, before.getColor(x, y), "($x, $y)")
        assertNotEquals(before.getColor(W / 2, H / 2 + 6), after.getColor(W / 2, H / 2 + 6), "相位变了，中心没动")
    }

    @Test fun pixelArtUsesThreeColorsAndMoves() {
        val seconds = mutableFloatStateOf(0f)
        val (before, after) = twoFrames("pixel", { seconds.floatValue += 20f }) {
            RuntimePixel(assertNotNull(rememberPixelShader(), "着色器没编译过"), Modifier) { seconds.floatValue }
        }
        val colors = before.pixels().toSet()
        assertTrue(colors.size == 3, "应该只有黑、深蓝、浅蓝三色，实际 ${colors.size} 种")
        assertNotEquals(before.pixels(), after.pixels(), "时间走了，画面没变")
    }

    private fun twoFrames(name: String, advance: () -> Unit, content: @Composable () -> Unit): Pair<Bitmap, Bitmap> {
        val scene = ImageComposeScene(W, H, Density(1f), content = content)
        try {
            fun frame(i: Int): Bitmap {
                val image = scene.render(i * 16_000_000L)
                System.getenv("COUI_SCENE_DIR")?.let { File(it, "$name-$i.png").writeBytes(image.encodeToData()!!.bytes) }
                return Bitmap.makeFromImage(image)
            }
            val before = frame(0)
            advance()
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            return before to frame(1)
        } finally {
            scene.close()
        }
    }

    private fun Bitmap.pixels(): List<Int> = (0 until H).flatMap { y -> (0 until W).map { x -> getColor(x, y) } }

    private fun assertNear(expected: Color, actual: Int, where: String) {
        val e = expected.toArgb()
        val off = listOf(16, 8, 0).maxOf { abs((e shr it and 0xFF) - (actual shr it and 0xFF)) }
        assertTrue(off <= 12, "$where 期望 ${e.toUInt().toString(16)}，实际 ${actual.toUInt().toString(16)}")
    }

    private companion object {
        const val W = 240
        const val H = 160
    }
}
