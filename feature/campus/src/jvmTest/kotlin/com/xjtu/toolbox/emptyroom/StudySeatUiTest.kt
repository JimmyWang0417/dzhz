package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.schedule.XjtuTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

class StudySeatUiTest {
    private val day = LocalDate(2026, 12, 1)
    private val firstClass = XjtuTime.getClassTime(1, XjtuTime.isSummerTime(12))!!.start
    private val now = LocalDateTime(day, LocalTime(firstClass.hour, firstClass.minute + 5))
    private val free = List(11) { 0 }
    private val inClass = listOf(1) + List(10) { 0 }

    private fun ui(seat: StudySeat? = null) = StudySeatUi(seat, now, account = null, requestReminder = null)

    @Test
    fun `按课表正在上课的教室不给标记，空着的可以`() {
        assertNull(ui().actionFor("主楼A-101", inClass))
        assertEquals(false, assertNotNull(ui().actionFor("主楼A-101", free)).mine)
    }

    @Test
    fun `已经标记的教室即使开始上课也保留标记`() {
        val seat = StudySeat("主楼A-101", day.toString(), scheduleKnown = false)
        assertEquals(true, assertNotNull(ui(seat).actionFor("主楼A-101", inClass)).mine)
    }
}
