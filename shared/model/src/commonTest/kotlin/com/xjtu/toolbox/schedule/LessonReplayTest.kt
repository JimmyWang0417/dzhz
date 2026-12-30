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
        assertNull(lessonReplayCourses(listOf(wrongSection), schedule).confirmed)
        assertNull(lessonReplayCourses(listOf(course, course.copy(id = 14)), schedule).confirmed)
        val archived = course.copy(id = 14, endDate = "2026-07-01")
        assertEquals(course, lessonReplayCourses(listOf(archived, course), schedule).confirmed)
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

    private val evening = LessonSession.from(AttendanceWaterRecord(
        date = "2026-12-29", startTime = 9, endTime = 10, courseName = "工程伦理（上）",
        courseCode = "ENGR1001",
    ))!!
    private val eveningCourse = LmsCourseSummary(id = 12, name = evening.course.courseName, courseCode = "LMS9001")
    private val eveningLesson = lesson(28, "2026-12-29T11:10:00Z", "2026-12-29T13:00:00Z")

    @Test
    fun differentCatalogIdentifiersNeedTheFullNameAndAConfirmedEveningReplay() = runTest {
        val courses = listOf(eveningCourse.copy(id = 3, name = eveningCourse.name + "（实验）"), eveningCourse)
        val recording = resolveLessonReplay(
            evening, courses,
            activities = { id ->
                assertEquals(12, id)
                listOf(eveningLesson.copy(id = 27, startTime = "2026-12-28T11:10:00Z"), eveningLesson)
            },
            metadata = {
                assertEquals(28, it.id)
                it.copy(lessonStart = "19:10", lessonEnd = "21:00")
            },
            hasReplay = { true },
        )
        assertEquals(LessonReplayLink(12, 28), recording)
        assertNull(resolveLessonReplay(evening, courses, { listOf(eveningLesson) }, { it }, { false }))
        assertNull(resolveLessonReplay(evening, courses, {
            listOf(eveningLesson.copy(endTime = "2026-12-29T12:00:00Z"))
        }, { it }, { fail("Wrong end section") }))
    }

    @Test
    fun clockOnlyBoundariesNeedADateFromTheActivityItself() = runTest {
        val times = eveningLesson.copy(lessonStart = "19:10", lessonEnd = "21:00", endTime = null)
        for (date in listOf("2026-12-29", "2026-12-29T11:10:00Z")) {
            assertEquals(LessonReplayLink(12, 28), resolveLessonReplay(
                evening, listOf(eveningCourse), { listOf(times.copy(startTime = date)) }, { it }, { true },
            ))
        }
        for (date in listOf(null, "2026-12-28")) {
            assertNull(resolveLessonReplay(
                evening, listOf(eveningCourse), { listOf(times.copy(startTime = date)) }, { it },
                { fail("No evidence of a lesson on this date") },
            ))
        }
    }

    @Test
    fun timetableDisambiguatesSeveralSectionsButNeverChoosesTheFirstOfTwoMatches() = runTest {
        val groups = listOf(eveningCourse.copy(courseCode = "ENGR1001-01"), eveningCourse.copy(id = 13, courseCode = "ENGR1001-02"))
        val other = eveningLesson.copy(id = 29, courseId = 13)
        val dayBefore = eveningLesson.copy(startTime = "2026-12-28T11:10:00Z", endTime = "2026-12-28T13:00:00Z")
        assertEquals(LessonReplayLink(13, 29), resolveLessonReplay(
            evening, groups, { if (it == 12) listOf(dayBefore) else listOf(other) }, { it }, { true },
        ))
        assertNull(resolveLessonReplay(
            evening, groups, { if (it == 12) listOf(eveningLesson) else listOf(other) }, { it },
            { fail("Multiple matching sections") },
        ))
        assertNull(resolveLessonReplay(
            evening.copy(course = evening.course.copy(courseCode = "ENGR1001-03")), groups,
            { fail("A different explicit section is not a candidate") }, { it }, { true },
        ))
    }

    private fun lesson(id: Int, start: String, end: String) =
        LmsActivity(id = id, courseId = 12, type = LmsActivityType.LESSON, startTime = start, endTime = end)
}
