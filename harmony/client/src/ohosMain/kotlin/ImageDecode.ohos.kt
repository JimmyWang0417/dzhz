package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use

private inline fun <T> decode(bytes: ByteArray, read: (Image) -> T): T? = runCatching {
    Image.makeFromEncoded(bytes).use { source ->
        // Refuse extreme dimensions before Skia materializes a full raster.
        require(source.width.toLong() * source.height in 1L..64_000_000L)
        read(source)
    }
}.getOrNull()

actual fun decodeImageSize(bytes: ByteArray): IntSize? = decode(bytes) { IntSize(it.width, it.height) }

actual fun decodeImageFull(bytes: ByteArray): ImageBitmap? = decode(bytes) { it.toComposeImageBitmap() }

// Keep only the requested region and resolution in the Compose bitmap cache.
private inline fun <T> Image.render(
    scale: Double,
    left: Int = 0,
    top: Int = 0,
    w: Int = width,
    h: Int = height,
    read: (Image) -> T,
): T {
    require(scale > 0 && w > 0 && h > 0)
    if (scale >= 1 && w == width && h == height) return read(this)
    val outW = (w * scale).roundToInt().coerceIn(1, w)
    val outH = (h * scale).roundToInt().coerceIn(1, h)
    return Surface.makeRasterN32Premul(outW, outH).use { surface ->
        val src = Rect.makeXYWH(left.toFloat(), top.toFloat(), w.toFloat(), h.toFloat())
        val dst = Rect.makeWH(outW.toFloat(), outH.toFloat())
        surface.canvas.drawImageRect(this, src, dst, SamplingMode.LINEAR, null, true)
        surface.makeImageSnapshot().use(read)
    }
}

actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = decode(bytes) { image ->
    val scale = maxDim.toDouble() / maxOf(size.width, size.height)
    image.render(scale) { it.toComposeImageBitmap() }
}

actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decode(bytes) { image ->
    val width = wantWidthPx.toDouble() * if (halveSample) 2 else 1
    image.render(width / size.width) { it.toComposeImageBitmap() }
}

actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = decode(bytes) { image ->
    val pixels = IntArray(image.width * image.height)
    image.toComposeImageBitmap().readPixels(pixels)
    ImagePixels(image.width, image.height, pixels)
}

actual fun cropImageToJpegDataUri(
    bytes: ByteArray,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    maxDim: Int,
): String? = decode(bytes) { image ->
    val x = left.coerceIn(0, image.width)
    val y = top.coerceIn(0, image.height)
    val w = right.coerceIn(0, image.width) - x
    val h = bottom.coerceIn(0, image.height) - y
    image.render(maxDim.toDouble() / maxOf(w, h), x, y, w, h) { crop ->
        crop.encodeToData(EncodedImageFormat.JPEG, 88)?.use { "data:image/jpeg;base64," + Base64.encode(it.bytes) }
    }
}

actual fun ImageBitmap.toDisplayBitmap(): ImageBitmap = this

actual fun imageMemoryCacheBudgetBytes(): Int = 32 * 1024 * 1024
