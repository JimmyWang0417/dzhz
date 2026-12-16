package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.notification.NotificationSource
import kotlinx.datetime.LocalDate
import kotlin.test.*

class OaParserTest {
    private val row = """
        <tr><td> · <a class="noa_list" href="#" onclick="gotodetail('X[Y')" title="通知 &amp; 公告">简略标题</a></td>
        <td align="right" class="timedate1" width="20%">教务处&nbsp;（2026-10-11）</td></tr>
    """.trimIndent()

    @Test
    fun titleDateDepartmentAndPaginationMatchCampusMarkup() {
        val result = parseOaPage(row + row + """页次:<font color="red">1</font>/<font color="red">2</font>页""", 1)
        assertFalse(result.failed)
        assertTrue(result.hasMore)
        val item = result.items.single()
        assertEquals("通知 & 公告", item.title)
        assertEquals(listOf("教务处"), item.tags)
        assertEquals(LocalDate(2026, 10, 11), item.date)
        assertEquals(NotificationSource.OA, item.source)
        assertEquals("https://oa.xjtu.edu.cn/zxgg_infonew.jsp?processInsId=X%5BY", item.link)
    }

    @Test
    fun finalPageFallsBackToAnchorTextAndNeverUsesAnExternalHref() {
        val fallback = row.replace("href=\"#\"", "href=\"https://example.invalid/\"")
            .replace(" title=\"通知 &amp; 公告\"", "")
            .replace("X[Y", "A?foo&x=1").replace("（2026-10-11）", "(2026-1-2)")
        val result = parseOaPage(fallback + "页次: 2 / 2 页", 2, searching = true)
        assertFalse(result.failed)
        assertFalse(result.hasMore)
        val notice = result.items.single()
        assertEquals("简略标题", notice.title)
        assertEquals(LocalDate(2026, 1, 2), notice.date)
        assertEquals("https://oa.xjtu.edu.cn/zxgg_infonew.jsp?processInsId=A%3Ffoo%26x%3D1", notice.link)
    }

    @Test
    fun errorOrRepeatedPageIsRetryableAndDoesNotLookLikeAnEmptySearch() {
        assertTrue(parseOaPage("<html>暂时无法访问</html>", 1, searching = true).failed)
        assertTrue(parseOaPage(row + "页次:1/3页", 2).failed)
        assertTrue(parseOaPage(row.replace("10-11", "02-31"), 1).failed)
        assertTrue(parseOaPage("页次:0/0页", 1).failed)
        val empty = parseOaPage("页次:0/0页", 1, searching = true)
        assertFalse(empty.failed)
        assertFalse(empty.hasMore)
        assertTrue(empty.items.isEmpty())
    }
}
