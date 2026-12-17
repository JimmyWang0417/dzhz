package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.PortalRedirect
import com.xjtu.toolbox.auth.TextbookRequest
import com.xjtu.toolbox.auth.textbookPage
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.jiaocai1.Jiaocai1SearchField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TextbookQueryTest {
    private val portal = "https://jiaocai1.lib.xjtu.edu.cn/front/user/portalLogin"
    private fun jump(url: String) = """<script>var logoutUrl = "$url";</script>"""

    @Test
    fun catalogUsesOriginalQueryEncodingAndExtractsTheFullTextIdentifier() = runTest {
        val core = JiaocaiApiCore { url, headers, form ->
            assertNull(form)
            assertEquals("XMLHttpRequest", headers["X-Requested-With"])
            assertEquals("https://jiaocai.lib.xjtu.edu.cn/", headers["Referer"])
            if ("/engine2/d/" in url) {
                assertEquals("https://jiaocai.lib.xjtu.edu.cn/engine2/d/12/5/0/1?pageId=13858&engineInstanceId=5", url)
                """<a href="http://jiaocai1.lib.xjtu.edu.cn:9088/guajie/common?ssno=42&channel=100">原书</a>"""
            } else {
                assertEquals("https://jiaocai.lib.xjtu.edu.cn/engine2/search/search-list?wfwfid=17071&keyWord=%E4%B9%A6+A%2BB&pageIndex=2&pageSize=20&pageId=13858&searchStrategy=0&searchId=10700", url)
                """{"data":{"dataList":[{"id":"general_12","appId":1,"engineInstanceId":5,"title":"<b>原书</b>","content":"教材名称：原书<br/>编者：张老师"}]}}"""
            }
        }
        val book = core.search("书 A+B", page = 2).single()
        assertEquals("原书", book.title)
        assertEquals(mapOf("教材名称" to "原书", "编者" to "张老师"), book.fields)
        assertEquals("42", core.fetchSsno(book))
        assertNull(core.fetchSsno(book.copy(id = "../unrelated")))
    }

    @Test
    fun librarySearchSharesTheReadFormAfterTheRecognizedPortalHop() = runTest {
        var established = false
        val calls = mutableListOf<String>()
        val core = Jiaocai1ApiCore(TextbookRequest { url, headers, form ->
            calls += url
            if (url == portal) {
                assertNull(form)
                assertEquals(emptyMap(), headers)
                established = true
                "登录完成"
            } else {
                assertEquals("https://jiaocai1.lib.xjtu.edu.cn/front/book/search/index", url)
                assertEquals(listOf(
                    "cpage" to "2", "stype" to "1", "orderField" to "0", "sw" to "C++",
                    "searchField" to Jiaocai1SearchField.BOOK_NAME.key, "cls" to "TP",
                ), form)
                if (!established) jump(portal)
                else """<ul data-cpage="2" data-sum-page="3" data-totalrow="17">
                  <li><a href="/front/reader/goRead?ssno=42" title="编程导论"></a><dd>作者：甲</dd></li>
                </ul>"""
            }
        })
        val result = core.search("C++", cls = "TP", page = 2)
        assertEquals(listOf(calls.first(), portal, calls.first()), calls)
        assertEquals(2, result.currentPage)
        assertEquals(17, result.totalRows)
        assertEquals("编程导论", result.books.single().title)
        assertEquals("甲", result.books.single().author)
    }

    @Test
    fun portalStopsAtUnrecognizedTargetsAndPropagatesCancellation() = runTest {
        for (url in listOf(
            "http://jiaocai1.lib.xjtu.edu.cn/", "https://jiaocai1.lib.xjtu.edu.cn:9088/x",
            "https://login.xjtu.edu.cn@outside.test/", "https://user@login.xjtu.edu.cn/",
            "https://portal.chaoxing.com/",
        )) {
            assertNull(PortalRedirect.nextHop(jump(url)))
            assertFailsWith<AuthExpiredException> {
                textbookPage(TextbookRequest { target, _, _ ->
                    assertEquals(portal, target)
                    jump(url)
                }, portal, emptyMap())
            }
        }
        assertFailsWith<CancellationException> {
            PortalRedirect.follow(jump(portal), "test") { throw CancellationException("leave") }
        }
    }

    @Test
    fun readerRequestsCoalesceOnlyForTheSameAccountSession() = runTest {
        var calls = 0
        val firstEntered = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<Unit>()
        val read = TextbookRequest { url, _, _ ->
            check("ssno=42" in url)
            calls++
            firstEntered.complete(Unit)
            reply.await()
            """
            <title>编程导论</title>
            var pages = [[1,0],[1,0],[1,0],[1,0],[1,0],[1,2],[1,0],[1,0]];
            var bookPages = 2;
            jpgPath: "pages/",
            """.trimIndent()
        }
        val session = Any()
        val first = async { Jiaocai1ApiCore(read, session = session).openBook("42") }
        firstEntered.await()
        val duplicate = async { Jiaocai1ApiCore(read, session = session).openBook("42") }
        val different = async { Jiaocai1ApiCore(read, session = Any()).openBook("42") }
        testScheduler.runCurrent()
        assertEquals(2, calls)
        reply.complete(Unit)
        assertEquals(2, assertNotNull(first.await()).pages.size)
        assertEquals(first.await(), duplicate.await())
        assertEquals(first.await(), different.await())
    }
}
