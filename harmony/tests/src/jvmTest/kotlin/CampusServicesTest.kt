package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.emptyroom.*
import com.xjtu.toolbox.lms.LMS_TODOS_PATH
import com.xjtu.toolbox.lms.parseLmsTodos
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.datetime.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CampusServicesTest {
    @Test
    fun roomsKeepCampusAndBuildingAndSkipMissingNames() = runTest {
        var calls = 0
        val source = CdnRoomSource { url ->
            assertEquals("https://gh-release.xjtutoolbox.com/?file=static/empty_room/" + url.substringAfterLast("/"), url)
            calls++
            RoomResponse(200, """
                {
                  "甲校区":{"教学楼":{"null":{"status":[0]},"不可用":null,"101":{"size":"48","status":[1,0,0]}}},
                  "乙校区":{"教学楼":{"101":{"status":[0,1]},"102":{"status":[]},"103":{"status":[1,"未知",0]}}}
                }
            """)
        }
        val date = source.availableDates().first()
        suspend fun rooms(campus: String) = source.rooms(campus, setOf("教学楼"), date, false, false) { _, _ -> }
        assertEquals(RoomInfo("101", 48, listOf(1, 0, 0)), rooms("甲校区").single())
        assertEquals(RoomInfo("101", 0, listOf(0, 1)), rooms("乙校区").single())
        assertEquals(48, source.seatCount("教学楼-101"))
        assertEquals(48, source.seatCount("101"))
        assertNull(source.seatCount("不存在"))
        assertFailsWith<NoDataException> { rooms("不存在") }
        assertEquals(1, calls)
    }

    @Test
    fun roomsRetainGoodSnapshotUntilSuccessfulRefresh() = runTest {
        var response = RoomResponse(200, """{"甲":{"楼":{"A":{"status":[1]}}}}""")
        val source = CdnRoomSource { response }
        val date = source.availableDates().first()
        val buildings = setOf("楼")
        suspend fun fetch(force: Boolean) = source.rooms("甲", buildings, date, false, force) { _, _ -> }
        val initial = fetch(false)
        for (bad in listOf(RoomResponse(200, "{}"), RoomResponse(200, """{"code":-1}"""), RoomResponse(503, ""), RoomResponse(404, ""))) {
            response = bad
            assertFails { fetch(true) }
            assertEquals(initial, source.readStaleRooms("甲", buildings, date, false)?.first)
            assertNull(source.readStaleRooms("甲", buildings, date, true))
        }
        response = RoomResponse(200, """{"甲":{"楼":{"B":{"status":[0]}}}}""")
        assertEquals("B", fetch(true).single().name)
        assertEquals("B", fetch(false).single().name)
        val cancelled = CdnRoomSource { throw CancellationException() }
        assertFailsWith<CancellationException> { cancelled.seatCount("楼-101") }
    }

    @Test
    fun tomorrowSnapshotRefreshesAfterMidnightAndRefusesInvalidDates() {
        var day = LocalDate.parse("2026-09-01")
        val cdn = RoomCdn(today = { day })
        val tomorrow = "2026-09-02"
        var calls = 0
        val get = { url: String ->
            assertEquals("https://gh-release.xjtutoolbox.com/?file=static/empty_room/2026-09-02.json", url)
            calls++
            RoomResponse(200, """{"甲":{}}""")
        }
        assertEquals(listOf("2026-09-01", tomorrow), cdn.dates())
        cdn.day(tomorrow, get = get)
        cdn.day(tomorrow, get = get)
        assertEquals(1, calls)
        day = LocalDate.parse(tomorrow)
        cdn.day(tomorrow, get = get)
        assertEquals(2, calls)
        assertFails { cdn.day("../private", get = get) }
        assertEquals(2, calls)
    }

    private fun cardChannel(
        tokens: Map<String, String> = emptyMap(),
        reply: (String) -> String,
    ) = object : SiteChannel {
        override val siteName = "校园卡"
        override val loginEpoch = 0L
        override fun token(name: String) = tokens[name]
        override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
        override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
            SiteReply(200, request.url, reply(request.url).encodeToByteArray())
        override suspend fun image(url: String, referer: String?): ByteArray? = null
    }

    private fun cardApi(body: String) = CampusCardApi(
        cardChannel(mapOf("card_account" to "fixture", "user_name" to "tester", "student_no" to "123")) { url ->
            assertEquals("https://ncard.xjtu.edu.cn/berserker-app/ykt/tsm/queryCard?synAccessSource=h5", url)
            body
        },
    )

    @Test
    fun cardBalancesUseCentsAndRespectLossAndFreezeFlags() = runTest {
        val card = cardApi("""{"code":200,"data":{"card":[
            {"barflag":1,"freezeflag":"1","elec_accamt":"1234","unsettle_amount":25},
            {"elec_accamt":88,"unsettle_amount":0}
        ]}}""").getCardInfo()
        assertEquals(12.34, card.balance)
        assertEquals(0.25, card.pendingAmount)
        assertTrue(card.lostFlag)
        assertTrue(card.frozenFlag)
    }

    @Test
    fun invalidCardOrExpiredSessionCannotShowFakeZeroBalance() = runTest {
        assertFailsWith<AuthExpiredException> { cardApi("""{"code":"401"}""").getCardInfo() }
        assertFailsWith<RuntimeException> { cardApi("""{"code":500}""").getCardInfo() }
        assertFailsWith<RuntimeException> { cardApi("""{"code":200,"data":{"card":[]}}""").getCardInfo() }
        assertFailsWith<RuntimeException> {
            cardApi("""{"code":"200","data":{"card":[{"elec_accamt":false,"unsettle_amount":0}]}}""").getCardInfo()
        }
    }

    @Test
    fun turnoverUsesOriginalDatesAndRejectsInvalidCounts() = runTest {
        var count = "31"
        var calls = 0
        val api = CampusCardApi(
            cardChannel { url ->
                calls++
                assertEquals("https://ncard.xjtu.edu.cn/berserker-search/search/personal/turnover" +
                    "?size=30&current=2&timeFrom=2026-01-01&timeTo=2026-01-02&synAccessSource=h5", url)
                """{"code":200,"data":{"total":$count,"records":[
                    {"tranamt":125,"typeFrom":"2","cardBalance":750}]}}"""
            },
        )
        val from = LocalDate(2026, 1, 1)
        val to = LocalDate(2026, 1, 2)
        assertFailsWith<IllegalArgumentException> { api.getTransactions(to, from, 2, 30) }
        assertEquals(0, calls)
        val result = api.getTransactions(from, to, 2, 30)
        assertEquals(31, result.first)
        assertEquals(-1.25, result.second.single().amount)
        assertEquals(7.5, result.second.single().balance)
        for (invalid in listOf("4294967297", "-1", "0")) {
            count = invalid
            assertFailsWith<RuntimeException> { api.getTransactions(from, to, 2, 30) }
        }
    }

    @Test
    fun todoContractDistinguishesEmptyFromMissingAndHandlesNoDeadline() = runTest {
        suspend fun todos(http: Transport) = parseLmsTodos(http.lmsResponse(LMS_TODOS_PATH, null))
        val result = todos { url, form ->
            assertEquals("https://lms-new.xjtu.edu.cn/api/todos?no-intercept=true", url)
            assertNull(form)
            """{"todo_list":[{"title":"作业","course_name":"课程甲","end_time":null}]}"""
        }
        assertEquals("作业", result.single().title)
        assertEquals("课程甲", result.single().courseName)
        assertNull(result.single().endTime)
        assertTrue(todos { _, _ -> """{"todo_list":[]}""" }.isEmpty())
        val missing = assertFailsWith<RuntimeException> { todos { _, _ -> "{}" } }
        assertTrue("todo_list" in missing.message.orEmpty())
        assertFailsWith<Expired> { todos { _, _ -> """{"code":401}""" } }
        assertFailsWith<Expired> { todos { _, _ -> "<!DOCTYPE html>" } }
    }

    @Test
    fun calendarRetainsGoodSnapshotOnErrorsAndCancellation() = runTest {
        val store = keyValueStore("harmony-calendar-test").apply { clear() }
        val valid = """{"e":0,"d":{"semesters":[{
            "year":"2026-2027","name":"秋季","start_date":"2026-09-07","exam_end":"2026-09-20",
            "holidays":[{"title":"校庆","start_date":"2026-09-11"}]
        }]}}"""
        var body = valid
        val source = SchoolCalendarSourceCore(store = { store }) { url ->
            assertEquals("https://workflow.xjtu.edu.cn/selectpage/site/calendar/getData", url)
            body
        }
        try {
            assertNull(source.cachedTerms())
            val legacy = SchoolCalendarSourceCore(store = { store }, legacyBody = { valid }) { error("offline") }
            val saved = source.terms()
            assertEquals(2, saved.single().totalWeeks)
            assertEquals("校庆", saved.single().events.single().name)
            assertEquals(saved, source.cachedTerms())
            body = """{"e":1}"""
            assertFailsWith<IllegalStateException> { source.terms() }
            assertEquals(saved, source.cachedTerms())
            body = """{"e":0,"d":{"semesters":[]}}"""
            assertTrue(source.terms().isEmpty())
            assertEquals(saved, source.cachedTerms())
            val cancelled = SchoolCalendarSourceCore(store = { store }) { throw CancellationException() }
            assertFailsWith<CancellationException> { cancelled.terms() }
            assertEquals(saved, cancelled.cachedTerms())
            val other = SchoolCalendarSourceCore("https://example.invalid", store = { error("no shared cache") }) { valid }
            assertEquals(saved, other.terms())
            assertNull(other.cachedTerms())
            val denied = SchoolCalendarSourceCore(store = { error("read only") }) { valid }
            assertEquals(saved, denied.terms())
            assertNull(denied.cachedTerms())
            store.putString("terms_body", "broken")
            assertNull(source.cachedTerms())
            store.clear()
            assertEquals(saved, legacy.cachedTerms())
            body = valid.replace("校庆", "更新")
            source.terms()
            assertEquals("更新", legacy.cachedTerms()!!.single().events.single().name)
        } finally {
            store.clear()
        }
    }
}
