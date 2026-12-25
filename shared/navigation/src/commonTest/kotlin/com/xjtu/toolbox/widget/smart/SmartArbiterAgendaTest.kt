package com.xjtu.toolbox.widget.smart

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.widget.WidgetCourse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartArbiterAgendaTest {
    private val now = 1_000_000_000L
    private val meeting = WidgetCourse("组会", "主楼D-301", startMinute = 600, endMinute = 660, color = 0)

    private fun facts(courses: List<WidgetCourse> = emptyList(), todos: List<InboxItem> = emptyList()) =
        SmartFacts(nowMinute = 620, nowMs = now, courses = courses, date = "2026-11-17", todos = todos, checkedAgoMin = 1)

    private fun todo(id: String, minutesLeft: Long) =
        InboxItem(id = id, category = InboxCategories.LMS, source = "思源学堂", title = id, expiresAt = now + minutesLeft * 60_000L)

    @Test
    fun `自建日程开始之后不报迟到，也不去查考勤`() {
        val block = SmartArbiter.candidates(facts(courses = listOf(meeting))).first { it.title == "组会" }
        assertEquals("进行中", block.label)
        assertFalse(block.rank == SmartRank.P0)
        assertTrue(block.status.isNullOrBlank())
        assertEquals(AppRoute.Schedule, block.route)
        assertEquals(SmartArbiter.CheckKind.NONE, SmartArbiter.checkNeeded(facts(courses = listOf(meeting))))
    }

    @Test
    fun `自建日程和真课重叠时，真课的考勤照样查`() {
        val course = WidgetCourse("高等数学", "主楼A-202", startMinute = 610, endMinute = 720, color = 0, startSection = 3, endSection = 4)
        val overlapping = facts(courses = listOf(meeting, course))
        assertEquals(SmartArbiter.CheckKind.DUE, SmartArbiter.checkNeeded(overlapping))
        assertTrue(SmartArbiter.candidates(overlapping).any { it.title == "高等数学" }, "卡片上也要看得到这节课")
    }

    @Test
    fun `上课照旧报迟到`() {
        val course = meeting.copy(name = "高等数学", startSection = 3, endSection = 4)
        val block = SmartArbiter.candidates(facts(courses = listOf(course)).copy(nowMinute = 640)).first()
        assertEquals("高等数学", block.title)
        assertEquals(SmartRank.P0, block.rank)
    }

    @Test
    fun `逾期的待办不挡住快截止的那条`() {
        val block = SmartArbiter.candidates(facts(todos = listOf(todo("早就逾期", -600), todo("快截止", 30)))).first()
        assertEquals("快截止", block.title)
        assertEquals(SmartRank.P0, block.rank)
    }
}
