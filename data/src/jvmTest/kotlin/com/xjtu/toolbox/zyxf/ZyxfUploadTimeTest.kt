package com.xjtu.toolbox.zyxf

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class ZyxfUploadTimeTest {
    @Test
    fun keepsTheApkLocalDateAndMinutePrecision() {
        val instant = 1_234_567_890_123L
        assertEquals("2009-02-13 23:31", zyxfUploadedAt(instant, TimeZone.UTC))
        assertEquals("2009-02-14 07:31", zyxfUploadedAt(instant, TimeZone.of("Asia/Shanghai")))
    }
}
