package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 裁剪界面离屏画一遍：示意盖在图上，成图里不带它。 */
@OptIn(ExperimentalComposeUiApi::class)
class HeroCropGuideTest {
    private val photo by lazy {
        // 位图要等 Compose 的绘制实现登记好才建得出来，开一次离屏场景就登记了
        ImageComposeScene(1, 1) {}.close()
        ImageBitmap(300, 400).also {
            Canvas(it).drawRect(0f, 0f, 300f, 400f, Paint().apply { color = Color(0xFF204060) })
        }
    }

    @Test
    fun guideShowsTheCardAndTheFadedBottom() {
        val frame = HeroFrame(aspect = 1f, card = Rect(0.1f, 0.3f, 0.9f, 0.5f), fadeStart = 0.7f, width = 392.dp)
        val scene = ImageComposeScene(300, 460, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                ImageCropContent(photo, busy = false, aspect = frame.aspect, guide = { drawHeroGuide(frame, Color.White) }, onCancel = {}, onCrop = {})
            }
        }
        val shown = try {
            scene.render(0)
            scene.render(100_000_000L).toComposeImageBitmap().toPixelMap()
        } finally {
            scene.close()
        }
        val plain = shown[150, 60]
        assertEquals(Color(0xFF204060), plain, "示意以外的地方就是原图")
        assertTrue(shown[150, 120].red > plain.red + 0.1f, "大卡的位置要看得出来")
        assertEquals(plain, shown[10, 120], "大卡两边留出的空不该盖住")
        assertTrue(shown[150, 298].red > 0.95f, "底部要淡成页面底色")
    }

    @Test
    fun croppedPictureKeepsTheFrameRatioWithoutTheGuide() {
        val cropped = cropImageSelection(photo, Size(320f, 300f), zoom = 1f, offset = Offset.Zero)
        assertEquals(320f / 300f, cropped.width / cropped.height.toFloat(), 0.01f)
        assertEquals(Color(0xFF204060), cropped.toPixelMap()[cropped.width / 2, cropped.height - 2])
    }
}
