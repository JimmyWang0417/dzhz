package com.xjtu.toolbox.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use

class IosPluginAvatarTest {
    private fun png(width: Int, height: Int): ByteArray =
        Surface.makeRasterN32Premul(width, height).use { surface ->
            surface.makeImageSnapshot().use { image ->
                checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            }
        }

    @Test
    fun checksAvatarDimensionsAndBytesBeforeFullDecode() {
        for ((width, height) in listOf(32 to 32, 512 to 512, 1024 to 256)) {
            val image = assertNotNull(decodeIosPluginAvatar(png(width, height)))
            assertEquals(width, image.width)
            assertEquals(height, image.height)
        }
        for ((width, height) in listOf(513 to 512, 1025 to 1, 1 to 1025)) {
            val bytes = png(width, height)
            assertTrue(bytes.size < 2 * 1024 * 1024)
            assertNull(decodeIosPluginAvatar(bytes))
        }
        assertNull(decodeIosPluginAvatar(png(1, 1).copyOf(2 * 1024 * 1024 + 1)))
        assertNull(decodeIosPluginAvatar(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun cacheBoundsMissesAndKeepsRecentlyUsedAvatars() {
        val cache = IosPluginAvatarCache()
        val avatar = png(1, 1)
        var reads = 0
        var byteLimit = 0L
        fun load(index: Int) = cache.getOrLoad("plugin.$index:1:avatar") { limit ->
            reads++
            byteLimit = limit
            if (index == 0) avatar else null
        }
        repeat(64) { load(it) }
        assertEquals(2L * 1024 * 1024, byteLimit)
        assertNotNull(load(0))
        assertNull(load(64))
        assertNotNull(load(0))
        assertEquals(65, reads)
        assertNull(load(1))
        assertEquals(66, reads)
        cache.invalidate("plugin.0")
        assertNotNull(load(0))
        assertEquals(67, reads)
    }
}
