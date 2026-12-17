package com.xjtu.toolbox.termreport

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class ReportNumberFormatTest {
    @Test
    fun reportDecimalsMatchOriginalRoundingForChartCoordinatesAndMoney() {
        val random = Random(456)
        val samples = listOf(-0.0, 0.0, 0.005, -0.005, 9.995, 99999.995, 1.25f.toDouble(), 0.35f.toDouble()) +
            List(10_000) { random.nextInt(-1_000_000, 1_000_000) / 1000.0 }
        for (value in samples) {
            for (places in 0..2) {
                assertEquals(String.format(Locale.ROOT, "%.${places}f", value), reportDecimal(value, places), "$value")
            }
        }
    }

    @Test
    fun preservesPercentEscapesTimePaddingAndTextFields() {
        assertEquals("07:05", "%02d:%02d".formatReportFields(7, 5))
        assertEquals("平均一顿 ¥12.5 · 餐饮占支出的 40%", "平均一顿 ¥%.1f · 餐饮占支出的 %d%%".formatReportFields(12.5, 40))
        assertEquals("<text x=\"2.4\" y=\"5.0\" text-anchor=\"middle\">", "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"%s\">".formatReportFields(2.4, 5.0, "middle"))
    }

    @Test
    fun originalDemoDataRendersBothReportTemplatesOffline() {
        val semester = demoTermReport().toHtml()
        assertContains(semester, "<svg")
        assertContains(semester, "GPA")
        assertContains(semester, "3.72")
        val year = demoYearReport().toHtml()
        assertContains(year, "<svg")
        assertContains(year, "2026")
    }
}
