package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudySeatTest {
    /** 第几节有课 → 1–11 节的占用。 */
    private fun busy(vararg sections: Int) = List(11) { if (it + 1 in sections) 1 else 0 }

    private fun winter(hour: Int, minute: Int, day: Int = 24) = LocalDateTime(2026, 12, day, hour, minute)
    private fun summer(hour: Int, minute: Int) = LocalDateTime(2026, 6, 10, hour, minute)
    private fun until(hour: Int, minute: Int) = RoomStay.Until(hour * 60 + minute)

    @AfterTest
    fun reset() {
        StudySeatHooks.onChanged = null
        listOf("seat-a", "seat-b").forEach { StudySeatStore.clear(it) }
    }

    @Test
    fun `跨几节空闲算到下一节有课的上课时间`() {
        assertEquals(until(16, 10), RoomStay.of(busy(1, 7, 8), winter(14, 20)))
        // 课间里，下一节就有课
        assertEquals(until(15, 0), RoomStay.of(busy(6), winter(14, 55)))
    }

    @Test
    fun `跨午休算到下午的课`() {
        assertEquals(until(14, 0), RoomStay.of(busy(5, 6), winter(11, 30)))
        assertEquals(until(14, 0), RoomStay.of(busy(5, 6), winter(12, 40)))
    }

    @Test
    fun `冬夏作息的下午和晚上差半小时`() {
        assertEquals(until(19, 10), RoomStay.of(busy(9), winter(15, 0)))
        assertEquals(until(19, 40), RoomStay.of(busy(9), summer(15, 0)))
        // 夏季 14:10 第 5 节还没开始，冬季已经在上
        assertEquals(until(14, 30), RoomStay.of(busy(5), summer(14, 10)))
        assertEquals(RoomStay.InClass, RoomStay.of(busy(5), winter(14, 10)))
    }

    @Test
    fun `后面都没课、最后一节、全天课上完`() {
        assertEquals(RoomStay.RestOfDay, RoomStay.of(busy(1, 2), winter(10, 0)))
        assertEquals(until(21, 10), RoomStay.of(busy(11), winter(20, 30)))
        assertEquals(RoomStay.InClass, RoomStay.of(busy(11), winter(21, 59)))
        assertEquals(RoomStay.RestOfDay, RoomStay.of(busy(11), winter(22, 0)))
    }

    @Test
    fun `没有课表或节数不全就是不知道`() {
        assertEquals(RoomStay.Unknown, RoomStay.of(null, winter(10, 0)))
        assertEquals(RoomStay.Unknown, RoomStay.of(emptyList(), winter(10, 0)))
        assertEquals(RoomStay.Unknown, RoomStay.of(List(8) { 0 }, winter(10, 0)))
        assertFalse(RoomStay.Unknown.lastsUntil(18 * 60))
    }

    @Test
    fun `能不能坐到六点`() {
        assertTrue(RoomStay.of(busy(9), winter(15, 0)).lastsUntil(18 * 60))
        assertTrue(RoomStay.of(busy(1), winter(15, 0)).lastsUntil(18 * 60))
        assertFalse(RoomStay.of(busy(8), winter(15, 0)).lastsUntil(18 * 60))
        assertFalse(RoomStay.of(busy(6), winter(15, 0)).lastsUntil(18 * 60))
    }

    @Test
    fun `正在上课的标不了，没课表的能标但不提醒`() {
        assertNull(StudySeatRules.mark("主楼A-101", busy(1), winter(8, 10), remind = true))
        val seat = assertNotNull(StudySeatRules.mark("主楼A-101", null, winter(8, 10), remind = true))
        assertEquals(RoomStay.Unknown, seat.stay)
        assertNull(StudySeatRules.remindAt(seat, winter(8, 10)))
    }

    @Test
    fun `到上课时间或隔天就过期`() {
        val seat = assertNotNull(StudySeatRules.mark("主楼A-101", busy(7), winter(14, 0), remind = true))
        assertTrue(StudySeatRules.isCurrent(seat, winter(16, 9)))
        assertFalse(StudySeatRules.isCurrent(seat, winter(16, 10)))
        val allDay = assertNotNull(StudySeatRules.mark("主楼A-101", busy(), winter(14, 0), remind = true))
        assertTrue(StudySeatRules.isCurrent(allDay, winter(23, 59)))
        assertFalse(StudySeatRules.isCurrent(allDay, winter(0, 0, day = 25)))
    }

    @Test
    fun `提前十分钟提醒，只领得到一次，过点不发`() {
        val seat = assertNotNull(StudySeatRules.mark("主楼A-101", busy(7), winter(14, 0), remind = true))
        assertEquals(campusEpochMsOf(winter(16, 0)), StudySeatRules.remindAt(seat, winter(14, 0)))

        StudySeatStore.mark(seat, "seat-a")
        assertNull(StudySeatStore.claimReminder("seat-a", winter(15, 59)))
        val claimed = assertNotNull(StudySeatStore.claimReminder("seat-a", winter(16, 3)))
        assertEquals("主楼A-101 16:10 有课", StudySeatRules.reminderText(claimed, winter(16, 3)).first)
        assertTrue("还有 7 分钟" in StudySeatRules.reminderText(claimed, winter(16, 3)).second)
        assertNull(StudySeatStore.claimReminder("seat-a", winter(16, 4)))

        // 被系统推迟到上课以后：不补发
        StudySeatStore.mark(seat, "seat-a")
        assertNull(StudySeatStore.claimReminder("seat-a", winter(16, 10)))
    }

    @Test
    fun `标记时已经不到十分钟就不再提醒`() {
        val seat = assertNotNull(StudySeatRules.mark("主楼A-101", busy(7), winter(16, 1), remind = true))
        assertNull(StudySeatRules.remindAt(seat, winter(16, 1)))
        StudySeatStore.mark(seat.copy(remind = false), "seat-a")
        StudySeatStore.setRemind(true, "seat-a", winter(16, 2))
        assertNull(StudySeatStore.claimReminder("seat-a", winter(16, 2)))
    }

    @Test
    fun `换一间自动替换，取消后没有，过期清掉`() {
        StudySeatStore.mark(StudySeatRules.mark("主楼A-101", busy(7), winter(14, 0), true)!!, "seat-a")
        StudySeatStore.mark(StudySeatRules.mark("主楼B-202", busy(9), winter(14, 5), true)!!, "seat-a")
        assertEquals("主楼B-202", StudySeatStore.current("seat-a", winter(14, 6))?.room)
        assertEquals("主楼B-202", StudySeatStore.clear("seat-a", winter(14, 6))?.room)
        assertNull(StudySeatStore.current("seat-a", winter(14, 6)))
        assertNull(StudySeatStore.claimReminder("seat-a", winter(19, 0)))

        StudySeatStore.mark(StudySeatRules.mark("主楼A-101", busy(7), winter(14, 0), true)!!, "seat-a")
        StudySeatStore.sweep("seat-a", winter(16, 30))
        assertNull(StudySeatStore.current("seat-a", winter(14, 0)))
    }

    @Test
    fun `切换账号各看各的`() {
        val changed = mutableListOf<String?>()
        StudySeatHooks.onChanged = { changed += it }
        StudySeatStore.mark(StudySeatRules.mark("主楼A-101", busy(7), winter(14, 0), true)!!, "seat-a")
        assertNull(StudySeatStore.current("seat-b", winter(14, 1)))
        assertNull(StudySeatStore.claimReminder("seat-b", winter(16, 0)))
        StudySeatStore.clear("seat-b", winter(14, 1))
        assertEquals("主楼A-101", StudySeatStore.current("seat-a", winter(14, 1))?.room)
        assertEquals(listOf<String?>("seat-a"), changed)
    }

    @Test
    fun `后来拿到课表就补上能坐到几点`() {
        StudySeatStore.mark(StudySeatRules.mark("主楼A-101", null, winter(14, 0), true)!!, "seat-a")
        // 这次还是没有这间：不动
        StudySeatStore.refresh({ null }, "seat-a", winter(14, 5))
        assertEquals(RoomStay.Unknown, StudySeatStore.current("seat-a", winter(14, 5))?.stay)
        StudySeatStore.refresh({ busy(7) }, "seat-a", winter(14, 10))
        assertEquals(until(16, 10), StudySeatStore.current("seat-a", winter(14, 10))?.stay)
        // 提醒发过之后课表没变，不会再响一次
        assertNotNull(StudySeatStore.claimReminder("seat-a", winter(16, 0)))
        StudySeatStore.refresh({ busy(7) }, "seat-a", winter(16, 1))
        assertNull(StudySeatStore.claimReminder("seat-a", winter(16, 2)))
    }
}
