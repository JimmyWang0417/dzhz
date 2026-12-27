package com.xjtu.toolbox.ui.markdown

import io.github.dzhz.ui.platform.BitmapLruCache
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class MarkdownPicturesTest {
    private val png = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(4, 7, BufferedImage.TYPE_INT_ARGB), "png", it)
    }.toByteArray()

    @Test fun unsupportedSourceIsNotFetchedButAllowedSourcesCanRetry() = runBlocking {
        var calls = 0
        val images = ByteMarkdownPictures(BitmapLruCache(1024), accepts = { it == "allowed" }) {
            if (++calls == 1) null else png
        }
        assertFalse(images.supports("denied"))
        assertNull(images.read("denied", 4))
        assertEquals(0, calls)
        assertTrue(images.supports("allowed"))
        assertNull(images.read("allowed", 4))
        assertNotNull(images.read("allowed", 4))
        assertEquals(2, calls)
    }

    @Test fun previewsUseWidthAndNeverReplaceTheThumbnailOrCacheOriginals() = runBlocking {
        val cache = BitmapLruCache(1024)
        var reads = 0
        val images = ByteMarkdownPictures(cache) { reads++; png }
        val first = assertNotNull(images.read("image", 120))
        assertEquals(7, first.height)
        assertSame(first, images.read("image", 120))
        assertNull(cache["image"])
        assertNotNull(images.read("image", 240))
        repeat(2) { assertNotNull(images.read("image", null)) }
        assertEquals(4, reads)
    }

    @Test fun errorsAndInvalidBytesAllowRetry() = runBlocking {
        var count = 0
        val images = ByteMarkdownPictures(BitmapLruCache(1024)) {
            when (++count) {
                1 -> error("offline")
                2 -> null
                3 -> byteArrayOf(1, 2)
                else -> png
            }
        }
        repeat(3) { assertNull(images.read("image", 120)) }
        assertEquals(4, images.read("image", 120)?.width)
    }

    @Test fun cancellationPropagates() = runBlocking {
        val images = ByteMarkdownPictures(BitmapLruCache(1024)) { throw CancellationException("left") }
        assertFailsWith<CancellationException> { images.read("image", 120) }
        Unit
    }
}
