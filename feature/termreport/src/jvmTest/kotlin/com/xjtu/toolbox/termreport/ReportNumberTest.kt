package com.xjtu.toolbox.termreport

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** 换掉 `String.format` 之后，每个数写出来要和原来一个字不差。 */
class ReportNumberTest {
    private fun same(value: Double) {
        for (digits in 0..2) assertEquals(String.format(Locale.ROOT, "%.${digits}f", value), fixed(value, digits), "$value 留 $digits 位")
    }

    @Test
    fun `四舍五入和 JVM 一样`() {
        listOf(
            0.0, -0.0, 0.04, 0.05, 0.25, 0.5, 1.5, 2.5, 0.125, 0.375, 1.005, 2.675, 9.95, 9.995, 99.99, 999.999,
            0.0001, 1.0E-5, 123456.785, 1.0E7, 12345678.9, 1.234567E10, -0.04, -1.25, -99.995, 3.7199999999999998,
        ).forEach(::same)
        val random = Random(1186)
        repeat(60_000) {
            same(random.nextDouble(-5.0, 5.0))
            same(random.nextInt(-2_000_000, 2_000_000) / 100.0)
            same(random.nextInt(-20_000, 20_000) / 8.0)
            same((random.nextFloat() * 5000).toDouble())
        }
    }

    @Test
    fun `报告里用到的几种写法`() {
        assertEquals("<path d=\"M1.5 2.0\" class=\"a\"/>", "<path d=\"M%.1f %.1f\" class=\"%s\"/>".fmt(1.5, 2, "a"))
        assertEquals("平均一顿 ¥12.3 · 餐饮占支出的 45%", "平均一顿 ¥%.1f · 餐饮占支出的 %d%%".fmt(12.34, 45))
        assertEquals("07:05", "%02d:%02d".fmt(7, 5))
        assertEquals("12", "%d".fmt(12L))
    }
}
