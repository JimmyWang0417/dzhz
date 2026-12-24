package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use

internal expect val skiaPixelLimit: Long

internal inline fun <T> decodeSkia(bytes: ByteArray, read: (Image) -> T): T? = runCatching {
    Image.makeFromEncoded(bytes).use { source ->
        // Refuse extreme dimensions before Skia materializes a full raster.
        require(source.width.toLong() * source.height in 1L..skiaPixelLimit)
        read(source)
    }
}.getOrNull()

actual fun decodeImageSize(bytes: ByteArray): IntSize? = decodeSkia(bytes) { IntSize(it.width, it.height) }

actual fun decodeImageFull(bytes: ByteArray): ImageBitmap? = decodeSkia(bytes) { it.toComposeImageBitmap() }

actual fun ImageBitmap.toDisplayBitmap(): ImageBitmap = this

actual fun imageMemoryCacheBudgetBytes(): Int = 32 * 1024 * 1024
