package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize

internal actual val skiaPixelLimit: Long = Long.MAX_VALUE

actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = decodeImageFull(bytes)

/** TODO：场馆滑块验证码的自动识别在 iOS 第一版不接入 ⇒ 恒 null。 */
actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = null

/** skiko 没有 `inSampleSize` ⇒ 全尺寸解码（见 expect）。 */
actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decodeImageFull(bytes)

/** TODO：屁岱卡视觉识别只在 Android / 桌面有，iOS 不裁。 */
actual fun cropImageToJpegDataUri(bytes: ByteArray, left: Int, top: Int, right: Int, bottom: Int, maxDim: Int): String? = null
