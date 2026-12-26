package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use

internal actual val skiaPixelLimit: Long = Long.MAX_VALUE

/** 把 [left], [top] 起的一块按 [scale] 缩小后交给 [read]；不用缩也不用裁时原图直接交出去，不放大。 */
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
        val from = Rect.makeXYWH(left.toFloat(), top.toFloat(), w.toFloat(), h.toFloat())
        // 缩得多时只取最近几个像素会发花，带上 mipmap
        val sampling = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
        surface.canvas.drawImageRect(this, from, Rect.makeWH(outW.toFloat(), outH.toFloat()), sampling, null, true)
        surface.makeImageSnapshot().use(read)
    }
}

/** 长边压到 [maxDim] 以内再留下，手机原图不会整张占着内存。 */
actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = decodeSkia(bytes) { image ->
    image.render(maxDim.toDouble() / maxOf(image.width, image.height)) { it.toComposeImageBitmap() }
}

actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = decodeSkia(bytes) { image ->
    val pixels = IntArray(image.width * image.height)
    image.toComposeImageBitmap().readPixels(pixels)
    ImagePixels(image.width, image.height, pixels)
}

actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decodeSkia(bytes) { image ->
    // 0 表示还不知道要多宽，照原尺寸解
    val width = if (wantWidthPx <= 0) image.width else wantWidthPx * if (halveSample) 2 else 1
    image.render(width.toDouble() / image.width) { it.toComposeImageBitmap() }
}

actual fun cropImageToJpegDataUri(bytes: ByteArray, left: Int, top: Int, right: Int, bottom: Int, maxDim: Int): String? =
    decodeSkia(bytes) { image ->
        val x = left.coerceIn(0, image.width)
        val y = top.coerceIn(0, image.height)
        val w = right.coerceIn(0, image.width) - x
        val h = bottom.coerceIn(0, image.height) - y
        image.render(maxDim.toDouble() / maxOf(w, h), x, y, w, h) { crop ->
            crop.encodeToData(EncodedImageFormat.JPEG, 88)?.use { "data:image/jpeg;base64," + Base64.encode(it.bytes) }
        }
    }

/** 编成 PNG，导出图片用；编不出来是 null。 */
fun ImageBitmap.toPngBytes(): ByteArray? = runCatching {
    Image.makeFromBitmap(asSkiaBitmap()).use { image ->
        image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes }
    }
}.getOrNull()
