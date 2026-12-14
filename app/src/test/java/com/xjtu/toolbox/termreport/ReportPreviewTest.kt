package com.xjtu.toolbox.termreport

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 把示例的学期总结、年度总结写成 HTML，拿浏览器看样式用。只在设了 REPORT_PREVIEW_DIR 时跑：
 * `REPORT_PREVIEW_DIR=build/report-preview ./gradlew :app:testDebugUnitTest --tests '*ReportPreviewTest*'`
 */
class ReportPreviewTest {
    @Test
    fun writePreviews() {
        val dir = System.getenv("REPORT_PREVIEW_DIR")
        assumeTrue("没设 REPORT_PREVIEW_DIR，跳过", !dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        File(out, "term.html").writeText(withBodyClasses(demoTermReport().toHtml(), listOf("nointro")))
        // 毕业那学期：「在交大的最后一次」和抛帽
        val farewell = Farewell(
            enrollYear = 2022, postgraduate = false,
            ceremony = kotlinx.datetime.LocalDate(2026, 6, 24) to 4849,
            lastClass = LastClass(kotlinx.datetime.LocalDate(2026, 6, 12), "毕业设计（论文）", "李明"),
            lastMeal = kotlinx.datetime.LocalDate(2026, 6, 28) to "12:10，在梧桐苑",
            lastSwipe = kotlinx.datetime.LocalDate(2026, 7, 2) to "8:41，在兴华超市",
        )
        File(out, "term-graduate.html").writeText(withBodyClasses(demoTermReport().copy(farewell = farewell).toHtml(), listOf("nointro")))
        File(out, "year.html").writeText(withBodyClasses(demoYearReport().toHtml(), listOf("nointro")))
    }
}
