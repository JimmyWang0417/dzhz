package com.xjtu.toolbox.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * 课变成周表的条目：起止（[CourseItem.clockMinutes]）和这一周按哪套作息（[WeekSeasons]）。排版本身由组件库测。
 * 夏令作息：第 4 节 11:10–12:00，第 5 节 14:30–15:20，第 11 节 21:40–22:30；冬令第 5 节 14:00–14:50，第 11 节 21:10–22:00。
 */
class ScheduleGridItemsTest {

    private fun section(name: String, day: Int, start: Int, end: Int) = CourseItem(
        courseName = name, dayOfWeek = day, startSection = start, endSection = end,
    )

    private fun timed(name: String, day: Int, start: String, end: String) = CourseItem(
        courseName = name, dayOfWeek = day, startSection = 1, endSection = 1,
        startMinuteOfDay = start.minutes(), endMinuteOfDay = end.minutes(),
    )

    private fun String.minutes() = split(":").let { (h, m) -> h.toInt() * 60 + m.toInt() }

    private fun week(monday: LocalDate) = List(7) { monday.plus(it, DateTimeUnit.DAY) }

    // ── 条目起止 ──

    @Test
    fun `clock minutes prefer valid custom clock, else sections of the given season`() {
        assertEquals(840 to 890, section("冬五", 1, 5, 5).clockMinutes(summer = false))
        assertEquals(870 to 920, section("夏五", 1, 5, 5).clockMinutes(summer = true))
        assertEquals(0 to 60, timed("零点", 1, "00:00", "01:00").clockMinutes(true))
        assertEquals(23 * 60 to 24 * 60, timed("到午夜", 1, "23:00", "24:00").clockMinutes(true))
    }

    @Test
    fun `invalid custom clock falls back to sections`() {
        val reversed = CourseItem(dayOfWeek = 1, startSection = 1, endSection = 2, startMinuteOfDay = 600, endMinuteOfDay = 500)
        val beyondDay = CourseItem(dayOfWeek = 1, startSection = 1, endSection = 2, startMinuteOfDay = 1400, endMinuteOfDay = 1500)
        val zeroLength = CourseItem(dayOfWeek = 1, startSection = 1, endSection = 2, startMinuteOfDay = 600, endMinuteOfDay = 600)
        listOf(reversed, beyondDay, zeroLength).forEach { assertEquals(480 to 590, it.clockMinutes(true)) }
    }

    @Test
    fun `legacy custom entries without clock read sections as hours from 8am, like the editor`() {
        val legacy = CourseItem(startSection = 5, endSection = 6, courseCode = "${CUSTOM_COURSE_CODE_PREFIX}1")
        // 第 5–6「节」= 12:00–14:00，两套作息都一样
        assertEquals(720 to 840, legacy.clockMinutes(summer = true))
        assertEquals(720 to 840, legacy.clockMinutes(summer = false))
        assertEquals(480 to 1320, CourseItem(startSection = -3, endSection = 99, courseCode = "${CUSTOM_COURSE_CODE_PREFIX}2").clockMinutes(true))
    }

    @Test
    fun `sections outside the timetable are clamped, end before start uses the start section`() {
        assertEquals(480 to 530, CourseItem(startSection = 0, endSection = 0).clockMinutes(true))
        assertEquals(1300 to 1350, CourseItem(startSection = 14, endSection = 20).clockMinutes(true))
        assertEquals(870 to 920, CourseItem(startSection = 5, endSection = 3).clockMinutes(true))
    }

    // ── 纵轴 ──

    // ── 作息 ──

    @Test
    fun `an ordinary week uses its own season even when today is in the other one`() {
        val winterWeek = WeekSeasons(week(LocalDate(2026, 3, 9)), todaySummer = true)
        assertEquals(false, winterWeek.summer)
        assertNull(winterWeek.shift)
        assertEquals(true, WeekSeasons(null, todaySummer = true).summer)
    }

    @Test
    fun `the week that crosses seasons shifts only the days of the other season`() {
        // 2026-04-27 是周一，周五是 5 月 1 日
        val dates = week(LocalDate(2026, 4, 27))
        val fromSpring = WeekSeasons(dates, todaySummer = false)
        assertEquals(setOf(4, 5, 6), fromSpring.shift?.days)
        assertEquals("夏", fromSpring.shift?.mark)
        val fromSummer = WeekSeasons(dates, todaySummer = true)
        assertEquals(setOf(0, 1, 2, 3), fromSummer.shift?.days)
        assertEquals("冬", fromSummer.shift?.mark)
    }

    @Test
    fun `section courses cover exactly the row of their own day`() {
        val seasons = WeekSeasons(week(LocalDate(2026, 4, 27)), todaySummer = false)
        for (day in 1..7) {
            val rows = if (seasons.summerOn(day) == seasons.summer) sectionRows(seasons.summer) else seasons.shift!!.rows
            assertEquals(rows[4].from to rows[5].to, section("五六节", day, 5, 6).clockOn(seasons.summerOn(day)))
        }
    }

    @Test
    fun `only section 11 waits for something to land on it`() {
        listOf(true, false).forEach { summer ->
            assertEquals(listOf("11"), sectionRows(summer).filter { it.optional }.map { it.label })
        }
        assertTrue(sectionRows(true).size == sectionRows(false).size)
    }
}
