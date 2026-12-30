package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsCourseSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.fail

class LessonReplayTest {
    private val date = LocalDate(2026, 9, 15)
    private val course = LmsCourseSummary(id = 12, name = "Calculus", courseCode = "MATH100101-05")
    private val schedule = LessonSession(
        CourseItem(courseName = "Calculus", courseCode = "MATH100101-05", startSection = 5, endSection = 6),
        date,
    )

    @Test
    fun bothEntriesMatchTheSameReplayUsingTheOccurrenceSeason() = runTest {
        val attendance = LessonSession.from(AttendanceWaterRecord(
            date = "2026-09-15 00:00:00", courseCode = "MATH100101-05", startTime = 5, endTime = 6,
        ))!!
        val unrelated = lesson(27, "2026-09-16T06:30:00Z", "2026-09-16T08:20:00Z")
        val target = lesson(28, "2026-09-15T06:30:00Z", "2026-09-15T08:20:00Z")
        for (session in listOf(schedule, attendance)) {
            val link = resolveLessonReplay(
                session,
                listOf(course, course.copy(id = 13, courseCode = "MATH100101-06")),
                activities = { listOf(unrelated, target) },
                metadata = {
                    assertEquals(target.id, it.id)
                    it.copy(lessonStart = "14:30", lessonEnd = "16:20")
                },
                hasReplay = { true },
            )
            assertEquals(LessonReplayLink(12, 28), link)
        }
    }

    @Test
    fun ambiguousSessionOrMissingRecordingFallsBackToCourse() = runTest {
        val target = lesson(28, "2026-09-15 14:30:00", "2026-09-15 16:20:00")
        val fallback = LessonReplayLink(12)
        assertEquals(fallback, resolveLessonReplay(
            schedule, listOf(course),
            activities = { listOf(target, target.copy(id = 29)) },
            metadata = { it },
            hasReplay = { fail("Ambiguous result must not request playback") },
        ))
        assertEquals(fallback, resolveLessonReplay(
            schedule, listOf(course),
            activities = { listOf(target) },
            metadata = { it },
            hasReplay = { false },
        ))
        assertEquals(fallback, resolveLessonReplay(
            schedule, listOf(course),
            activities = { listOf(target.copy(endTime = "2026-09-15 15:20:00")) },
            metadata = { it },
            hasReplay = { fail("Different end slot must not request playback") },
        ))
    }

    @Test
    fun anotherSectionNeverWinsAndArchivedCourseDoesNotBreakAnExactMatch() = runTest {
        val wrongSection = course.copy(id = 13, courseCode = "MATH100101-06")
        assertNull(lessonReplayCourse(listOf(wrongSection), schedule))
        assertNull(lessonReplayCourse(listOf(course, course.copy(id = 14)), schedule))
        val archived = course.copy(id = 14, endDate = "2026-07-01")
        assertEquals(course, lessonReplayCourse(listOf(archived, course), schedule))
    }

    @Test
    fun cancellationPropagatesWhenLeavingTheRecord() = runTest {
        assertFailsWith<CancellationException> {
            resolveLessonReplay(
                schedule, listOf(course),
                activities = { throw CancellationException() },
                metadata = { it },
                hasReplay = { true },
            )
        }
    }

    private fun lesson(id: Int, start: String, end: String) =
        LmsActivity(id = id, courseId = 12, type = LmsActivityType.LESSON, startTime = start, endTime = end)
}
