package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.html.dom.HtmlDom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlin.test.*

class LibraryPortableTest {
    private val url = LibraryPages.BASE_URL + "/my/"
    private val empty = "<html><body><div>暂无预约，今日累计 120 人次</div></body></html>"
    private fun page(html: String) = LibraryBookingQuery.Page(html, url)

    @Test fun campusUsesSelectedOptionAndPreservesContactFields() {
        val html = """
            <form><input name="csrf_token" value="abc&amp;xy">
            <input id="email" value="test+mock@example.invalid"><input id="tel" value="">
            <select id="rplace"><option value="east">兴庆</option>
            <option selected value="west">雁塔</option></select></form>
        """
        assertEquals("west", LibraryPages.selectedCampus(html)?.id)
        val target = requireNotNull(LibraryCampus.byId("east"))
        assertEquals(mapOf("csrf_token" to "abc&xy", "email" to "test+mock@example.invalid",
            "tel" to "", "rplace" to "east", "subit" to "确认"), LibraryPages.campusForm(html, target))
        for (key in listOf("csrf_token", "email", "tel"))
            assertNull(LibraryPages.campusForm(html.replace(key, "unknown"), target))
    }

    @Test fun historyAndCurrentCardsStaySeparate() {
        fun card(kind: String, seat: String) = """
            <div class="row $kind more">
              <div class="cta-contents col"><h4>2026/8/2</h4><h4>测试馆</h4><hr>一区&nbsp;$seat</div>
              <div class="cta-button"><h3 class="title">无关</h3><h3>使用中</h3></div>
            </div>
        """
        val html = card("notwell", "019") + card("well", "A05")
        val booking = assertIs<LibraryPages.MyPage.Booked>(LibraryPages.parseMyPage(html, url))
        assertEquals("A05", booking.info.seatId)
        assertEquals(listOf("019", "A05").map { LibraryCard("2026-08-02", "测试馆", "一区", it, "使用中") },
            LibraryPages.parseCards(html, url))
    }

    @Test fun scriptIsInertAndFormActionsUseFinalUrl() {
        val html = """
            <body>一区 A005 预约状态: 使用中
            <form action="/my/?midleave=1&amp;ri=77"><input type="submit" value="中途离开"></form>
            <script>var url = "/my/?cancel=1&ri=" + 77; /* 暂无预约 */</script></body>
        """
        assertFalse("暂无预约" in HtmlDom.parseWithScriptData(html).text())
        assertTrue(HtmlDom.parseDocument(html).elements().none { it.scriptData != null })
        val booking = assertIs<LibraryPages.MyPage.Booked>(LibraryPages.parseMyPage(html, url))
        assertEquals(url + "?midleave=1&ri=77", booking.info.actionUrls["中途离开"])
        assertEquals(url + "?cancel=1&ri=77", booking.info.actionUrls["取消预约"])
    }

    @Test fun interruptedLookupCannotPublishOrTryAnotherAddress() {
        for (failure in listOf(CancellationException("cancelled"), AccountSwitchedException("test"))) {
            var calls = 0
            val result = runCatching { runBlocking {
                LibraryBookingQuery.fetch(emptySet(), { calls++; throw failure }, { _, _, _ -> fail() })
            } }
            assertSame(failure, result.exceptionOrNull())
            assertEquals(1, calls)
        }
    }

    @Test fun expiredSessionIsNotAnEmptyBooking() = runBlocking {
        val expired = object : Exception(), SessionExpiredFailure {}
        var calls = 0
        val result = LibraryBookingQuery.fetch(emptySet(), { calls++; throw expired })
        assertSame(expired, result.exceptionOrNull())
        assertEquals(1, calls)
    }

    @Test fun onlyRecognizedPageReachesHistory() = runBlocking {
        val calls = mutableListOf<String>()
        var recorded = 0
        val result = LibraryBookingQuery.fetch(emptySet(), { path ->
            calls.add(path)
            when (calls.size) {
                1 -> page("""<form id="loginForm">暂无预约，今日累计 120 人次</form>""" + empty)
                2 -> page("<div class='well'><h3>无法读取当前预约，请稍后重试</h3></div>".padEnd(80))
                else -> page(empty)
            }
        }) { html, _, booking -> assertNull(booking); assertEquals(empty, html); recorded++ }
        assertEquals(listOf("/my/", "/seat/my/", "/seat/my"), calls)
        assertEquals(1, recorded)
        assertNull(result.getOrThrow())
    }

    @Test fun emptyEntryApplicationsStopFallback() = runBlocking {
        var calls = 0
        val result = LibraryBookingQuery.fetch(emptySet(), {
            calls++
            page("<html><body><h3>您的历史申请记录：</h3><div>暂无入馆申请</div></body></html>")
        })
        assertNull(result.getOrThrow())
        assertEquals(1, calls)
    }

    @Test fun emptyHistoryCannotHideErrorsOrActions() = runBlocking {
        for (prefix in listOf("无法读取当前预约", """<a href="/my/?cancel=1&ri=1">取消预约</a>""")) {
            val html = "<html><body>$prefix<div>暂无入馆申请</div></body></html>".padEnd(80)
            assertTrue(LibraryBookingQuery.fetch(emptySet(), { page(html) }).isFailure)
        }
    }

    @Test fun missingPageIsNotSuccessfulCancellation() = runBlocking {
        val result = LibraryBookingQuery.fetch(emptySet(), { page("<body>暂无可用服务，请稍后再试</body>".padEnd(80)) })
        assertTrue(result.isFailure)
    }

    @Test fun seatQueryNeverFollowsArbitraryQrContent() {
        assertEquals("/qavail/?seat=019&sp=a_b", LibrarySeatQr("019", "a_b").availabilityPath())
        assertFailsWith<IllegalArgumentException> { LibrarySeatQr("019&ri=2", "a").availabilityPath() }
        val title = "<head><title>图书馆图书预约系统</title></head>"
        val status = "<body>座位号：019<br>预约状态: <strong>空闲</strong></body>"
        assertEquals(LibrarySeatStatus.Known("空闲"), LibrarySeatPage.checked(title + status))
        assertFailsWith<kotlinx.io.IOException> { LibrarySeatPage.checked(status) }
        assertEquals(LibrarySeatStatus.NotFound, LibrarySeatPage.checked(title + "<body>没有该座位</body>"))
    }

    @Test fun silentReaderCannotChangeCampusOrInterruptForegroundFloorSelection() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<LibraryRequest>()
        val api = LibraryService(exchange = { request ->
            requests += request
            if (requests.size == 1) {
                started.complete(Unit)
                release.await()
            }
            LibraryResponse(request.url, 200, """{"sp":{},"scount":{},"seat":{}}""")
        })
        val reader = api.silentReader()
        val foreground = async { api.getSeats("north2east") }
        kotlinx.coroutines.withTimeout(3000L) { started.await() }
        val background = async(start = CoroutineStart.UNDISPATCHED) { reader.getFloorAreas("yanta2floor") }
        try {
            assertEquals(1, requests.size)
        } finally {
            release.complete(Unit)
        }
        foreground.await()
        background.await()
        assertContains(requests[1].url, "/qseat?")
        assertContains(requests[2].url, "yanta2floor")
        assertFalse(requests[2].interactive)
        runCatching { reader.bookSeat("A01", "north2east", autoSwap = false) }
        assertFalse(requests.any { it.mode == LibraryRequest.Mode.CHANGE })
    }

    @Test fun mutationRedirectRequiresAConfirmedSeat() = runBlocking {
        val requests = mutableListOf<LibraryRequest>()
        val otherBooking = """
            <div class="well"><div class="cta-contents"><hr>一区&nbsp;A02</div>
            <div class="cta-button"><h3>已预约</h3></div></div>
        """
        val api = LibraryService(exchange = { call ->
            requests.add(call)
            if (call.mode == LibraryRequest.Mode.CHANGE) {
                LibraryResponse(call.url, 302, "") { if (it == "Location") url else null }
            } else LibraryResponse(call.url, 200, otherBooking)
        })
        val result = api.bookSeat("A01", "north2east", autoSwap = false)
        assertFalse(result.success)
        assertContains(result.message, "暂未确认")
        assertEquals(listOf(LibraryRequest.Mode.CHANGE, LibraryRequest.Mode.READ), requests.map { it.mode })
        assertFalse(api.executeAction("https://example.invalid/my/?cancel=1&ri=12").success)
        assertFalse(api.executeAction("$url?cancel=1&ri=12&another=1").success)
        assertEquals(2, requests.size)
    }

    @Test fun restoringTheCampusNeverStartsInteractiveLogin() = runBlocking {
        val form = """
            <form><input name="csrf_token" value="test"><input id="email" value=""><input id="tel" value="">
            <select id="rplace"><option value="east" selected>兴庆</option></select></form>
        """
        val calls = mutableListOf<LibraryRequest>()
        val service = LibraryService(exchange = { request ->
            assertFalse(request.interactive)
            calls.add(request)
            if (request.mode == LibraryRequest.Mode.CHANGE) LibraryResponse(request.url, 303, "")
            else LibraryResponse(request.url, 200, form)
        })
        assertTrue(service.switchCampus(LibraryCampus.XINGQING, interactive = false))
        assertEquals(listOf(LibraryRequest.Mode.READ, LibraryRequest.Mode.CHANGE, LibraryRequest.Mode.READ), calls.map { it.mode })
    }

    @Test fun layoutRejectsNonFiniteCoordinates() {
        val layout = LibraryPages.parseSeatLayout("""{"A":["NaN",0,1,1],"B":[0,1,"Infinity",1],"C":[0,1,1,1]}""")
        assertEquals(listOf("C"), layout.seats.map { it.seatId })
    }
}
