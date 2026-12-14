package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.ui.overlay.ElementAnchor
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScheduleDetailSheetsTest {

    private fun exam(date: String, time: String = "08:30-10:30") =
        ExamItem(courseName = "线性代数", examDate = date, examTime = time, location = "主楼 C-105", seatNumber = "07")

    @Test
    fun examWhenTextHasDateWeekdayAndTimeRange() {
        // 2026-12-16 是星期三
        assertEquals("12 月 16 日 周三 · 08:30–10:30", examWhenText(exam("2026-12-16")))
    }

    @Test
    fun examWhenTextFallsBackToRawTextOrPending() {
        assertEquals("第 18 周 · 上午", examWhenText(exam("第 18 周", "上午")))
        assertEquals("日期待定", examWhenText(exam("", "")))
    }

    @Test
    fun countdownLabelFollowsDaysLeft() {
        val now = LocalDateTime(2026, 12, 14, 9, 0)
        assertEquals("明天", examCountdownLabel(exam("2026-12-15"), now))
        assertEquals("已结束", examCountdownLabel(exam("2026-12-10"), now))
        assertEquals("今天 08:30", examCountdownLabel(exam("2026-12-14"), LocalDateTime(2026, 12, 14, 7, 0)))
    }

    @Test
    fun tappingAnotherElementCollapsesTheOldSheetAndOpensANewOne() {
        val sheets = DetailSheets<String>()
        val a = ElementAnchor()
        val b = ElementAnchor()
        sheets.open("线代", a)
        val first = sheets.entries.single()
        sheets.open("物理", b)
        assertEquals(2, sheets.entries.size)
        assertFalse(first.show.value, "旧的那张缩回它自己的元素")
        assertTrue(sheets.entries.last().show.value)
        assertSame(b, sheets.entries.last().anchor)
    }

    @Test
    fun tappingTheSameElementWhileCollapsingReopensThatSheet() {
        val sheets = DetailSheets<String>()
        val a = ElementAnchor()
        sheets.open("线代", a)
        val first = sheets.entries.single()
        first.show.value = false // 正在收起
        sheets.open("线代", a)
        assertSame(first, sheets.entries.single(), "接着那一张往回长，不另起一张")
        assertTrue(first.show.value)
    }

    @Test
    fun withoutAnAnchorEveryOpenIsANewSheet() {
        val sheets = DetailSheets<String>()
        sheets.open("线代", null)
        sheets.open("线代", null)
        assertEquals(2, sheets.entries.size)
        assertFalse(sheets.entries.first().show.value)
    }

    @Test
    fun closeCollapsesOnlyMatchingSheets() {
        val sheets = DetailSheets<String>()
        sheets.open("a", ElementAnchor())
        sheets.entries.single().show.value = true
        sheets.close { it == "b" }
        assertTrue(sheets.entries.single().show.value)
        sheets.close { it == "a" }
        assertFalse(sheets.entries.single().show.value)
        sheets.remove(sheets.entries.single())
        assertTrue(sheets.entries.isEmpty())
    }
}
