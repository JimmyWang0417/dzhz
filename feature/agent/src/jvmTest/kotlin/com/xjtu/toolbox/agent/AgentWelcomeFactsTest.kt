package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AgentWelcomeFactsTest {
    private val now = LocalDateTime(2026, 9, 7, 10, 30) // Monday
    private val event = CourseItem(
        courseName = "自习", dayOfWeek = 1, weekBits = "1", courseCode = "custom_1",
        startSection = 1, endSection = 1, startMinuteOfDay = 631, endMinuteOfDay = 660,
    )

    @Test fun usesActualMinuteAndCountsDistinctUpcomingCoursesOnly() {
        val started = event.copy(courseName = "已开始", startMinuteOfDay = 630)
        val tomorrow = event.copy(dayOfWeek = 2)
        val agenda = TermAgenda("term", listOf(started, event, event, tomorrow, tomorrow), now.date, 1)
        val exam = ExamItem(courseName = "考试", examDate = "2026-09-08")
        val facts = localWelcomeFacts(
            now, agenda, ChatterFacts(), ExamCountdown.next(listOf(exam), now), 32f, 5f,
        )
        assertEquals(event, facts.nextToday)
        assertEquals(1, facts.todayLeft)
        assertEquals(listOf(tomorrow), facts.tomorrow)
        assertEquals(exam, facts.exam?.exam)
        assertEquals(32f, facts.balance)
        assertEquals(5f, facts.todaySpend)
    }

    @Test fun missingTermStartDoesNotGuessCoursesAndHolidaySkipsContinuation() {
        val agenda = TermAgenda("term", listOf(event), null, 1)
        assertEquals(WelcomeFacts(), localWelcomeFacts(now, agenda, ChatterFacts(), null, -1f, -1f))
        val holidays = mapOf(0 to "休假", 1 to "休假", 14 to "节日")
        assertEquals("节日" to 14, nextWelcomeHoliday { holidays[it] })
        assertNull(nextWelcomeHoliday { if (it == 15) "节日" else null })
    }

    @Test fun staleAccountDoesNotReadOrReturnLocalData() {
        var read = false
        assertEquals(WelcomeFacts(), guardedWelcomeFacts({ false }) { read = true; WelcomeFacts(balance = 10f) })
        assertFalse(read)
        var epoch = 1
        val facts = guardedWelcomeFacts({ epoch == 1 }) {
            epoch = 3 // A → B → A
            WelcomeFacts(balance = 10f, nextToday = event)
        }
        assertEquals(WelcomeFacts(), facts)
        assertEquals(WelcomeFacts(), guardedWelcomeFacts({ true }) { error("cache unavailable") })
        assertFailsWith<CancellationException> {
            guardedWelcomeFacts({ true }) { throw CancellationException() }
        }
    }
}
