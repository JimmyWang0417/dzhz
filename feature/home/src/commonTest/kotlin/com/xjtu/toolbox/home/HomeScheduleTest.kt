package com.xjtu.toolbox.home

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 四端首页共用的那一次课表读取。 */
class HomeScheduleTest {
    private val monday = LocalDate(2026, 9, 14)
    private val now = LocalDateTime(monday, LocalTime(7, 0))
    private val term = "2026-2027-1"
    private val math = CourseItem(
        courseName = "数学（假）", location = "主楼A-101", weekBits = "1", dayOfWeek = 1, startSection = 3, endSection = 4,
    )
    private val study = CustomCourse(
        accountId = "owner", courseName = "自修（假）", termCode = term, weekBits = "1", dayOfWeek = 1,
        startSection = 0, endSection = 0, startMinuteOfDay = 450, endMinuteOfDay = 480,
    )
    private val cache = object : ScheduleCacheStore {
        private val entries = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = entries[key]
        override fun writeJson(key: String, json: String) { entries[key] = json }
        override fun readJsonStale(key: String) = entries[key]
        override fun dropJson(key: String) { entries.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    private fun sync() {
        ScheduleCache.writeCurrentTerm(cache, term)
        ScheduleCache.writeStartDate(cache, term, monday)
        ScheduleCache.writeRawCourses(cache, term, listOf(math))
    }

    private suspend fun read(holidays: Set<LocalDate> = emptySet(), custom: suspend (String) -> List<CustomCourse>) =
        HomeSchedule.read(cache, now, { holidays }, rememberCourseNames = false, readCustom = custom)

    @Test fun nextUpAndWeatherBothCountCustomCoursesOfTheCurrentTerm() = runTest {
        sync()
        val asked = mutableListOf<String>()
        val home = read { asked += it; listOf(study) }
        assertEquals(listOf(term), asked)
        assertEquals("自修（假）", home.nextUp()?.title)
        assertEquals(listOf(math, study.toCourseItem()), home.weatherDay?.courses)
        assertEquals(1, home.weekNumber)
    }

    @Test fun schoolCoursesRemainWhenCustomOnesCannotBeRead() = runTest {
        sync()
        assertEquals("数学（假）", read { error("unavailable") }.nextUp()?.title)
    }

    /** 放假停的是教务的课，自建日程照常。 */
    @Test fun holidaysOnlyCancelSchoolCourses() = runTest {
        sync()
        val home = read(setOf(monday)) { listOf(study) }
        assertEquals("自修（假）", home.nextUp()?.title)
        assertEquals(listOf(study.toCourseItem()), home.weatherDay?.courses)
    }

    @Test fun neverSyncedIsNotTheSameAsNoClasses() = runTest {
        val home = read { error("没有学期就不该去读") }
        assertTrue(home.missing)
        assertEquals(0, home.weekNumber)
        assertNull(home.nextUp())
        assertNull(home.weatherDay)
    }
}
