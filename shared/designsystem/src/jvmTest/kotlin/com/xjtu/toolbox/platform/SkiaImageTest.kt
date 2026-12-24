package com.xjtu.toolbox.platform

import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.ui.components.encodeHeroImage
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SkiaImageTest {
    private fun fixture(width: Int, height: Int): ByteArray {
        val src = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        src.setRGB(0, 0, 0xff224466.toInt())
        src.setRGB(width - 1, height - 1, 0x80114422.toInt())
        return ByteArrayOutputStream().use { out ->
            check(ImageIO.write(src, "png", out))
            out.toByteArray()
        }
    }

    @Test fun fullBitmapOutlivesDecoderAndKeepsAlpha() {
        for (size in listOf(IntSize(9, 17), IntSize(17, 9), IntSize(2048, 513))) {
            val bytes = fixture(size.width, size.height)
            assertEquals(size, decodeImageSize(bytes))
            val bitmap = assertNotNull(decodeImageFull(bytes))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.readPixels(pixels)
            assertEquals(0xff224466.toInt(), pixels.first())
            assertEquals(0, pixels[1] ushr 24)
            assertEquals(128, pixels.last() ushr 24)
            val webp = assertNotNull(encodeHeroImage(bitmap))
            assertEquals("WEBP", webp.decodeToString(8, 12))
            assertEquals(size, decodeImageSize(webp))
            val again = assertNotNull(decodeImageFull(webp))
            again.readPixels(pixels)
            assertEquals(0, pixels[1] ushr 24)
            assertEquals(128, pixels.last() ushr 24)
        }
    }

    @Test fun invalidHeadersAreNotImages() {
        for (bad in listOf(byteArrayOf(), byteArrayOf(1, 2, 3), fixture(4, 5).copyOf(10))) {
            assertNull(decodeImageSize(bad))
            assertNull(decodeImageFull(bad))
        }
    }
}
