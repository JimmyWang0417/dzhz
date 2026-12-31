package com.xjtu.toolbox.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteSearchParseTest {

    private fun parse(body: String) =
        VsbSearch.parse("<html><body>$body</body></html>", "https://gs.xjtu.edu.cn/", NotificationSource.GS, 1)

    /** 研究生院、法学院等站的字段名多一截；登录框也是 jsp 表单，不能当成搜索。 */
    @Test
    fun `检索表单的两种字段名都认，别的表单不认`() {
        fun form(field: String) = """<form action="/ssjgy.jsp?wbtreeid=1111"><input name="$field"><input name="showkeycode"></form>"""
        assertEquals("ssjgy.jsp?wbtreeid=1111", VsbSearch.action(form("lucenenewssearchkey")))
        assertEquals("ssjgy.jsp?wbtreeid=1111", VsbSearch.action(form("lucenenewssearchkeyword")))
        assertEquals(null, VsbSearch.action(form("password")))
    }

    /** 第二页断了，第一页搜到的不能跟着丢；第一页就断才算失败。 */
    @Test
    fun `后面的页取不到时保留已经搜到的`() {
        val row = """<ul><li><a href="info/1011/1.htm">第一条通知的标题</a><span>2026-09-20</span></li></ul><a href="?currentnum=2">2</a>"""
        val site = CampusNoticeSite(NotificationSource.PHY)
        fun search(failingPage: Int) = site.search("通知", 2, { false }) { url ->
            when {
                url.endsWith(".cn/") -> """<form action="ssjg.jsp?wbtreeid=1001"><input name="lucenenewssearchkey"></form>"""
                "currentnum=$failingPage" in url -> throw java.io.IOException("offline")
                else -> row
            }
        }
        assertEquals(listOf("第一条通知的标题"), search(failingPage = 2).map { it.title })
        assertTrue(runCatching { search(failingPage = 1) }.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `标题包一层 div 时往上找日期，且不拿标题里的日期`() {
        val r = parse(
            """<ul>
              <li><div class="title"><a href="info/1011/1.htm">关于2025年5月1日放假安排的通知</a></div><span>2026-09-20</span></li>
              <li><div class="title"><a href="info/1011/2.htm">第二条通知的标题</a></div><span>2026-09-18</span></li>
            </ul>"""
        )
        assertEquals(listOf("2026-09-20", "2026-09-18"), r.page.items.map { it.date.toString() })
    }

    @Test
    fun `没有逐条行容器时不给每条都套上第一个日期`() {
        val r = parse(
            """<div class="list">
              <a href="info/1011/1.htm">第一条通知的标题</a><span>2026-09-20</span>
              <a href="info/1011/2.htm">第二条通知的标题</a><span>2026-09-18</span>
            </div>"""
        )
        assertTrue(r.page.items.isEmpty())
        assertEquals(2, r.undatedHits)
    }
}
