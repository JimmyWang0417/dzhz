package com.xjtu.toolbox.qrlogin

import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MobileQrFrameTest {
    @Test fun damagedSeatAndShortLastRow() {
        val image = ImageIO.read(checkNotNull(javaClass.getResource("/seat_damaged_finder.png")))
        val w = image.width
        val h = image.height
        val stride = w + 48
        val pixels = image.getRGB(0, 0, w, h, null, 0, w)
        val y = ByteArray(stride * (h - 1) + w)
        for (j in 0 until h) for (i in 0 until w) y[j * stride + i] = pixels[j * w + i].toByte()
        val expected = "http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=056&sp=north4southwest"
        assertNull(QrFrameDecoder.decode(y, stride, w, h, repair = false))
        assertEquals(expected, QrFrameDecoder.decode(y, stride, w, h))
        assertEquals(expected, QrFrameDecoder.decodeArgb(pixels, w, h))
        assertNull(QrFrameDecoder.decode(y.copyOf(y.size - 1), stride, w, h))
    }

    @Test fun invalidFramesAreNotDecoded() {
        val frame = ByteArray(300 * 300)
        assertNull(QrFrameDecoder.decode(frame, 300, 300, 300))
        assertNull(QrFrameDecoder.decode(frame, 299, 300, 300))
        assertNull(QrFrameDecoder.decode(frame, Int.MAX_VALUE, 300, Int.MAX_VALUE))
        assertNull(QrFrameDecoder.decodeArgb(intArrayOf(), 65536, 65536))
    }
}
