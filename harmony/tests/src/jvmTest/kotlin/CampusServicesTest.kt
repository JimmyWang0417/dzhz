package com.xjtu.toolbox.harmony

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

    @Test
    fun cardBalancesUseCentsAndRespectLossAndFreezeFlags() = runTest {
        val result = cardInfo { url, form ->
            assertEquals("https://ncard.xjtu.edu.cn/berserker-app/ykt/tsm/queryCard?synAccessSource=h5", url)
            assertNull(form)
            """{"code":200,"data":{"card":[
              {"barflag":1,"elec_accamt":"1234","unsettle_amount":25},
              {"freezeflag":"1","elec_accamt":88,"unsettle_amount":0}
            ]}}"""
        }
        assertEquals(2, result.size)
        assertContains(result.first().title, "12.34")
        assertContains(result.first().detail, "0.25")
        assertContains(result.first().detail, "已挂失")
        assertContains(result.last().detail, "已冻结")
    }

    @Test
    fun invalidCardOrExpiredSessionCannotShowFakeZeroBalance() = runTest {
        assertFailsWith<Expired> { cardInfo { _, _ -> """{"code":"401"}""" } }
        assertFailsWith<RuntimeException> { cardInfo { _, _ -> """{"code":500}""" } }
        assertFailsWith<IllegalStateException> { cardInfo { _, _ -> """{"code":200,"data":{"card":[]}}""" } }
        assertFailsWith<RuntimeException> {
            cardInfo { _, _ -> """{"code":"200","data":{"card":[{"elec_accamt":false,"unsettle_amount":0}]}}""" }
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
