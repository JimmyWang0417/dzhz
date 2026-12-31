package com.xjtu.toolbox.agent

import com.xjtu.toolbox.calendar.CalendarEvent
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.*

class CalendarAgentQueriesTest {
    private val monday = LocalDate(2026, 9, 14)
    private val summer = SchoolTerm(
        "T1", monday, LocalDate(2026, 12, 20), "秋学期", "2026-2027", 14, 70,
        listOf(CalendarEvent("1", monday, LocalDate(2026, 9, 15), "报到", "带证件", 2, "")),
    )
    private val spring = SchoolTerm(
        "T2", LocalDate(2027, 3, 1), LocalDate(2027, 6, 6), "春学期", "2026-2027", 14, 70, emptyList(),
    )
    private val cache = DemoScheduleHost().cache(null).also {
        ScheduleCache.writeCurrentTerm(it, "T1")
        ScheduleCache.writeStartDate(it, "T1", monday)
    }
    private fun queries(weeks: Int? = null, load: suspend () -> List<SchoolTerm> = { listOf(summer, spring) }) =
        CalendarAgentQueries(cache, object : SchoolCalendarSource {
            override suspend fun terms() = load()
        }, weeks)

    @Test fun includesClockPeriodAndCalendarEvents() = runTest {
        val text = queries().query(buildJsonObject {}, LocalDateTime(2026, 9, 21, 8, 5))
        assertContains(text, "2026-09-21 08:05")
        assertContains(text, "第2周（起始 2026-09-14，开学至今 7 天）")
        assertContains(text, "作息：第1节")
        assertContains(text, "夏季")
        assertContains(text, "报到：2026-09-14 至 2026-09-15（2天）；带证件")
    }

    @Test fun winterWeekendAndRequestedTerm() = runTest {
        val text = queries().query(buildJsonObject { put("term", "t2") }, LocalDateTime(2026, 12, 20, 8, 5))
        assertContains(text, "冬季")
        assertFalse("作息：第" in text)
        assertContains(text, "春学期校历")
        assertContains(text, "重要事件：无")
    }

    @Test fun gapSelectsPreviousTermExceptInDemo() = runTest {
        val gap = LocalDate(2027, 1, 1)
        val ordinary = queries().schoolCalendar(null, gap)
        assertContains(ordinary, "秋学期校历")
        assertContains(ordinary, "下学期 春学期 2027-03-01 开始")
        assertContains(queries(14).schoolCalendar(null, gap), "春学期校历")
    }

    @Test fun emptyAndMissingTermKeepToolReplyFormat() = runTest {
        assertEquals(ToolReply.empty("school_calendar"), queries { emptyList() }.schoolCalendar(null, monday))
        assertEquals(ToolReply.notFound("term", "missing", listOf("秋学期", "春学期")),
            queries().schoolCalendar("missing", monday))
    }

    @Test fun scheduleNoteUsesNearestFutureTermAndOnlyIgnoresOrdinaryFailures() = runTest {
        val unordered = queries { listOf(spring, summer) }
        assertEquals("下学期 秋学期 2026-09-14 开始。", unordered.nextTermNote(LocalDate(2026, 9, 13)))
        assertEquals("下学期 春学期 2027-03-01 开始。", unordered.nextTermNote(monday))
        assertEquals("", unordered.nextTermNote(spring.startDate))
        assertEquals("", queries { error("offline") }.nextTermNote(monday))
        assertFailsWith<CancellationException> { queries { throw CancellationException() }.nextTermNote(monday) }
        val switched = object : Exception(), com.xjtu.toolbox.error.AccountSwitchedFailure {}
        assertSame(switched, assertFailsWith<Exception> { queries { throw switched }.nextTermNote(monday) })
    }

    @Test fun cancellationEscapesAndTransportDetailsAreNotSent() = runTest {
        assertFailsWith<CancellationException> {
            queries { throw CancellationException() }.schoolCalendar(null, monday)
        }
        val failed = queries { error("private transport details") }.schoolCalendar(null, monday)
        assertTrue(failed.startsWith("error: failed; action: get_calendar"), failed)
        assertFalse("private" in failed)
    }
}
