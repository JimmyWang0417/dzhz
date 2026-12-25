package com.xjtu.toolbox.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProvinceCodeTest {
    @Test
    fun `入学年只从像在校生的十位学号里读`() {
        assertEquals(2023, ProvinceCode.enrollYear("2236115135", 2026))
        assertNull(ProvinceCode.enrollYear("13912345678", 2026), "手机号")
        assertNull(ProvinceCode.enrollYear("3125151049", 2026), "研究生学号的年份不在这个位置")
        assertNull(ProvinceCode.enrollYear("22361151ab", 2026))
    }

    @Test
    fun `生源地不从手机号和研究生学号里猜`() {
        assertEquals("陕西", ProvinceCode.of("2236115135", 2026))
        assertNull(ProvinceCode.of("13951345678", 2026), "手机号")
        assertNull(ProvinceCode.of("3125151049", 2026), "研究生学号")
    }
}
