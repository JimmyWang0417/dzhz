package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CampusServicesTest {
    @Test
    fun roomsKeepCampusAndBuildingAndSkipMissingNames() {
        val rooms = parseRooms("""
            {
              "甲校区":{"教学楼":{"null":{"status":[0]},"不可用":null,"101":{"size":"48","status":[1,0,0]}}},
              "乙校区":{"教学楼":{"101":{"status":[0,1]},"102":{"status":[]},"103":{"status":[1,"未知",0]}}}
            }
        """)
        assertEquals(2, rooms.size)
        assertEquals(listOf(48, 0), rooms.map { it.size })
        assertEquals(listOf("甲校区 · 教学楼 · 101", "乙校区 · 教学楼 · 101"), rooms.map { it.name })
        assertEquals(listOf(1, 0, 0), rooms.first().status)
        assertFailsWith<IllegalStateException> { parseRooms("{}") }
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
        val result = todos { url, form ->
            assertEquals("https://lms-new.xjtu.edu.cn/api/todos?no-intercept=true", url)
            assertNull(form)
            """{"todo_list":[{"title":"作业","course_name":"课程甲","end_time":null}]}"""
        }
        assertEquals("作业", result.single().title)
        assertEquals("课程甲", result.single().detail.trim())
        assertTrue(todos { _, _ -> """{"todo_list":[]}""" }.isEmpty())
        assertFailsWith<NoSuchElementException> { todos { _, _ -> "{}" } }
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
        val source = CalendarSource({ url, form ->
            assertEquals("https://workflow.xjtu.edu.cn/selectpage/site/calendar/getData", url)
            assertNull(form)
            body
        }, store)
        try {
            assertNull(source.cachedTerms())
            val saved = source.terms()
            assertEquals(2, saved.single().totalWeeks)
            assertEquals("校庆", saved.single().events.single().name)
            for (bad in listOf("""{"e":1}""", """{"e":0,"d":{"semesters":[]}}""")) {
                body = bad
                assertFailsWith<IllegalStateException> { source.terms() }
                assertEquals(saved, source.cachedTerms())
            }
            val cancelled = CalendarSource({ _, _ -> throw CancellationException() }, store)
            assertFailsWith<CancellationException> { cancelled.terms() }
            assertEquals(saved, cancelled.cachedTerms())
        } finally {
            store.clear()
        }
    }
}
