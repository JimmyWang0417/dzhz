package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import kotlinx.datetime.LocalDate
import kotlin.test.*

class AgentScheduleEventPlanTest {
    private fun plan(
        day: String, weeks: String? = null, start: Int = 480, end: Int = 540, summerNow: Boolean = false,
    ) = agentScheduleEventPlan(
        "fixture", "term", LocalDate.parse("2026-02-23"), LocalDate.parse(day),
        "实验", start, end, " 实验楼 ", " 记录 ", weeks, summerNow, createdAt = 1234L,
    )

    @Test fun defaultWeekAndExactSectionEndMatchTheOriginalEvent() {
        val ready = assertIs<AgentScheduleEventPlan.Ready>(plan("2026-03-08"))
        assertEquals(listOf(2), ready.weeks)
        assertEquals(CustomCourse(
            accountId = "fixture", courseName = "实验", location = "实验楼",
            weekBits = "01" + "0".repeat(18), dayOfWeek = 7,
            startSection = 1, endSection = 1, startMinuteOfDay = 480, endMinuteOfDay = 540,
            termCode = "term", note = "[AGENDA]记录", createdAt = 1234L,
        ), ready.event)
    }

    @Test fun repeatWeeksUseTheOriginalWeekdayAndAreClippedToTwentyWeeks() {
        val ready = assertIs<AgentScheduleEventPlan.Ready>(plan("2026-02-25", "第5-3，3、8、20-22周"))
        assertEquals(listOf(3, 4, 5, 8, 20), ready.weeks)
        assertEquals(3, ready.event.dayOfWeek)
        assertEquals(ready.weeks, ready.event.toCourseItem().getWeeks())
        assertEquals(listOf(20), assertIs<AgentScheduleEventPlan.Ready>(plan("2026-07-12", "  ")).weeks)
        val invalid = assertIs<AgentScheduleEventPlan.Invalid>(plan("2026-03-02", "21-23"))
        assertEquals(ToolReply.badFormat("weeks", "如 3-5,8，范围 1-20"), invalid.reply)
        for (date in listOf("2026-02-22", "2026-07-13")) {
            val result = assertIs<AgentScheduleEventPlan.Invalid>(plan(date, "1"))
            assertEquals(ToolReply.outOfRange("date", "current term term, weeks 1-20 (from 2026-02-23)"), result.reply)
        }
    }

    @Test fun officialOverlapUsesTheEventSeasonAndExcludesTouchingEdges() {
        val official = CourseItem(dayOfWeek = 1, startSection = 5, endSection = 5)
        fun overlaps(day: String, start: Int, end: Int, course: CourseItem = official) =
            assertIs<AgentScheduleEventPlan.Ready>(plan(day, start = start, end = end, summerNow = false))
                .overlapsOfficialTime(course)
        assertTrue(overlaps("2026-03-02", 840, 870))
        assertFalse(overlaps("2026-05-04", 840, 870))
        assertTrue(overlaps("2026-05-04", 840, 871))
        assertFalse(overlaps("2026-05-04", 920, 930))
        assertFalse(overlaps("2026-03-02", 840, 870, official.copy(dayOfWeek = 2)))
    }
}
