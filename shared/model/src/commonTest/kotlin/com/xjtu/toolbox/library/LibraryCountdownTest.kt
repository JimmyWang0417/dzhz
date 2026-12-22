package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryCountdownTest {

    @Test
    fun `饭点窗口与离座时长一致`() {
        assertTrue(LibraryCountdownRules.isMealTime(11 * 60))
        assertTrue(LibraryCountdownRules.isMealTime(13 * 60 + 29))
        assertFalse(LibraryCountdownRules.isMealTime(13 * 60 + 30))
        assertTrue(LibraryCountdownRules.isMealTime(17 * 60))
        assertTrue(LibraryCountdownRules.isMealTime(19 * 60 + 29))
        assertFalse(LibraryCountdownRules.isMealTime(19 * 60 + 30))

        assertEquals(60L, LibraryCountdownRules.leaveDurationMinutes(12 * 60))
        assertEquals(30L, LibraryCountdownRules.leaveDurationMinutes(10 * 60))
        assertEquals(30L, LibraryCountdownRules.leaveDurationMinutes(15 * 60))
    }

    @Test
    fun `本地操作锚点记录正确截止时间`() {
        val now = 1_700_000_000_000L
        val bookTimer = LibraryCountdownRules.timerForLocalBooking("A01", "东区", now)
        assertEquals(LibraryCountdownKind.CHECK_IN, bookTimer.kind)
        assertEquals(now + 30L * 60_000L, bookTimer.deadlineEpochMs)

        val normalLeave = LibraryCountdownRules.timerForLocalLeave("A01", "东区", now, minuteOfDay = 10 * 60)
        assertEquals(LibraryCountdownKind.LEAVE, normalLeave.kind)
        assertEquals(now + 30L * 60_000L, normalLeave.deadlineEpochMs)

        val mealLeave = LibraryCountdownRules.timerForLocalLeave("A01", "东区", now, minuteOfDay = 12 * 60)
        assertEquals(now + 60L * 60_000L, mealLeave.deadlineEpochMs)
    }

    @Test
    fun `刷新合并保留同锚点 外部操作不虚报`() {
        val t0 = 1_700_000_000_000L
        val t1 = t0 + 5L * 60_000L
        val local = LibraryCountdownRules.timerForLocalBooking("A01", null, t0)
        val booking = MyBookingInfo("A01", "北楼二层东区", "已预约", mapOf("入馆签到" to "/in", "取消预约" to "/cancel"))

        val kept = LibraryCountdownRules.reconcile(booking, local, t1)
        assertEquals(local.deadlineEpochMs, kept?.deadlineEpochMs)
        assertEquals("北楼二层东区", kept?.area)
        assertEquals(t1, kept?.observedAtEpochMs)

        val otherAreaBooking = booking.copy(area = "南楼一层西区")
        val replacedArea = LibraryCountdownRules.reconcile(otherAreaBooking, kept, t1 + 1000L)
        assertNull(replacedArea?.deadlineEpochMs)
        assertEquals(t1 + 1000L, replacedArea?.observedAtEpochMs)

        val external = LibraryCountdownRules.reconcile(booking, existing = null, nowEpochMs = t1)
        assertEquals(LibraryCountdownKind.CHECK_IN, external?.kind)
        assertNull(external?.deadlineEpochMs)
        assertEquals(t1, external?.observedAtEpochMs)

        val switched = MyBookingInfo("B02", "西区", "暂离", mapOf("中途返回" to "/back"))
        val replaced = LibraryCountdownRules.reconcile(switched, local, t1)
        assertEquals("B02", replaced?.seatId)
        assertEquals(LibraryCountdownKind.LEAVE, replaced?.kind)
        assertNull(replaced?.deadlineEpochMs)

        val using = MyBookingInfo("A01", "北楼二层东区", "使用中", mapOf("中途离开" to "/leave", "退座" to "/out"))
        assertNull(LibraryCountdownRules.reconcile(using, local, t1))
    }

    @Test
    fun `剩余时间格式化`() {
        assertEquals("24:18", LibraryCountdownRules.formatRemainingClock(24L * 60_000L + 18_000L))
        assertEquals("1:00:00", LibraryCountdownRules.formatRemainingClock(3_600_000L))
        assertEquals("00:01", LibraryCountdownRules.formatRemainingClock(1L))
        assertEquals("00:00", LibraryCountdownRules.formatRemainingClock(0L))
        assertEquals("00:00", LibraryCountdownRules.formatRemainingClock(-5000L))

        assertEquals("剩 25 分", LibraryCountdownRules.formatRemainingMinutes(25L * 60_000L))
        assertEquals("剩不足 1 分", LibraryCountdownRules.formatRemainingMinutes(45_000L))
        assertNull(LibraryCountdownRules.formatRemainingMinutes(0L))
        assertNull(LibraryCountdownRules.formatRemainingMinutes(-1000L))
    }

    @Test
    fun `摘要文案区分本地锚点 超时与外部操作`() {
        val now = 1_700_000_000_000L
        val timer = LibraryCountdownRules.timerForLocalBooking("A01", "东区", now)
        assertEquals("待签到 · 剩 18 分", LibraryCountdownRules.summaryText(timer, now + 12L * 60_000L))
        assertEquals("待签到 · 可能已超时", LibraryCountdownRules.summaryText(timer, now + 31L * 60_000L))

        val external = LibraryBookingTimer("A01", "东区", LibraryCountdownKind.LEAVE, null, now)
        assertTrue(LibraryCountdownRules.summaryText(external, now).startsWith("暂离 · 上次查到 "))
    }
}
