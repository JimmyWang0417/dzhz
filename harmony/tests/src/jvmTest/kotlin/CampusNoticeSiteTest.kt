package com.xjtu.toolbox.notification

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CampusNoticeSiteTest {
    private val source = NotificationSource.JWC
    private val origin = "https://dean.xjtu.edu.cn"
    private val rows = (1..3).joinToString("") {
        """<li><a href="/info/1002/$it.htm" title="通知标题第$it"><i>【考试】</i>缩略标题</a><span><b>09/2$it</b>2025</span></li>"""
    }
    private val list = """<div class="list_rnr"><ul>$rows</ul></div>"""
    private val form = """<form action='/search.jsp?wbtreeid=123'><input name='lucenenewssearchkey'></form>"""

    @Test fun boundedFetchMarksAnUnresponsiveSourceSkipped() = runTest {
        val http = HttpClient(MockEngine { kotlinx.coroutines.awaitCancellation() }) {
            followRedirects = false
        }
        try {
            val page = NotificationApi(KtorNoticePages(http)).getMergedNotificationsWithSkipped(listOf(source), 1, 100L)
            assertTrue(page.items.isEmpty())
            assertEquals(setOf(source), page.skipped)
        } finally { http.close() }
    }

    @Test fun nativeAdapterUsesSchoolSearchAndAnonymousRequests() = runTest {
        val urls = mutableListOf<String>()
        val http = HttpClient(MockEngine { call ->
            assertNull(call.headers[HttpHeaders.Cookie])
            assertNull(call.headers[HttpHeaders.Authorization])
            urls += call.url.toString()
            if (call.url.encodedPath == "/") respond(form)
            else respond("""<div><a href="/info/1002/9.htm">【考试】历史通知正文</a><span>2025-01-01</span></div>""")
        }) { followRedirects = false }
        try {
            val result = NotificationApi(KtorNoticePages(http)).search(listOf(source), "A+B")
            assertEquals(listOf("$origin/", "$origin/search.jsp?wbtreeid=123&searchScope=0&currentnum=1&newskeycode2=QStC"), urls)
            assertEquals("历史通知正文", result.items.single().title)
            assertEquals(listOf("考试"), result.items.single().tags)
        } finally { http.close() }
    }

    @Test fun splitDatesAndReversePaginationStayOnOrigin() {
        val site = CampusNoticeSite(source)
        val first = site.page(1, { false }) {
            assertEquals(source.baseUrl, it)
            list + """<span class="p_next"><a href="jxtz2/28.htm">下页</a></span>"""
        }
        assertTrue(first.hasMore)
        assertEquals(listOf("2025-09-21", "2025-09-22", "2025-09-23"), first.items.map { it.date.toString() })
        assertEquals("$origin/info/1002/1.htm", first.items.first().link)
        val second = site.page(2, { false }) {
            assertEquals("$origin/jxxx/jxtz2/28.htm", it)
            list + """<a href="//elsewhere.invalid/2.htm">下一页</a>"""
        }
        assertFalse(second.hasMore)
        assertEquals(3, second.items.size)
    }

    @Test fun undatedSearchFallsBackToTitleAndCancellationStopsTraversal() {
        val site = CampusNoticeSite(source)
        val result = site.search("标题 第2", 2, { false }) {
            when (it) {
                "$origin/" -> form
                source.baseUrl -> list
                else -> """<div><a href="/info/1002/20.htm">日期不完整通知</a><span>12-03</span></div>"""
            }
        }
        assertEquals("通知标题第2", result.single().title)
        assertFailsWith<CancellationException> { site.page(1, { false }) { throw CancellationException() } }
    }
}
