package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate

/** 离线课表宿主：本周一开学、共 4 周，周一 1–2 节「高等数学」，第 1、2 周周三各一门实验。 */
internal fun scheduleFixtureHost(changes: List<ScheduleChangeEvent> = emptyList()): ScheduleHost {
    val cache = KeyValueScheduleCacheStore(keyValueStore("schedule"))
    val term = "2026-2027-1"
    val today = nowOnCampus().date
    val monday = LocalDate.fromEpochDays(today.toEpochDays() - today.dayOfWeek.ordinal)
    ScheduleCache.writeCurrentTerm(cache, term)
    ScheduleCache.writeLastTerm(cache, term)
    ScheduleCache.writeStartDate(cache, term, monday, weeks = 4)
    ScheduleCache.writeOptimizedCourses(cache, term, listOf(
        CourseItem("高等数学", location = "教学楼 101", weekBits = "1111", dayOfWeek = 1, startSection = 1, endSection = 2, courseCode = "math"),
        CourseItem("一周实验", location = "实验楼 102", weekBits = "1000", dayOfWeek = 3, startSection = 3, endSection = 4, courseCode = "lab-1"),
        CourseItem("二周实验", location = "实验楼 203", weekBits = "0100", dayOfWeek = 3, startSection = 3, endSection = 4, courseCode = "lab-2"),
    ))
    return object : ScheduleHost {
        override val honored = emptySet<ScheduleCapability>()
        override val io = Dispatchers.Unconfined
        override val courseLinks = null
        override fun cache(accountId: String?) = cache
        override val customCourses = KeyValueCustomCourseStore(keyValueStore("custom"))
        override val login = object : ScheduleLogin {
            override val accountId = "fixture"
            override val studentId = ""
            override val hasCredentials = false
        }
        override val session = object : ScheduleSession {
            override fun changeEvents(termCode: String) = if (termCode == term) changes else emptyList()
            override val source = null
            override val isLoggedIn = false
            override suspend fun ensureLogin(userInitiated: Boolean) = error("offline fixture")
            override suspend fun reAuthenticate(userInitiated: Boolean) = error("offline fixture")
            override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean) =
                error("offline fixture")
        }
        override val holidays = object : HolidaySource {
            override fun peekCached(cache: ScheduleCacheStore) = emptyMap<LocalDate, String>()
            override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean) = peekCached(cache)
        }
    }
}
