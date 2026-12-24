package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize

internal actual val skiaPixelLimit: Long = Long.MAX_VALUE

actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = decodeImageFull(bytes)

/** JVM 侧真实现：javax.imageio 解出非预乘 ARGB int。 */
actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = runCatching {
    val source = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes)) ?: return null
    val w = source.width
    val h = source.height
    // 统一摊到非预乘 ARGB：源图可能是灰度/索引色，getRGB 要一个这样的画布才能逐像素读。
    val argb = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val g = argb.createGraphics()
    try {
        g.drawImage(source, 0, 0, null)
    } finally {
        g.dispose()
    }
    val pixels = IntArray(w * h)
    argb.getRGB(0, 0, w, h, pixels, 0, w)
    ImagePixels(w, h, pixels)
}.getOrNull()

/** JVM 侧：skiko 没有 `inSampleSize` ⇒ 全尺寸解码（`wantWidthPx` / `halveSample` 不起作用，见 expect）。 */
actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decodeImageFull(bytes)

actual fun cropImageToJpegDataUri(bytes: ByteArray, left: Int, top: Int, right: Int, bottom: Int, maxDim: Int): String? =
    runCatching {
        val src = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bytes)) ?: return null
        val l = left.coerceIn(0, src.width)
        val t = top.coerceIn(0, src.height)
        val w = right.coerceIn(0, src.width) - l
        val h = bottom.coerceIn(0, src.height) - t
        if (w <= 0 || h <= 0) return null
        val k = minOf(1f, maxDim.toFloat() / maxOf(w, h))
        val out = java.awt.image.BufferedImage((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), java.awt.image.BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, out.width, out.height, l, t, l + w, t + h, null)
            dispose()
        }
        val buf = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(out, "jpg", buf)
        "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(buf.toByteArray())
    }.getOrNull()
