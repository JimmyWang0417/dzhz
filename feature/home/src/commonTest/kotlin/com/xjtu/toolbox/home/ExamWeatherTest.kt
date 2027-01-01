package com.xjtu.toolbox.home

import kotlin.test.assertNull
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.WeatherReading
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant

class ExamWeatherTest {
    private val eve = LocalDateTime(LocalDate(2027, 1, 7), LocalTime(20, 0))
    private val start = LocalDateTime(LocalDate(2027, 1, 8), LocalTime(9, 0))
    private val exam = HomeExam("高等数学", start, hasClock = true, label = "", place = "主楼B-205 · 座 37")

    @BeforeTest
    fun chinese() = AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)

    @AfterTest
    fun reset() = AppLocale.overrideForTest(null)

    /** 开考那个钟点 -2 度，[rainAt] 是报有雨的钟点（说的是它之前的一小时）。 */
    private fun forecast(now: LocalDateTime, rainAt: Int? = null, campus: String = "兴庆校区"): CampusWeather {
        val hours = (6..12).map { hour ->
            val at = LocalDateTime(start.date, LocalTime(hour, 0)).toInstant(CampusTimeZone).epochSeconds
            WeatherReading(at, if (hour == rainAt) 61 else 0, if (hour == 9) -2.0 else 5.0)
        }
        return CampusWeather(now.toInstant(CampusTimeZone).epochSeconds, hours.first(), hourly = hours, campus = campus)
    }

    private fun note(now: LocalDateTime, weather: CampusWeather?, at: HomeExam = exam) = at.withWeather(weather, now).weather

    @Test
    fun theEveningBeforeSaysWhatTheWeatherWillBe() {
        assertEquals("开考时 -2°", note(eve, forecast(eve)))
        assertEquals("开考时有雨，-2°", note(eve, forecast(eve, rainAt = 9)))
        assertEquals("开考时有雨，-2°", note(eve, forecast(eve, rainAt = 10)))
        assertEquals("开考时 -2°", note(eve, forecast(eve, rainAt = 12)))
    }

    @Test
    fun nothingIsAddedWhenItWouldBeTooEarlyOrWrong() {
        val noon = LocalDateTime(eve.date, LocalTime(12, 0))
        assertNull(note(noon, forecast(noon)))
        assertNull(note(start, forecast(start)))
        assertNull(note(eve, forecast(eve, campus = "创新港校区")))
        assertNull(note(eve, null))
        assertNull(note(eve, forecast(eve), exam.copy(place = "另行通知")), "认不出考场在哪个校区")
    }
}
