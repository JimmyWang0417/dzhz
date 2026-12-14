package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** 小组件、首页、屁岱共用的「本学期某天有什么课」：学期认定、自建日程、周次封顶。 */
class TermAgendaTest {

    private class MapCache : ScheduleCacheStore {
        val map = HashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = map[key]
        override fun writeJson(key: String, json: String) { map[key] = json }
        override fun readJsonStale(key: String) = map[key]
        override fun dropJson(key: String) { map.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (key in map) 0L else null
    }

    private class MapPrefs : KeyValueStore {
        private val map = HashMap<String, Any>()
        override fun getString(key: String) = map[key] as? String
        override fun putString(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
        override fun getBoolean(key: String, default: Boolean) = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int) = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String) = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun contains(key: String) = key in map
        override fun clear() = map.clear()
    }

    /** 2026 秋季学期，周一开学；12 月 7 日是第 16 周周一。 */
    private val start = LocalDate(2026, 8, 24)
    private val monday = LocalDate(2026, 12, 7)

    private fun course(name: String, day: Int, section: Int, weeks: String = "1".repeat(18)) =
        CourseItem(courseName = name, weekBits = weeks, dayOfWeek = day, startSection = section, endSection = section)

    @Test
    fun `本学期教务没排课也认本学期，自建日程照样出来`() = runTest {
        val cache = MapCache()
        ScheduleCache.writeTermList(cache, listOf("2026-2027-1", "2025-2026-2"))
        ScheduleCache.writeCurrentTerm(cache, "2026-2027-1")
        ScheduleCache.writeRawCourses(cache, "2026-2027-1", emptyList())
        ScheduleCache.writeRawCourses(cache, "2025-2026-2", listOf(course("上学期的课", 1, 1)))
        ScheduleCache.writeStartDate(cache, "2026-2027-1", start, weeks = 18)
        val custom = KeyValueCustomCourseStore(MapPrefs())
        custom.insert(
            CustomCourse(accountId = "a", courseName = "s", weekBits = "1".repeat(18), dayOfWeek = 1,
                startSection = 1, endSection = 1, termCode = "2026-2027-1"),
        )

        val agenda = checkNotNull(TermAgenda.load(cache, custom, "a"))
        assertEquals("2026-2027-1", agenda.termCode)
        assertEquals(listOf("s"), agenda.coursesOn(monday).map { it.courseName })
    }

    @Test
    fun `周次只在学期内给数字`() {
        val agenda = TermAgenda("t", emptyList(), start, totalWeeks = 18)
        assertEquals("第16周", agenda.weekLabel(monday))
        assertEquals(16, agenda.weekOf(monday))
        assertEquals("未开学", agenda.weekLabel(LocalDate(2026, 8, 17)))
        assertEquals("假期中", agenda.weekLabel(LocalDate(2027, 3, 1)))
        assertNull(agenda.weekOf(LocalDate(2027, 3, 1)))
    }

    @Test
    fun `放假只滤掉教务课`() {
        val own = course("自建", 1, 2).copy(courseCode = CUSTOM_COURSE_CODE_PREFIX + "1")
        val agenda = TermAgenda("t", listOf(course("高数", 1, 1), own), start, 18, holidays = mapOf(monday to "校庆"))
        assertEquals(listOf("自建"), agenda.coursesOn(monday).map { it.courseName })
    }
}
