package com.xjtu.toolbox.score

import com.xjtu.toolbox.score.ScoreReportException.Reason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

/** 报表「出错」「认不出」「真没有成绩」三种情况要分得开。 */
class ScoreReportPageTest {

    private suspend fun load(vararg pages: String, init: String = "FR.SessionMgr.register('1', {})") =
        ScoreReportCore { url ->
            if ("op=page_content" in url) pages[url.substringAfter("&pn=").toInt() - 1] else init
        }.getReportedGrade("0")

    private fun table(vararg rows: String) = rows.joinToString("", "<table>", "</table>") { row ->
        row.split("|").joinToString("", "<tr>", "</tr>") { "<td>$it</td>" }
    }

    @Test
    fun serverErrorPage() = runTest {
        val error = "<html><title>出错页面</title><iframe id=\"error_iframe\"></iframe></html>"
        assertEquals(Reason.SERVER_ERROR, assertFailsWith<ScoreReportException> { load(error) }.reason)
        assertEquals(Reason.SERVER_ERROR, assertFailsWith<ScoreReportException> { load(init = error) }.reason)
        // 后面的页出错也不能拿前几页当完整的成绩单
        val first = "<script>FR._p.reportTotalPage = 2;</script>" + table("2025-2026学年 第一学期", "课程|学分|成绩", "课A|2|90")
        assertEquals(Reason.SERVER_ERROR, assertFailsWith<ScoreReportException> { load(first, error) }.reason)
    }

    @Test
    fun unrecognizedPage() = runTest {
        listOf(
            "<html><body>请稍候</body></html>",
            table("编号|课程|学分|成绩", "1|课A|2|90"),
            table("课程|学分|成绩", "课A|2|90"),
        ).forEach { page ->
            assertEquals(Reason.UNRECOGNIZED, assertFailsWith<ScoreReportException>(page) { load(page) }.reason)
        }
    }

    @Test
    fun emptyTranscript() = runTest {
        assertEquals(emptyList(), load(table("课程|学分|成绩")))
        assertEquals(emptyList(), load(table("2025-2026学年 第一学期", "课程|学分|成绩")))
    }
}
