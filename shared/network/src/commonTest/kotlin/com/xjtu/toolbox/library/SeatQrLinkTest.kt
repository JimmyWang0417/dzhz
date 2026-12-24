package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeatQrLinkTest {
    @Test
    fun parsesDeskQrExactlyAsPrinted() {
        val qr = parseLibrarySeatQr("http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=056&sp=north4southwest")!!
        // 座位号原样保留前导零，这就是预约接口的 kid
        assertEquals("056", qr.seat)
        assertEquals("north4southwest", qr.areaCode)
        assertEquals("北楼四层西南侧", qr.areaName)
        assertEquals(LibraryCampus.XINGQING, qr.area?.campus)
        assertEquals(LibraryFocus.Target(LibraryCampus.XINGQING.id, "north4southwest", "056"), qr.focusTarget())
        assertEquals("/qavail/?seat=056&sp=north4southwest", qr.availabilityPath())
    }

    @Test
    fun acceptsLetterSeatsHttpsAndTrailingSpaces() {
        assertEquals("D004", parseLibrarySeatQr(" https://rg.lib.xjtu.edu.cn:8086/qavail/?seat=D004&sp=north2east \n")?.seat)
        assertEquals("01", parseLibrarySeatQr("http://rg.lib.xjtu.edu.cn:8086/qavail?sp=inno1central&seat=01")?.seat)
    }

    @Test
    fun rejectsOtherLinksAndUnsafeValues() {
        assertNull(parseLibrarySeatQr("https://login.xjtu.edu.cn/cas/qrcode?uuid=abc"))
        assertNull(parseLibrarySeatQr("http://evil.example/qavail/?seat=056&sp=north4southwest"))
        assertNull(parseLibrarySeatQr("http://rg.lib.xjtu.edu.cn:8086/seat/?kid=056&sp=north4southwest"))
        assertNull(parseLibrarySeatQr("http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=&sp=north4southwest"))
        assertNull(parseLibrarySeatQr("http://rg.lib.xjtu.edu.cn:8086/qavail/?seat=056%26kid%3D1&sp=north4southwest"))
        assertNull(parseLibrarySeatQr("随便一段文字"))
    }
}
