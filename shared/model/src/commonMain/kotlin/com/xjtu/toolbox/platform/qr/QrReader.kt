package com.xjtu.toolbox.platform.qr

import com.xjtu.toolbox.qrlogin.QrFrameDecoder

/** 普通图片只做标准解码，移动端扫一扫另外启用桌贴修复。 */
internal object QrReader {
    fun decodeArgb(pixels: IntArray, width: Int, height: Int): String? =
        QrFrameDecoder.decodeArgb(pixels, width, height, repair = false)
}
