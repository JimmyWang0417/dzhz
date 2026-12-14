package com.xjtu.toolbox.schedule

import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExamChangesTest {
    private val now = LocalDateTime(2026, 1, 5, 12, 0)
    private val math = ExamItem("高等数学", "MATH1", "2026-01-08", "09:00-11:00", "主楼B-205", "37")

    @Test
    fun `日期没变只换了考场也要报`() {
        val changed = math.copy(location = "主楼A-101")
        assertEquals(listOf("高等数学：考场 主楼B-205 → 主楼A-101"), ExamCountdown.changes(listOf(math), listOf(changed), now))
    }

    @Test
    fun `新增和消失的场次都报，已经考完的不管`() {
        val ended = ExamItem("早考完", "OLD", "2026-01-02")
        val phys = ExamItem("大学物理", "PHYS", "2026-01-09", "14:30-16:30", "东2-301")
        val out = ExamCountdown.changes(listOf(math, ended), listOf(phys), now)
        assertTrue(out.any { it.startsWith("新增 大学物理") })
        assertTrue(out.any { it.startsWith("高等数学：考试表里没有这场了") })
        assertEquals(2, out.size)
    }

    @Test
    fun `第一次拉和空表都不报`() {
        assertTrue(ExamCountdown.changes(null, listOf(math), now).isEmpty())
        assertTrue(ExamCountdown.changes(listOf(math), emptyList(), now).isEmpty())
    }

    @Test
    fun sameCourseMultipleSessionsIgnoreOrderDuplicatesAndFormatting() {
        val other = math.copy(examTime = "14:00-16:00", location = "主楼C-201")
        val formatted = math.copy(
            examDate = " ２０２６年１月８日 ",
            examTime = "9：00 ～ 11：00",
            location = "主楼Ｂ－205　",
            seatNumber = "037",
        )
        assertTrue(ExamCountdown.changes(listOf(math, other), listOf(other, formatted, math), now).isEmpty())
        assertEquals(
            listOf("高等数学：考场 主楼C-201 → 主楼C-301，座位 37 → 38"),
            ExamCountdown.changes(listOf(math, other), listOf(other.copy(location = "主楼C-301", seatNumber = "38"), math), now),
        )
    }

    @Test
    fun initialSnapshotDropsPartialCopiesButKeepsDistinctSessions() {
        val partial = math.copy(examTime = "", location = "", seatNumber = "")
        val other = math.copy(examTime = "14:00-16:00", location = "主楼C-201")
        val first = requireNotNull(ExamCountdown.compare(null, listOf(partial, other, math), now))

        assertEquals(setOf(math, other), first.exams.toSet())
        assertTrue(ExamCountdown.changes(first.exams, listOf(math, other), now).isEmpty())
    }

    @Test
    fun missingFieldsKeepKnownValuesUntilTheSourceRecovers() {
        val partial = math.copy(courseCode = "", examDate = "", examTime = "09:00", location = " 未定 ", seatNumber = " ")
        val observation = requireNotNull(ExamCountdown.compare(listOf(math), listOf(partial), now))
        assertEquals(listOf(math), observation.exams)
        assertTrue(observation.changes.isEmpty())
        assertTrue(ExamCountdown.changes(observation.exams, listOf(math), now).isEmpty())

        val unassigned = math.copy(location = " ", seatNumber = "待定")
        assertTrue(ExamCountdown.changes(listOf(unassigned), listOf(unassigned.copy(location = "未定", seatNumber = "")), now).isEmpty())
        assertEquals(
            listOf("高等数学：考场 未定 → 主楼B-205，座位 未定 → 37"),
            ExamCountdown.changes(listOf(unassigned), listOf(math), now),
        )
    }

    @Test
    fun incompleteRowCannotPickBetweenMultipleSessions() {
        val other = math.copy(examTime = "14:00-16:00", location = "主楼C-201")
        val partial = math.copy(examTime = "", location = "", seatNumber = "")
        assertEquals(null, ExamCountdown.compare(listOf(math, other), listOf(partial), now))
        assertEquals(null, ExamCountdown.compare(listOf(math), listOf(ExamItem()), now))
    }

    @Test
    fun dateAndTimeChangesStillReportForOneOfSeveralSessions() {
        val other = math.copy(examDate = "2026-01-09", examTime = "14:00-16:00", location = "主楼C-201")
        val rescheduled = other.copy(examDate = "2026-01-10", examTime = "15:00-17:00")
        assertEquals(
            listOf("高等数学：日期 2026-01-09 → 2026-01-10，时间 14:00-16:00 → 15:00-17:00"),
            ExamCountdown.changes(listOf(math, other), listOf(rescheduled, math), now),
        )
    }
}
