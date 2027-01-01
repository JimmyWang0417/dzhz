package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.OaNoticeRequest
import com.xjtu.toolbox.notification.OaNotices
import kotlinx.datetime.LocalDate
import kotlin.test.*

class OaParserTest {
    private val row = """
        <tr><td> · <a class="noa_list" href="#" onclick="gotodetail('X[Y')" title="通知 &amp; 公告">简略标题</a></td>
        <td align="right" class="timedate1" width="20%">教务处&nbsp;（2026-10-11）</td></tr>
    """.trimIndent()

    @Test
    fun titleDateDepartmentAndPaginationMatchCampusMarkup() {
        val result = OaNotices.parsePage(row + row + """页次:<font color="red">1</font>/<font color="red">2</font>页""", 1)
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
        val result = OaNotices.parsePage(fallback + "页次: 2 / 2 页", 2, searching = true)
        assertFalse(result.failed)
        assertFalse(result.hasMore)
        val notice = result.items.single()
        assertEquals("简略标题", notice.title)
        assertEquals(LocalDate(2026, 1, 2), notice.date)
        assertEquals("https://oa.xjtu.edu.cn/zxgg_infonew.jsp?processInsId=A%3Ffoo%26x%3D1", notice.link)
    }

    @Test
    fun errorOrRepeatedPageIsRetryableAndDoesNotLookLikeAnEmptySearch() {
        assertTrue(OaNotices.parsePage("<html>暂时无法访问</html>", 1, searching = true).failed)
        assertTrue(OaNotices.parsePage(row + "页次:1/3页", 2).failed)
        assertTrue(OaNotices.parsePage(row + "页次:2/1页", 2).failed)
        assertTrue(OaNotices.parsePage(row + "页次:1/9999999999页", 1).failed)
        val undated = OaNotices.parsePage(row.replace("10-11", "02-31"), 1)
        assertFalse(undated.failed)
        assertFalse(undated.items.single().dated)
        assertTrue(OaNotices.parsePage("页次:0/0页", 1).failed)
        val empty = OaNotices.parsePage("页次:0/0页", 1, searching = true)
        assertFalse(empty.failed)
        assertFalse(empty.hasMore)
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun listRequestsUseGetAndOnlyAddPageNumberAfterPageOne() {
        val requests = mutableListOf<OaNoticeRequest>()
        val first = OaNotices.page(0) {
            requests += it
            row + "页次:1/2页"
        }
        val second = OaNotices.page(2) {
            requests += it
            row + "页次:2/2页"
        }
        val index = NotificationSource.OA.baseUrl
        assertEquals(listOf(index, "$index?strPageNo=2"), requests.map { it.url })
        assertTrue(requests.all { it.form == null && it.headers.getValue("User-Agent").isNotBlank() })
        assertTrue(first.hasMore)
        assertFalse(second.hasMore)
    }

    @Test
    fun searchEncodesFormPaginatesDeduplicatesAndSortsByDate() {
        val requests = mutableListOf<OaNoticeRequest>()
        val newer = row.replace("X[Y", "ABC").replace("10-11", "10-12").replace("通知 &amp; 公告", "更新的公告")
        val result = OaNotices.search("  测试 A+B&  ", pages = 3) {
            requests += it
            if (requests.size == 1) row + "页次:1/2页" else row + newer + "页次:2/2页"
        }
        val index = NotificationSource.OA.baseUrl
        val firstForm = "_ggzt=%E6%B5%8B%E8%AF%95+A%2BB%26&_fromdeptname="
        assertEquals(listOf(firstForm, "$firstForm&strPageNo=2"), requests.map { it.form })
        assertTrue(requests.all { it.url == index && it.headers["Referer"] == index })
        assertTrue(requests.all { it.headers["Content-Type"] == "application/x-www-form-urlencoded" })
        assertEquals(listOf("更新的公告", "通知 & 公告"), result.items.map { it.title })
        assertFalse(result.failed)
    }

    @Test
    fun searchStopsOnInvalidLaterPageAndSkipsBlankQueries() {
        var calls = 0
        val invalid = OaNotices.search("通知", pages = 3) {
            calls++
            row + "页次:1/2页"
        }
        assertEquals(2, calls)
        assertFalse(invalid.failed)
        assertEquals(1, invalid.items.size)
        assertTrue(OaNotices.search("  ") { error("Blank query must not make a request") }.items.isEmpty())
    }

    @Test
    fun ignoresDetailHandlersOutsideTheNoticeAnchor() {
        val wrongAnchor = row.replace("onclick=\"gotodetail('X[Y')\"", "")
            .replace("</td>", "<a onclick=\"gotodetail('unrelated')\">其他链接</a></td>")
        assertTrue(OaNotices.parsePage(wrongAnchor, 1).failed)
    }
}
