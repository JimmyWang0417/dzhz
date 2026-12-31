package com.xjtu.toolbox.widget.smart

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.attendanceMarksOf
import com.xjtu.toolbox.widget.WidgetCourse
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartArbiterAgendaTest {
    @BeforeTest
    fun setUpLocale() { AppLocale.overrideForTest(ResolvedLanguage.ZH_CN) }

    @AfterTest
    fun tearDownLocale() { AppLocale.overrideForTest(null) }

    private val now = 1_000_000_000L
    private val meeting = WidgetCourse("组会", "主楼D-301", startMinute = 600, endMinute = 660, color = 0)

    private fun facts(courses: List<WidgetCourse> = emptyList(), todos: List<InboxItem> = emptyList()) =
        SmartFacts(nowMinute = 620, nowMs = now, courses = courses, date = "2026-11-17", todos = todos, checkedAgoMin = 1)

    private fun todo(id: String, minutesLeft: Long) =
        InboxItem(id = id, category = InboxCategories.LMS, source = "思源学堂", title = id, expiresAt = now + minutesLeft * 60_000L)

    @Test
    fun `自建日程开始之后不写考勤，也不去查`() {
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
    fun `没截止的待办只有自建的才说没设，学校的不提`() {
        val judge = InboxItem(id = "judge", category = InboxCategories.JUDGE, source = "评教", title = "还有 3 门没评")
        assertNull(SmartArbiter.deadlineText(facts(), judge))
        assertEquals("没设截止时间", SmartArbiter.deadlineText(facts(), judge.copy(category = InboxCategories.SELF)))
        assertEquals("30 分钟", SmartArbiter.deadlineText(facts(), todo("作业", 30))?.removePrefix("还有 "))
    }

    @Test
    fun `上课没刷上卡照旧排最前`() {
        val course = meeting.copy(name = "高等数学", startSection = 3, endSection = 4)
        val block = SmartArbiter.candidates(facts(courses = listOf(course)).copy(nowMinute = 640)).first()
        assertEquals("高等数学", block.title)
        assertEquals("未查到刷卡", block.status)
        assertEquals(SmartRank.P0, block.rank)
    }

    @Test
    fun `学校标了不考勤的课不写考勤，也不去查，同一时间的别的课照样查`() {
        val seminar = WidgetCourse("学术讲座", "主楼B-101", startMinute = 610, endMinute = 720, color = 0, startSection = 3, endSection = 4, courseCode = "SEMI600101")
        val exempt = attendanceMarksOf(
            listOf(AttendanceWaterRecord(sbh = "1", startTime = 3, endTime = 4, date = "2026-11-17", courseName = "学术讲座", courseCode = "SEMI600101")),
        )
        val only = facts(courses = listOf(seminar)).copy(exempt = exempt)
        val block = SmartArbiter.candidates(only).first { it.title == "学术讲座" }
        assertEquals("上课中", block.label)
        assertTrue(block.statusLine.isNullOrBlank())
        assertFalse(block.rank == SmartRank.P0)
        assertEquals(SmartArbiter.CheckKind.NONE, SmartArbiter.checkNeeded(only))

        val math = seminar.copy(name = "高等数学", courseCode = "MATH100101")
        assertEquals(SmartArbiter.CheckKind.DUE, SmartArbiter.checkNeeded(only.copy(courses = listOf(seminar, math))))
    }

    @Test
    fun `逾期的待办不挡住快截止的那条`() {
        val block = SmartArbiter.candidates(facts(todos = listOf(todo("早就逾期", -600), todo("快截止", 30)))).first()
        assertEquals("快截止", block.title)
        assertEquals(SmartRank.P0, block.rank)
    }
}
