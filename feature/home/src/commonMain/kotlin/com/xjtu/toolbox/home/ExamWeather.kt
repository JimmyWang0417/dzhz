package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.isRain
import com.xjtu.toolbox.weather.isSnow
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant

/** 考试前一晚几点起提天气。 */
private const val EVE_HOUR = 18

/** 从考试前一晚到开考，带上开考时的天气；认不出考场在哪个校区、或不在天气所在的校区时不带。 */
internal fun HomeExam.withWeather(weather: CampusWeather?, now: LocalDateTime): HomeExam {
    val note = weather?.let { examWeather(it, now) } ?: return this
    return copy(weather = note)
}

private fun HomeExam.examWeather(weather: CampusWeather, now: LocalDateTime): String? {
    if (!hasClock || now >= startAt || !weather.isUsable(now.toInstant(CampusTimeZone))) return null
    val daysLeft = startAt.date.toEpochDays() - now.date.toEpochDays()
    if (daysLeft > 1 || daysLeft == 1L && now.hour < EVE_HOUR) return null
    if (place?.let { UsualCampus.campusOf(it.substringBefore(" · ")) } != weather.campus) return null
    val start = startAt.toInstant(CampusTimeZone).epochSeconds
    val near = weather.hourly.filter { abs(it.time - start) < HOUR }.minByOrNull { abs(it.time - start) } ?: return null
    // 雨雪说的是那个钟点之前的一小时：取开考前后各半小时沾到的那几个钟点
    val around = weather.hourly.filter { it.time > start - HOUR / 2 && it.time < start + HOUR + HOUR / 2 }
    val degrees = near.temperature.roundToInt().toString()
    val strings = HomeStrings.current
    return when {
        around.any { it.isSnow } -> strings.examWeatherSnow(degrees)
        around.any { it.isRain } -> strings.examWeatherRain(degrees)
        else -> strings.examWeather(degrees)
    }
}

private const val HOUR = 3600L
