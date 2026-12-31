package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.LmsReplayVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

    @Test
    fun matchesFortyFiveMinutePeriodOffsetAndLectureLive() = runTest {
        val morning = LessonSession(
            CourseItem(courseName = "Calculus", courseCode = "MATH100101-05", startSection = 1, endSection = 2),
            date,
        )
        val fortyFive = lesson(30, "2026-09-15 08:00:00", "2026-09-15 09:40:00")
        assertEquals(
            LessonReplayLink(12, 30),
            resolveLessonReplay(morning, listOf(course), { listOf(fortyFive) }, { it }, { true }),
        )
        val live = LmsActivity(
            id = 31, courseId = 12, type = LmsActivityType.LECTURE_LIVE,
            startTime = "2026-09-15 14:30:00", endTime = "2026-09-15 16:20:00",
        )
        assertEquals(
            LessonReplayLink(12, 31),
            resolveLessonReplay(schedule, listOf(course), { listOf(live) }, { it }, { true }),
        )
    }

    @Test
    fun multipleOverlappingCandidatesRemainAmbiguous() = runTest {
        val first = lesson(32, "2026-09-15 14:25:00", "2026-09-15 16:15:00")
        val second = lesson(33, "2026-09-15 14:35:00", "2026-09-15 16:25:00")
        assertEquals(
            LessonReplayLink(12),
            resolveLessonReplay(
                schedule, listOf(course),
                activities = { listOf(first, second) },
                metadata = { it },
                hasReplay = { fail("Ambiguous overlap must not request playback") },
            ),
        )
    }

    @Test
    fun hasLessonReplayHandlesLiveInlineAndDetailLookups() = runTest {
        val playable = LmsReplayVideo(id = 1, label = "cam", playUrl = "https://media.fixture.invalid/replay.m3u8")
        val downloadOnly = LmsReplayVideo(id = 2, label = "cam", downloadUrl = "https://media.fixture.invalid/replay.mp4")
        val unplayable = LmsReplayVideo(id = 3, label = "cam")

        val liveInline = LmsActivity(id = 40, type = LmsActivityType.LECTURE_LIVE, liveReplayVideos = listOf(playable))
        assertTrue(hasLessonReplay(liveInline) { _, _ -> fail("Inline live replay must not fetch detail") })

        val liveUnplayableInlineWithCode = LmsActivity(
            id = 41,
            type = LmsActivityType.LECTURE_LIVE,
            replayCode = "code-1",
            liveReplayVideos = listOf(unplayable),
        )
        assertTrue(hasLessonReplay(liveUnplayableInlineWithCode) { _, b -> b.copy(liveReplayVideos = listOf(downloadOnly)) })
        assertFalse(hasLessonReplay(liveUnplayableInlineWithCode) { _, b -> b.copy(liveReplayVideos = listOf(unplayable)) })
        assertFalse(hasLessonReplay(liveUnplayableInlineWithCode) { _, b -> b })

        val liveUnplayableInlineNoCode = LmsActivity(
            id = 42,
            type = LmsActivityType.LECTURE_LIVE,
            liveReplayVideos = listOf(unplayable),
        )
        assertFalse(hasLessonReplay(liveUnplayableInlineNoCode) { _, _ -> fail("Blank replayCode must not fetch detail") })

        val liveWithCode = LmsActivity(id = 43, type = LmsActivityType.LECTURE_LIVE, replayCode = "code-1")
        assertTrue(hasLessonReplay(liveWithCode) { _, b -> b.copy(liveReplayVideos = listOf(playable)) })
        assertFalse(hasLessonReplay(liveWithCode) { _, b -> b })

        val regularNoCode = lesson(44, "2026-09-15 14:30:00", "2026-09-15 16:20:00")
        assertFalse(hasLessonReplay(regularNoCode) { _, _ -> fail("Blank replayCode must not fetch detail") })

        val regularWithCode = regularNoCode.copy(replayCode = "code-2")
        assertTrue(hasLessonReplay(regularWithCode) { _, b -> b.copy(replayVideos = listOf(unplayable)) })
        assertFalse(hasLessonReplay(regularWithCode) { _, b -> b })
    }

    private fun lesson(id: Int, start: String, end: String) =
        LmsActivity(id = id, courseId = 12, type = LmsActivityType.LESSON, startTime = start, endTime = end)
}
