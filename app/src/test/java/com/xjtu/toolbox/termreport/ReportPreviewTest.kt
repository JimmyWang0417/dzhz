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
        File(out, "year.html").writeText(withBodyClasses(demoYearReport().toHtml(), listOf("nointro")))
    }
}
