package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.schedule.CourseItem
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DynamicSchedulePlanTest {
    private val monday = LocalDate(2026, 11, 2)
    private fun now(time: String, date: LocalDate = monday) = Instant.parse("${date}T$time+08:00")
    private fun course(name: String = "高等数学", start: Int = 1, end: Int = 2) = CourseItem(
        courseName = name, location = "中二-1200", weekBits = "11", dayOfWeek = 1,
        startSection = start, endSection = end, courseCode = name,
    )
    private fun agenda(start: Int = 600, end: Int = 630) = course("小组讨论").copy(
        courseCode = "custom_1", courseType = "日程", startMinuteOfDay = start, endMinuteOfDay = end,
    )

    @Test fun rainHintKeepsWalkDirectionsAndExpiresBeforeTheCourse() {
        val before = now("07:40:00")
        val at = before.toEpochMilliseconds()
        val expiry = now("07:55:00").toEpochMilliseconds()
        val plan = planDynamicSchedule(listOf(course()), monday, before)
        val notice = assertNotNull(plan.noticeAt(at, "该出发了", "有雨", expiry))
        assertEquals("该出发了 · 有雨", notice.detail)
        assertEquals(expiry, notice.expiresAt)
        assertEquals(plan.noticeAt(at), plan.noticeAt(at, rainHint = "有雨", rainValidUntil = at))
        assertEquals(now("08:00:00").toEpochMilliseconds(), plan.noticeAt(at, rainHint = "有雨")?.expiresAt)
        val during = now("08:20:00")
        val live = planDynamicSchedule(listOf(course()), monday, during)
        val ms = during.toEpochMilliseconds()
        assertEquals(live.noticeAt(ms), live.noticeAt(ms, rainHint = "有雨"))
    }

    @Test fun quietMarginsIncludeCoursesAndCustomAgendas() {
        val items = todayScheduleItems(listOf(course(), agenda()), monday, now("08:00:00"))
        fun until(time: String) = AutoQuietPolicy.bulletinUntil(true, false, now(time).toEpochMilliseconds(), items, null)
        assertNull(until("07:56:59"))
        assertEquals(now("09:53:00").toEpochMilliseconds(), until("07:57:00"))
        assertEquals(now("09:53:00").toEpochMilliseconds(), until("09:52:59"))
        assertNull(until("09:53:00"))
        assertEquals(now("10:33:00").toEpochMilliseconds(), until("09:57:00"))
        assertNull(until("10:33:00"))
    }

    @Test fun libraryRefreshThrottlesFailuresAndExpiresAtCampusClosing() {
        val at = now("21:00:00").toEpochMilliseconds()
        val seat = LibrarySeatFact("1", "A", "使用中", emptyList(), at)
        val refresh = AutoQuietPolicy.LIBRARY_REFRESH_MS
        val stale = AutoQuietPolicy.LIBRARY_STALE_MS
        assertEquals(at + refresh, AutoQuietPolicy.libraryRefreshAt(at, at, null))
        assertEquals(at + 2 * refresh, AutoQuietPolicy.libraryRefreshAt(at + refresh, at, at + refresh))
        assertEquals(at + 3 * refresh, AutoQuietPolicy.libraryRefreshAt(at + 2 * refresh, at, at + 2 * refresh))
        assertNull(AutoQuietPolicy.libraryRefreshAt(at + 3 * refresh, at, at + 3 * refresh))
        assertEquals(at + stale, AutoQuietPolicy.libraryUntil(at + stale - 1, seat, false))
        val renewed = seat.copy(at = at + refresh)
        assertEquals(at + 2 * refresh, AutoQuietPolicy.libraryRefreshAt(renewed.at, renewed.at, at + refresh))
        assertEquals(at + 2 * 60 * 60_000L, AutoQuietPolicy.libraryUntil(at + stale, renewed, false))
        assertNull(AutoQuietPolicy.libraryUntil(at + stale, seat, false))
        assertNull(AutoQuietPolicy.libraryUntil(at - 1, seat, false))

        val confirmed = now("22:40:00").toEpochMilliseconds()
        val close = now("23:00:00").toEpochMilliseconds()
        assertEquals(close, AutoQuietPolicy.libraryUntil(close - 1, confirmed))
        assertNull(AutoQuietPolicy.libraryUntil(close, confirmed))
        assertNull(AutoQuietPolicy.libraryUntil(now("00:01:00", monday.plus(1, DateTimeUnit.DAY)).toEpochMilliseconds(), confirmed))
        assertNull(AutoQuietPolicy.libraryRefreshAt(confirmed, confirmed, null))
    }

    @Test fun periodicReservationReadsDoNotRenewOrTransferDeskScanEvidence() {
        val scanAt = now("17:00:00").toEpochMilliseconds()
        val booked = LibrarySeatFact("1", "兴庆", "已预约", emptyList(), scanAt)
        val later = booked.copy(at = now("18:00:00").toEpochMilliseconds())
        val retained = AutoQuietPolicy.retainedDeskConfirmation(booked, later, scanAt)
        assertEquals(scanAt, retained)
        val evidence = assertNotNull(AutoQuietPolicy.libraryConfirmedAt(later, retained))
        val staleAt = now("18:30:00").toEpochMilliseconds()
        assertEquals(staleAt, AutoQuietPolicy.libraryUntil(staleAt - 1, evidence))
        assertNull(AutoQuietPolicy.libraryUntil(staleAt, evidence))
        // The old scan no longer silences notifications, but a fresh check is due until closing.
        assertEquals(staleAt, AutoQuietPolicy.libraryRefreshAt(later.at, evidence, later.at))
        assertTrue(AutoQuietPolicy.libraryRefreshDue(staleAt, evidence, null))
        assertFalse(AutoQuietPolicy.libraryRefreshDue(staleAt, evidence, staleAt))
        assertEquals(staleAt + AutoQuietPolicy.LIBRARY_REFRESH_MS, AutoQuietPolicy.libraryRefreshAt(staleAt, evidence, staleAt))
        assertNull(AutoQuietPolicy.retainedDeskConfirmation(booked, later.copy(area = "雁塔"), scanAt))
        assertNull(AutoQuietPolicy.retainedDeskConfirmation(booked, later.copy(seat = "2"), scanAt))
        assertNull(AutoQuietPolicy.retainedDeskConfirmation(booked, later.copy(status = "暂离"), scanAt))
        assertNull(AutoQuietPolicy.retainedDeskConfirmation(booked, null, scanAt))
        assertNull(AutoQuietPolicy.libraryConfirmedAt(later, null))
        assertEquals(later.at, AutoQuietPolicy.libraryConfirmedAt(later.copy(status = "使用中"), null))
    }

    @Test fun overlappingSourcesEndIndependentlyAndTurningOffBypassesAllOfThem() {
        val at = now("08:30:00").toEpochMilliseconds()
        val items = todayScheduleItems(listOf(course(), agenda(500, 540)), monday, now("08:30:00"))
        val seat = LibrarySeatFact("1", "A", "使用中", emptyList(), at)
        val focusUntil = now("10:20:00").toEpochMilliseconds()
        val classUntil = now("09:53:00").toEpochMilliseconds()
        fun until(booking: LibrarySeatFact?, desk: Boolean = false, time: Long = at) =
            AutoQuietPolicy.bulletinUntil(true, false, time, items, booking, desk)

        assertEquals(now("10:00:00").toEpochMilliseconds(), until(seat))
        assertEquals(classUntil, until(seat.copy(status = "暂离")))
        assertEquals(classUntil, until(seat.copy(status = "已完成")))
        assertEquals(classUntil, until(seat.copy(status = "已离馆")))
        assertEquals(classUntil, until(seat.copy(status = "已取消")))
        assertEquals(classUntil, until(null))
        assertEquals(classUntil, until(seat.copy(status = "已预约")))
        assertEquals(now("10:00:00").toEpochMilliseconds(), until(seat.copy(status = "已预约"), desk = true))
        assertEquals(now("10:00:00").toEpochMilliseconds(), until(seat, time = classUntil))
        assertNull(until(null, time = classUntil))
        assertEquals(focusUntil, AutoQuietPolicy.bulletinUntil(true, false, at, items, seat, focusUntilMs = focusUntil))
        assertNull(AutoQuietPolicy.bulletinUntil(true, true, at, items, seat, focusUntilMs = focusUntil))
        assertEquals(focusUntil, AutoQuietPolicy.bulletinUntil(false, false, at, items, seat, focusUntilMs = focusUntil))
        assertNull(AutoQuietPolicy.bulletinUntil(false, false, at, items, seat))
        assertNull(AutoQuietPolicy.bulletinUntil(false, false, focusUntil, items, seat, focusUntilMs = focusUntil))
    }

    @Test fun `课前展示下一项 精确到秒排开始边界`() {
        val plan = planDynamicSchedule(listOf(course(), agenda()), monday, now("07:59:59"))
        assertEquals("高等数学", plan.current!!.course.courseName)
        assertFalse(plan.ongoing)
        assertEquals(now("08:00:00").toEpochMilliseconds(), plan.nextRefreshAt)
        assertEquals(1, plan.coursesLeft)
        assertEquals(1, plan.agendasLeft)
    }

    @Test fun `开始时切到进行中 结束时切到下一项且更新数量`() {
        val items = listOf(course(), agenda())
        val during = planDynamicSchedule(items, monday, now("08:00:00"))
        assertTrue(during.ongoing)
        assertEquals(now("09:50:00").toEpochMilliseconds(), during.nextRefreshAt)
        val after = planDynamicSchedule(items, monday, now("09:50:00"))
        assertEquals("小组讨论", after.current!!.course.courseName)
        assertFalse(after.ongoing)
        assertEquals(0, after.coursesLeft)
        assertEquals(1, after.agendasLeft)
    }

    @Test fun `重叠安排先显示最早结束的进行项并保留其他安排`() {
        val short = agenda(510, 540)
        val plan = planDynamicSchedule(listOf(course(), short), monday, now("08:30:00"))
        assertEquals(short, plan.current!!.course)
        assertEquals(now("09:00:00").toEpochMilliseconds(), plan.nextRefreshAt)
        assertEquals("高等数学", planDynamicSchedule(listOf(course(), short), monday, now("09:00:00")).current!!.course.courseName)
    }

    @Test fun `节假日不推教务课程 自建日程与自建课程照常`() {
        val customClass = course("自建实验课").copy(courseCode = "custom_2", courseType = "自定义")
        val plan = planDynamicSchedule(listOf(course(), agenda(), customClass), monday, now("07:00:00"), setOf(monday))
        assertEquals(customClass, plan.current!!.course)
        assertEquals(1, plan.coursesLeft)
        assertEquals(1, plan.agendasLeft)
    }

    @Test fun `分钟级日程不用课节时间 结束为午夜仍正确收起`() {
        val plan = planDynamicSchedule(listOf(agenda(1430, 1440)), monday, now("23:51:00"))
        assertTrue(plan.ongoing)
        assertEquals(1430, plan.current!!.startMinute)
        assertEquals(now("00:00:00", monday.plus(1, DateTimeUnit.DAY)).toEpochMilliseconds(), plan.nextRefreshAt)
    }

    @Test fun `夏季午后课程按夏季作息 冬季不延后`() {
        val summerMonday = LocalDate(2026, 6, 1)
        val item = course(start = 5, end = 6)
        val summer = planDynamicSchedule(listOf(item), summerMonday, now("13:00:00", summerMonday))
        val winter = planDynamicSchedule(listOf(item), monday, now("13:00:00"))
        assertEquals(870, summer.current!!.startMinute)
        assertEquals(840, winter.current!!.startMinute)
    }

    @Test fun `缺学期日期 已结束 错周次 错星期 开学前均不猜课程`() {
        val item = course()
        assertNull(planDynamicSchedule(listOf(item), null, now("07:00:00")).current)
        assertNull(planDynamicSchedule(listOf(item), monday, now("09:50:00")).current)
        assertNull(planDynamicSchedule(listOf(item.copy(weekBits = "01")), monday, now("07:00:00")).current)
        assertNull(planDynamicSchedule(listOf(item.copy(dayOfWeek = 2)), monday, now("07:00:00")).current)
        assertNull(planDynamicSchedule(listOf(item), monday.plus(7, DateTimeUnit.DAY), now("07:00:00")).current)
    }

    @Test fun `今日无剩余时收起 跨天仍安排下一次检查`() {
        val plan = planDynamicSchedule(emptyList(), monday, now("23:59:59"))
        assertNull(plan.current)
        assertEquals(now("00:00:00", monday.plus(1, DateTimeUnit.DAY)).toEpochMilliseconds(), plan.nextRefreshAt)
    }

    @Test fun `设备时区不同也按校园时间选择课程`() {
        val campusNow = now("08:30:00")
        val utcNow = Instant.parse("2026-11-02T00:30:00Z")
        assertEquals(
            planDynamicSchedule(listOf(course()), monday, campusNow),
            planDynamicSchedule(listOf(course()), monday, utcNow),
        )
    }

    @Test fun `通知内容和计时目标沿用课前与进行中规则`() {
        val before = now("07:59:00")
        val beforePlan = planDynamicSchedule(listOf(course(), agenda()), monday, before)
        val first = assertNotNull(beforePlan.noticeAt(before.toEpochMilliseconds()))
        assertEquals("接下来课程 · 高等数学", first.title)
        assertEquals("距开始", first.countdownLabel)
        assertEquals("08:00–09:50 · 中二-1200", first.detail)
        assertEquals("${first.detail}\n今日剩余 1 项课程 · 1 项日程", first.expandedText)
        assertEquals(now("08:00:00").toEpochMilliseconds(), first.targetAt)
        assertEquals(now("08:00:00").toEpochMilliseconds(), beforePlan.nextRefreshAt)
        assertEquals(now("09:50:00").toEpochMilliseconds(), first.expiresAt)
        assertEquals("课程进行中", first.countdownPresetTitle)
        assertEquals("距结束", first.countdownPresetContent)

        val during = now("08:10:00")
        val duringPlan = planDynamicSchedule(listOf(course(), agenda()), monday, during)
        val live = assertNotNull(duringPlan.noticeAt(during.toEpochMilliseconds()))
        assertEquals("正在进行课程 · 高等数学", live.title)
        assertEquals("距结束", live.countdownLabel)
        assertEquals(now("09:50:00").toEpochMilliseconds(), live.targetAt)
        assertEquals(now("09:50:00").toEpochMilliseconds(), live.expiresAt)
        assertNull(live.countdownPresetTitle)
        assertNull(live.countdownPresetContent)
    }

    @Test fun `自建日程仍在边界到期且不请求课程计时预设`() {
        val before = now("09:59:00")
        val plan = planDynamicSchedule(listOf(agenda(600, 630)), monday, before)
        val notice = assertNotNull(plan.noticeAt(before.toEpochMilliseconds()))
        assertEquals(now("10:00:00").toEpochMilliseconds(), notice.targetAt)
        assertEquals(plan.nextRefreshAt, notice.expiresAt)
        assertFalse(notice.courseCountdown)
        assertNull(notice.countdownPresetTitle)
        assertNull(notice.countdownPresetContent)
    }

    @Test fun `步行提示覆盖正文且空课表不产生通知`() {
        val at = now("07:59:00")
        val nowMs = at.toEpochMilliseconds()
        val plan = planDynamicSchedule(listOf(course()), monday, at)
        assertEquals("到出发时间", plan.noticeAt(nowMs, "到出发时间")?.detail)
        assertNull(planDynamicSchedule(emptyList(), monday, at).noticeAt(nowMs))
    }
}
