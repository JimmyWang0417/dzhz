package com.xjtu.toolbox.weather

import com.xjtu.toolbox.venue.OrderDetail
import com.xjtu.toolbox.venue.OrderInfo
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WeatherReminderTest {
    private val day = LocalDate(2026, 12, 26)
    private val now = Instant.parse("2026-12-26T01:00:00Z")
    /** 11 点的读数，指 10 点到 11 点有雨。 */
    private val rain = WeatherReading(now.epochSeconds + 2 * 3600, 61, 2.0)
    private val weather = CampusWeather(now.epochSeconds, rain, hourly = listOf(rain))

    @Test
    fun rainMatchesOnlyTheSameDayAndOverlappingHours() {
        assertFalse(weather.rainDuring(day, 9 * 60, 10 * 60, now))
        assertTrue(weather.rainDuring(day, 10 * 60 + 45, 11 * 60 + 15, now))
        assertFalse(weather.rainDuring(day, 11 * 60, 12 * 60, now))
        assertFalse(weather.rainDuring(LocalDate(2026, 12, 27), 600, 660, now))
        assertFalse(weather.copy(fetchedAt = now.epochSeconds - 4 * 3600).rainDuring(day, 600, 660, now))
    }

    @Test
    fun promptsRequireAnOutdoorClassOrConfirmedOutdoorReservation() {
        assertEquals("第 3 节有雨", weather.classRainHint(day, "大学体育", "东南操场", 3, 3, 600, 660, now))
        assertEquals("第 3–4 节课期间有雨", weather.classRainHint(day, "大学体育", "东南操场", 3, 4, 600, 690, now))
        assertNull(weather.classRainHint(day, "大学体育", "室内运动场", 3, 3, 600, 660, now))
        val detail = OrderDetail(day.toString(), "10:15-11:15", "2 号场", 0.0, "2", "室外网球场")
        val order = OrderInfo("1", 1, "2026-12-24", 0.0, listOf(detail))
        assertEquals("10:15-11:15 场地预约时段有雨", weather.reservationRainHint(order, now)?.text)
        assertNull(weather.reservationRainHint(order, Instant.parse("2026-12-26T02:15:00Z")))
        assertNull(weather.reservationRainHint(order.copy(status = 0), now))
        assertNull(weather.reservationRainHint(order.copy(status = 2), now))
    }
}
