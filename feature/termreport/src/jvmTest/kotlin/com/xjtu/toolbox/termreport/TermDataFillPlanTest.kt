package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TermDataFillPlanTest {
    /** 旧版只补了课表的学期，再次生成时要把考试表补上；这学期确实没有考试则不再补。 */
    @Test
    fun cachedCoursesWithoutExamsStillNeedTheScheduleStep() = runTest {
        val term = KnownTerm("2025-2026-2", "26 春", "2026-02-23", "2026-07-05", 19)
        val env = FakeTermReportEnv()
        val cache = env.cache(null)
        suspend fun needsSchedule() = TermDataFill(env, term).plan().any { it.key == TermDataFill.SCHEDULE }

        ScheduleCache.writeRawCourses(
            cache, term.code,
            listOf(CourseItem(courseName = "示例课程", weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2)),
        )
        assertTrue(needsSchedule())
        ScheduleCache.writeExams(cache, term.code, emptyList())
        assertFalse(needsSchedule())
    }
}
