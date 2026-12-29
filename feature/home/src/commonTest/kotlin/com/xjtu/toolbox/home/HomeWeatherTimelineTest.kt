package com.xjtu.toolbox.home

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.WeatherReading
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeWeatherTimelineTest {
    private val monday = LocalDate(2026, 12, 28)
    private val midnight = LocalDateTime(monday, LocalTime(0, 0)).toInstant(CampusTimeZone)
    private val now = LocalDateTime(monday, LocalTime(7, 30)).toInstant(CampusTimeZone)
    private val first = CourseItem(
        courseName = "数学", location = "主楼A-101", weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2,
    )
    private val second = first.copy(courseName = "物理", location = "中1-201", startSection = 3, endSection = 4)
    private fun hour(h: Int, code: Int = 0) = WeatherReading(midnight.epochSeconds + h * 3600L, code, 12.0)
    private fun forecast(vararg hours: WeatherReading) =
        CampusWeather(now.epochSeconds, hour(7), hourly = hours.toList())

    private fun rows(weather: CampusWeather, vararg courses: CourseItem) =
        weatherTimeline(weather, HomeWeatherDay.from(monday, monday, courses.toList(), emptySet()), now)

    @Test fun mergesClassesAndTransfersWithHourlyWeatherInTimeOrder() {
        val entries = rows(forecast(hour(8, 61), hour(9), hour(10, 80), hour(11, 61)), second, first)
        assertEquals(entries.map { it.minute }.sorted(), entries.map { it.minute })
        val lessons = entries.filter { it.kind != WeatherMoment.Kind.FORECAST }
        assertEquals(listOf(480, 590, 610, 720), lessons.filterNot { it.kind == WeatherMoment.Kind.WALK }.map { it.minute })
        val walk = lessons.single { it.kind == WeatherMoment.Kind.WALK }
        assertTrue(walk.minute in 590 until 610)
        assertTrue("中心一楼" in walk.title && walk.rain)
        assertTrue(lessons.first().rain)
        assertTrue(lessons[1].rain)
        assertFalse(lessons.last().rain)
    }

    @Test fun rainUsesTheHourEndingAtTheForecastTimestamp() {
        val entries = rows(forecast(hour(9, 61), hour(10)), first)
        assertTrue(entries.none { it.rain })
        val late = first.copy(startSection = 3, endSection = 3)
        val boundary = rows(forecast(hour(11, 61), hour(12)), late)
        assertTrue(boundary.single { it.kind == WeatherMoment.Kind.START }.rain)
        assertFalse(boundary.single { it.kind == WeatherMoment.Kind.END }.rain)
    }

    @Test fun noScheduleOrNoClassesShowsOnlyHourlyWeatherIncludingTomorrow() {
        val weather = forecast(hour(9), hour(24), hour(25))
        val days = listOf(
            null, HomeWeatherDay.from(monday, null, listOf(first), emptySet()),
            HomeWeatherDay.from(monday, monday, listOf(first), setOf(monday)),
            HomeWeatherDay.from(monday, monday, listOf(first.copy(weekBits = "01"), second.copy(dayOfWeek = 2)), emptySet()),
            HomeWeatherDay(LocalDate(2026, 12, 27), listOf(first)),
        )
        for (day in days) {
            val entries = weatherTimeline(weather, day, now)
            assertTrue(entries.all { it.kind == WeatherMoment.Kind.FORECAST })
            assertEquals(listOf(540, 0, 60), entries.map { it.minute })
            assertEquals(LocalDate(2026, 12, 29), entries.last().date)
        }
    }

    @Test fun noWalkForSameBuildingUnknownRoomOrOverlap() {
        for (next in listOf(second.copy(location = "主楼A-202"), second.copy(location = ""),
            second.copy(location = "未定教室"), second.copy(startSection = 2))) {
            assertTrue(rows(forecast(hour(10)), first, next).none { it.kind == WeatherMoment.Kind.WALK })
        }
    }

    @Test fun explicitMinutesAndSummerTimetableAreRespected() {
        val summer = LocalDate(2026, 6, 1)
        val instant = LocalDateTime(summer, LocalTime(7, 0)).toInstant(CampusTimeZone)
        val weather = forecast().copy(fetchedAt = instant.epochSeconds)
        val day = HomeWeatherDay(summer, listOf(
            first.copy(startMinuteOfDay = 515, endMinuteOfDay = 575),
            second.copy(startSection = 5, endSection = 6, location = ""),
        ))
        val entries = weatherTimeline(weather, day, instant)
        assertEquals(listOf(515, 575, 870, 980), entries.map { it.minute })
        assertTrue(entries.none { it.rain })
    }

    @Test fun customLookupUsesCurrentAccountAndTermAndFallsBackToSchoolCourses() = runTest {
        val schedule = ScheduleCache.TermSchedule("term", listOf(first), monday)
        val custom = CustomCourse(
            accountId = "owner", courseName = "实验", termCode = "term", weekBits = "1",
            dayOfWeek = 1, startSection = 12, endSection = 12,
        )
        val requests = mutableListOf<Pair<String, String>>()
        suspend fun load(account: String?) = HomeWeatherDay.fromCache(monday, schedule, emptySet(), account) { id, term ->
            requests += id to term
            listOf(custom, custom.copy(note = "[AGENDA]待办"))
        }
        assertEquals(listOf(first), load(null)?.courses)
        assertEquals(listOf(first, custom.toCourseItem()), load("owner")?.courses)
        assertEquals(listOf("owner" to "term"), requests)
        val failed = HomeWeatherDay.fromCache(monday, schedule, emptySet(), "owner") { _, _ -> error("unavailable") }
        assertEquals(listOf(first), failed?.courses)
    }

    @Test fun customEveningSectionsUseHourlyGridAndIgnoreOrdinaryAgenda() {
        val evening = first.copy(courseCode = "custom_1", startSection = 12, endSection = 12)
        val agenda = evening.copy(courseType = "日程")
        val school = evening.copy(courseCode = "school")
        val invalid = evening.copy(startSection = 15, endSection = 15)
        assertEquals(listOf(1140, 1200), rows(forecast(), evening, agenda, school, invalid).map { it.minute })
        val holiday = HomeWeatherDay.from(monday, monday, listOf(first, evening, agenda), setOf(monday))
        assertEquals(listOf(evening), holiday?.courses)
    }

    @Test fun overlappingCoursesDoNotSuggestLeavingBeforeTheLastClassEnds() {
        val long = first.copy(startMinuteOfDay = 480, endMinuteOfDay = 720)
        val short = second.copy(startMinuteOfDay = 540, endMinuteOfDay = 600)
        val during = first.copy(startMinuteOfDay = 660, endMinuteOfDay = 700)
        assertTrue(rows(forecast(), short, long, during).none { it.kind == WeatherMoment.Kind.WALK })
        val after = second.copy(startMinuteOfDay = 725, endMinuteOfDay = 780)
        val transfer = rows(forecast(), short, after, long).single { it.kind == WeatherMoment.Kind.WALK }
        assertTrue(transfer.minute in 720 until 725)
        assertTrue("中心一楼" in transfer.title)
    }

    @Test fun missingHourlyDataKeepsLessonsAndShowsNoticeOnlyWhenNeeded() {
        val lessons = rows(forecast(), first, second)
        assertEquals(5, lessons.size)
        assertTrue(lessons.coursesWithoutForecast())
        assertTrue(lessons.none { it.rain })
        assertFalse(rows(forecast()).coursesWithoutForecast())
        assertFalse(rows(forecast(hour(9)), first).coursesWithoutForecast())
    }

    @Test fun staleForecastIsNotDisplayed() {
        assertTrue(rows(forecast(hour(8, 61)).copy(fetchedAt = now.epochSeconds - 14400), first).isEmpty())
    }
}
