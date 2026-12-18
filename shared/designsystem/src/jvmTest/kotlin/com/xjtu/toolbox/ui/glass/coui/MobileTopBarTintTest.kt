package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class MobileTopBarTintTest {
    @Test fun tintFadesMonotonicallyToTransparentOnShortAndTallBars() {
        for (height in listOf(48, 76, 156)) {
            val scene = ImageComposeScene(40, height, Density(1f)) {
                Spacer(Modifier.fillMaxSize().mobileTopBarTint(Color.White))
            }
            try {
                scene.render(0L).use { image ->
                    Bitmap.makeFromImage(image).use { bitmap ->
                        val alphas = (0 until height).map { bitmap.getColor(20, it) ushr 24 }
                        assertTrue(alphas.first() in 47..119)
                        assertTrue(alphas.zipWithNext().all { (a, b) -> a >= b })
                        assertTrue(alphas.last() <= 1)
                    }
                }
            } finally { scene.close() }
        }
    }
}
