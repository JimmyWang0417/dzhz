package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class HolidayCalendarTest {
    private class Cache : ScheduleCacheStore {
        val data = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = data[key]
        override fun readJsonStale(key: String) = data[key]
        override fun writeJson(key: String, json: String) { data[key] = json }
        override fun dropJson(key: String) { data.remove(key) }
        override fun ageMsOfJson(key: String) = data[key]?.let { 0L }
    }

    @Test fun primaryRangePersistsAndRestartsOffline() = runTest {
        val disk = Cache()
        val calendar = HolidayCalendar { url ->
            assertTrue(url.endsWith("/holidayAPI.json"))
            """{"Years":{"2026":[{"Name":"示例","StartDate":"2026-01-01","EndDate":"2026-01-03"}]}}"""
        }
        val days = calendar.refresh(disk)
        assertEquals((1..3).associate { LocalDate(2026, 1, it) to "示例" }, days)
        assertTrue(ScheduleCache.isTimetableKey("holiday_dates"))
        assertEquals(setOf("holiday_dates"), disk.data.keys)
        var requests = 0
        val next = HolidayCalendar { requests++; null }
        assertEquals(days, next.peekCached(disk))
        assertEquals(days, next.refresh(disk))
        assertEquals(0, requests)
        assertEquals(days, next.refresh(disk, force = true))
        assertEquals(3, requests)
    }

    @Test fun fallbackLoadsBothYearsAndExcludesWorkingWeekends() = runTest {
        val year = todayOnCampus().year
        val requests = mutableListOf<String>()
        val api = HolidayCalendar { url ->
            requests.add(url)
            if (url.endsWith("holidayAPI.json")) error("offline")
            val y = url.substringAfterLast('/').substringBefore('.').toInt()
            """{"days":[{"date":"$y-01-01","isOffDay":true},{"date":"$y-01-02","isOffDay":false}]}"""
        }
        assertEquals(listOf(year, year + 1).associate { LocalDate(it, 1, 1) to "节假日" }, api.refresh(Cache()))
        assertEquals(3, requests.size)
    }

    @Test fun cancellationAndAccountChangeNeverPublish() = runTest {
        val disk = Cache()
        var requests = 0
        assertFailsWith<CancellationException> {
            HolidayCalendar { requests++; throw CancellationException() }.refresh(disk)
        }
        assertEquals(1, requests)
        var active = true
        assertFailsWith<StaleSessionOperation> {
            withSessionGuard({ active }) {
                HolidayCalendar {
                    active = false
                    """{"Years":{"2026":[{"Name":"示例","StartDate":"2026-01-01","EndDate":"2026-01-03"}]}}"""
                }.refresh(disk)
            }
        }
        assertTrue(disk.data.isEmpty())
    }
}
