package com.xjtu.toolbox.notification

import com.xjtu.toolbox.schedule.ExamItem
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExamReminderRulesTest {
    private fun exam(name: String, date: String, time: String) = ExamItem(name, name, date, time, "主楼A-101", "12")
    private val now = LocalDateTime(2026, 12, 20, 9, 0)
    private val exams = listOf(
        exam("大学物理", "2026-12-22", "19:00-21:00"),
        exam("高等数学", "2026-12-22", "08:00-10:00"),
        exam("线性代数", "2026-12-30", "08:00-10:00"),
    )

    @Test
    fun `同一天两场都提醒，合成一条，早的在前`() {
        val due = ReminderRules.dueExams(exams, now) { false }
        assertEquals(listOf("高等数学", "大学物理"), due.map { it.exam.courseName })
        val message = assertNotNull(ReminderRules.examMessage(due))
        assertEquals(2, message.lines.size)
        assertTrue(message.lines.first().startsWith("高等数学"))
    }

    @Test
    fun `早的提醒过了，晚的仍要提醒；都提醒过就不发`() {
        val seenMath = ReminderRules.dueExams(exams, now) { it == ReminderRules.examId(exams[1]) }
        assertEquals("大学物理还有 2 天", ReminderRules.examMessage(seenMath)?.title)
        assertNull(ReminderRules.examMessage(ReminderRules.dueExams(exams, now) { true }))
    }
}
