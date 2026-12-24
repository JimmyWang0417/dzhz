package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Image

/** iOS 侧：Compose 跑在 Skia 上，直接用 skiko 解码（与 jvm / wasm 同一套）。 */
actual fun decodeImageSize(bytes: ByteArray): IntSize? = runCatching {
    val image = Image.makeFromEncoded(bytes)
    IntSize(image.width, image.height)
}.getOrNull()

actual fun decodeImage(bytes: ByteArray, size: IntSize, maxDim: Int): ImageBitmap? = runCatching {
    Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

/** TODO：场馆滑块验证码的自动识别在 iOS 第一版不接入 ⇒ 恒 null。 */
actual fun decodeImagePixels(bytes: ByteArray): ImagePixels? = null

actual fun decodeImageFull(bytes: ByteArray): ImageBitmap? = runCatching {
    Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

/** skiko 没有 `inSampleSize` ⇒ 全尺寸解码（见 expect）。 */
actual fun decodeImageDownToWidth(
    bytes: ByteArray,
    size: IntSize,
    wantWidthPx: Int,
    halveSample: Boolean,
): ImageBitmap? = decodeImageFull(bytes)

actual fun ImageBitmap.toDisplayBitmap(): ImageBitmap = this

/** TODO：可按 NSProcessInfo.physicalMemory 取比例；先固定 32MB。 */
actual fun imageMemoryCacheBudgetBytes(): Int = 32 * 1024 * 1024

/** TODO：屁岱卡视觉识别只在 Android / 桌面有，iOS 不裁。 */
actual fun cropImageToJpegDataUri(bytes: ByteArray, left: Int, top: Int, right: Int, bottom: Int, maxDim: Int): String? = null
