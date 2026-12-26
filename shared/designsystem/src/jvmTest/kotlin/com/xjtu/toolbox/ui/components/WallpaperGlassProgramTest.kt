package com.xjtu.toolbox.ui.components

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.toLinearShader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class WallpaperGlassProgramTest {
    init {
        // 单独跑用例时也先登记 Compose 的 JVM 位图实现。
        ImageComposeScene(1, 1) {}.close()
    }

    private class RecordingShader(val delegate: RuntimeShader) : RuntimeShader by delegate {
        val writes = mutableListOf<String>()

        override fun setInputShader(name: String, shader: Shader) {
            writes += name
            delegate.setInputShader(name, shader)
        }

        override fun setFloatUniform(name: String, value: Float) {
            writes += name
            delegate.setFloatUniform(name, value)
        }

        override fun setFloatUniform(name: String, value1: Float, value2: Float) {
            writes += name
            delegate.setFloatUniform(name, value1, value2)
        }

        override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float, value4: Float) {
            writes += name
            delegate.setFloatUniform(name, value1, value2, value3, value4)
        }
    }

    @Test
    fun textureAlwaysBindsAndMovingCardsOnlyChangeTheirCoordinates() {
        val shader = RecordingShader(RuntimeShader(WallpaperGlassShaderString))
        val program = GlassProgram(shader)
        val frost = ImageBitmap(16, 16).toLinearShader()
        fun draw(y: Float, alpha: Float = 0f): List<String> {
            shader.writes.clear()
            program.bind(frost, Size(32f, 32f), 8f, GlassMapping(Offset(0f, y), Offset(1f, 1f)), Color.White, alpha, Density(1f))
            return shader.writes.toList()
        }

        val first = draw(0f)
        assertEquals(13, first.size)
        assertEquals(listOf("frost"), draw(0f))
        assertEquals(listOf("frost", "origin"), draw(1f))
        assertEquals(listOf("frost", "rimAlpha"), draw(1f, -0f))
        program.invalidate()
        assertEquals(first, draw(1f, -0f))
    }

    @Test
    fun alternatingCardsMatchFullWritesPixelForPixel() {
        val cached = GlassProgram(RuntimeShader(WallpaperGlassShaderString))
        val reference = GlassProgram(RuntimeShader(WallpaperGlassShaderString))
        val textures = listOf(Color.Red, Color.Blue).map { color ->
            val image = ImageBitmap(32, 32)
            Canvas(image).drawRect(0f, 0f, 16f, 32f, Paint().apply { this.color = color })
            image.toLinearShader()
        }
        repeat(20) { i ->
            val width = if (i % 3 == 0) 60f else 64f
            val map = GlassMapping(Offset(i.toFloat(), 0f), Offset(if (i % 4 == 0) 0.9f else 1f, 1f))
            fun draw(program: GlassProgram): IntArray {
                program.bind(
                    textures[i % 2], Size(width, 64f), if (i % 2 == 0) 8f else 20f, map,
                    liquidGlassFill(i >= 10), i / 100f, Density(if (i < 5) 1f else 2f),
                )
                val image = ImageBitmap(64, 64)
                val paint = Paint().apply { shader = program.shader.asComposeShader() }
                Canvas(image).drawRect(0f, 0f, width, 64f, paint)
                return image.toPixelMap().buffer
            }
            reference.invalidate()
            assertContentEquals(draw(reference), draw(cached), "frame=$i")
        }
    }
}
