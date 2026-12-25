package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.theme.recordFrozen
import kotlin.test.Test
import kotlin.test.assertTrue

/** 切主题铺开靠它：录下来的那一层是当时的画面，后来里面的图层重画也不跟着变。 */
@OptIn(ExperimentalComposeUiApi::class)
class FrozenLayerTest {
    @Test fun recordingKeepsTheOldPictures() {
        val color = mutableStateOf(Color.Red)
        var record = true
        val scene = ImageComposeScene(40, 40, Density(1f)) {
            val layer = rememberGraphicsLayer()
            Box(Modifier.fillMaxSize().drawWithContent {
                if (record) recordFrozen(layer) { this@drawWithContent.drawContent() }
                record = false
                drawContent()
                drawLayer(layer)
            }) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.99f }) {
                    Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 0.99f }.background(color.value))
                }
            }
        }
        try {
            fun pixel(ms: Long) = scene.render(ms * 1_000_000).use { it.toComposeImageBitmap().toPixelMap()[20, 20] }
            pixel(0)
            color.value = Color.Blue
            pixel(16)
            // 底下的蓝色从 0.99 的不透明度里透一点点
            assertTrue(pixel(32).red > 0.95f)
        } finally { scene.close() }
    }
}
