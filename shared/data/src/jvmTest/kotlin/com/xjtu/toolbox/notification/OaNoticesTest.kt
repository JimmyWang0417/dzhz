package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** OA 通知页：认得出才算数，认不出要说没取到。 */
class OaNoticesTest {

    private fun row(id: String, title: String, meta: String) =
        """<tr><td><a class="noa_list" onclick="gotodetail('$id')" title="$title">$title</a></td><td class="timedate1">$meta</td></tr>"""

    private fun html(pages: String, vararg rows: String) =
        "<html><body><table>${rows.joinToString("")}</table><p>$pages</p></body></html>"

    @Test
    fun `改版或验证页认不出来时算失败，搜不到东西不算`() {
        assertTrue(OaNotices.parsePage("<html><body>请完成验证后继续访问</body></html>", 1).failed)
        assertTrue(OaNotices.parsePage(html("页次:1/9页"), 1).failed)
        val nothing = OaNotices.parsePage(html("页次:<font>0</font>/<font>0</font>页"), 1, searching = true)
        assertFalse(nothing.failed)
        assertTrue(nothing.items.isEmpty())
    }

    /** 没写日期的那条照样列出来，标成没有日期，排在前一条旁边，不顶到最前面。 */
    @Test
    fun `没有日期的通知不丢`() {
        val page = OaNotices.parsePage(
            html("页次:1/1页", row("a", "关于放假安排的通知", "校长办公室（2026-12-20）"), row("b", "关于值班安排的通知", "保卫处")), 1,
        )
        assertEquals(listOf("关于放假安排的通知", "关于值班安排的通知"), page.items.map { it.title })
        assertEquals(listOf(true, false), page.items.map { it.dated })
        assertEquals(listOf("2026-12-20", "2026-12-20"), page.items.map { it.date.toString() })
        assertEquals(listOf(listOf("校长办公室"), emptyList()), page.items.map { it.tags })
    }

    @Test
    fun `检索第二页断了，保留第一页搜到的`() {
        var calls = 0
        val result = OaNotices.search("安排", 2) {
            if (++calls == 2) throw java.io.IOException("offline")
            html("页次:1/2页", row("a", "关于放假安排的通知", "校长办公室（2026-12-20）"))
        }
        assertEquals(2, calls)
        assertFalse(result.failed)
        assertEquals(1, result.items.size)
    }
}
