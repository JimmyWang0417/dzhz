package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize

internal actual val skiaPixelLimit: Long = Long.MAX_VALUE

actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = decodeImageFull(bytes)

/** Web 没有滑块识别路径（场馆写操作在只读端进不去）⇒ 恒 null，不假装会解。 */
actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = null

/** Web 侧：skiko 没有 `inSampleSize` ⇒ 全尺寸解码（见 expect）。 */
actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decodeImageFull(bytes)

/** Web 没有屁岱卡（见 `AgentInsightHub`），不裁。 */
actual fun cropImageToJpegDataUri(bytes: ByteArray, left: Int, top: Int, right: Int, bottom: Int, maxDim: Int): String? = null
