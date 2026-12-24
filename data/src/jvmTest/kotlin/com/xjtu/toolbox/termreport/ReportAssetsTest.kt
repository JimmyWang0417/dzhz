package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 样式和脚本是单独的文件，拼进页面后导出的仍要是单个 HTML。 */
class ReportAssetsTest {

    private val term = TermReport(
        term = KnownTerm("2025-2026-2", "2025-2026 学年春季学期", "2026-03-02", "2026-07-05", 18),
        courses = null, attendance = null, grades = null, todos = null, card = null, fitness = null, games = null, agent = null, usage = null,
        zodiac = "天蝎座",
        farewell = Farewell(2022, false, LocalDate(2026, 6, 24) to 4849, null, null, null),
    ).toHtml()

    private val year = YearReport(
        2026, LocalDate(2026, 1, 1), LocalDate(2026, 12, 26), null, null, null, null, null, null, null, null, null,
    ).toHtml()

    @Test
    fun `两份手账都带齐自己的样式和脚本`() {
        listOf("report.css", "report.js", "scenes.css", "farewell.css", "star-chart.css").forEach {
            assertTrue(reportAsset(it) in term, "学期手账里没有 $it")
        }
        listOf("report.css", "year.css", "year-moments.css", "scenes.css", "report.js").forEach {
            assertTrue(reportAsset(it) in year, "年度手账里没有 $it")
        }
        // 纸色主题靠写在后面盖住深色样式
        assertTrue(year.indexOf(reportAsset("report.css")) < year.indexOf(reportAsset("year.css")))
    }

    @Test
    fun `页面不引用外部文件`() {
        listOf(term, year).forEach { html ->
            val external = Regex("""(<link\b|<script[^>]+src=|@import|url\(["']?+(?!data:|#)).{0,60}""").find(html)
            assertNull(external?.value)
            assertEquals(1, Regex("</script>").findAll(html).count(), "脚本文件里不能写 </script>")
        }
    }

    @Test
    fun `随包项目快照可解析`() {
        val story = assertNotNull(bundledProjectStory())
        assertTrue(story.date.isNotBlank())
        assertTrue(story.stars.isNotEmpty())
        assertTrue(story.releases.isNotEmpty())
        assertTrue(story.coders.isNotEmpty())
    }
}
