package com.xjtu.toolbox.demo

import com.xjtu.toolbox.jwapp.NoScoreDetailException
import com.xjtu.toolbox.schedule.SchoolCourseQuery
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

class DemoStudentTest {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-12-06T16:01:00Z")
    }

    @Test
    fun scheduleGradesAttendanceAndSearchAgree() = runTest {
        val host = DemoScheduleHost(clock)
        val current = host.currentSchedule()
        val student = host.student
        val scores = student.scores.getGrade(current.term).single().scoreList
        assertEquals(current.courses.map { it.courseCode }.distinct(), scores.map { it.courseCode })
        val item = scores[2]
        val detail = student.scores.getScoreDetail(item.id)
        assertEquals(item.scoreValue, detail.itemList.sumOf { (it.itemScoreValue ?: 0.0) * it.itemPercent / 100 })
        assertFailsWith<NoScoreDetailException> { student.scores.getScoreDetail("unknown") }
        assertTrue(student.attendance.getWaterRecords().all { record -> current.courses.any { it.courseCode == record.courseCode } })
        val query = SchoolCourseQuery(current.term, courseCode = assertNotNull(item.courseCode))
        val filtered = student.schoolCourses.query(query, 1, 1)
        assertEquals(listOf(item.courseCode), filtered.courses.map { it.courseCode })
        val repeatedCourse = current.courses.groupingBy { it.courseCode }.eachCount().entries.first { it.value > 1 }
        val matches = student.schoolCourses.query(SchoolCourseQuery(current.term, courseCode = repeatedCourse.key), 1, 100).courses
        assertEquals(repeatedCourse.value, matches.size)
        assertEquals(matches.size, matches.distinctBy { it.teachingClassId }.size)
    }

    @Test
    fun campusCardUsesCampusDayAndDoesNotPersist() = runTest {
        val host = DemoScheduleHost(clock)
        val card = host.student.campusCard
        val today = LocalDate(2026, 12, 7)
        val (total, rows) = card.transactions(today, today)
        assertEquals(1, total)
        assertTrue(rows.single().time.startsWith(today.toString()))
        val (allCount, allRows) = card.transactions(LocalDate(2026, 11, 29), today, pageSize = 20)
        assertEquals(20, allCount)
        assertEquals(20, allRows.size)
        assertEquals("2026-11-29", allRows.last().time.take(10))
        assertEquals(allRows.map { it.time }.sortedDescending(), allRows.map { it.time })
        assertEquals(card.card().balance, allRows.first().balance)
        allRows.zipWithNext().forEach { (newer, older) ->
            assertEquals(older.balance + newer.amount, newer.balance, absoluteTolerance = 0.001)
        }
        card.persistCard(card.card().copy(balance = 0.0))
        assertEquals(host.student.cardInfo, card.card())
        assertNull(card.snapshot(today, today))
    }
}
