package com.xjtu.toolbox.desktop

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPluginAvatarJvmTest {
    private fun png(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val out = ByteArrayOutputStream()
        check(ImageIO.write(image, "png", out))
        return out.toByteArray()
    }

    @Test
    fun decodesAvatarsAtThePixelAndEdgeLimits() {
        for ((width, height) in listOf(32 to 32, 512 to 512, 1024 to 256)) {
            val avatar = assertNotNull(decodeDesktopPluginAvatar(png(width, height)))
            assertEquals(width, avatar.width)
            assertEquals(height, avatar.height)
        }
    }

    @Test
    fun rejectsHighlyCompressedAvatarsOverEitherLimit() {
        for ((width, height) in listOf(513 to 512, 1025 to 1, 1 to 1025)) {
            val bytes = png(width, height)
            assertTrue(bytes.size < 2 * 1024 * 1024)
            assertNull(decodeDesktopPluginAvatar(bytes))
        }
    }
}
