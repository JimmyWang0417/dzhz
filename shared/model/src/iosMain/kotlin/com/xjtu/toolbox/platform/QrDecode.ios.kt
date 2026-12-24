@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGSizeMake
import platform.CoreImage.CIDetector
import platform.CoreImage.CIDetectorAccuracy
import platform.CoreImage.CIDetectorAccuracyHigh
import platform.CoreImage.CIDetectorTypeQRCode
import platform.CoreImage.CIImage
import platform.CoreImage.CIQRCodeFeature
import platform.CoreImage.kCIFormatBGRA8
import platform.Foundation.NSData
import platform.Foundation.create

/** iOS：CIDetector 的 QR 类型。小端 ARGB 的 Int 内存布局恰好是 BGRA 字节序，可直接喂给 kCIFormatBGRA8。 */
actual fun qrDecodeArgb(pixels: IntArray, width: Int, height: Int): String? = runCatching {
    if (pixels.isEmpty() || pixels.size < width * height) return@runCatching null
    val data = pixels.usePinned { NSData.create(bytes = it.addressOf(0), length = (pixels.size * 4).convert()) }
    val image = CIImage.imageWithBitmapData(
        data, bytesPerRow = (width * 4).convert(), size = CGSizeMake(width.toDouble(), height.toDouble()),
        format = kCIFormatBGRA8, colorSpace = null,
    )
    val detector = CIDetector.detectorOfType(CIDetectorTypeQRCode, context = null, options = mapOf(CIDetectorAccuracy to CIDetectorAccuracyHigh))
    detector?.featuresInImage(image)?.firstNotNullOfOrNull { (it as? CIQRCodeFeature)?.messageString }
}.getOrNull()
