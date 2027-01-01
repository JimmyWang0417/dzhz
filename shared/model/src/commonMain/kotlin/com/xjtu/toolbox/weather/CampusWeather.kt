package com.xjtu.toolbox.weather

import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.time.Instant

@Serializable
data class WeatherReading(val time: Long, val code: Int, val temperature: Double) {
    val campusTime: LocalDateTime
        get() = Instant.fromEpochSeconds(time).toLocalDateTime(CampusTimeZone)

    val label: String?
        get() = weatherDescription(code)?.let { "$it ${temperature.roundToInt()}°" }
}

@Serializable
data class CampusWeather(
    val fetchedAt: Long,
    val current: WeatherReading,
    val hasSnowCover: Boolean? = null,
    val hourly: List<WeatherReading>,
    /** 哪个校区附近的。旧版存下的没有这一项，都是兴庆。 */
    val campus: String = UsualCampus.DEFAULT,
    /** 今天早上八点那一小时；过了也留着，[hourly] 里只有此刻以后的。 */
    val morning: WeatherReading? = null,
) {
    fun isUsable(now: Instant): Boolean = now.epochSeconds - fetchedAt in 0 until MAX_AGE_SECONDS

    companion object {
        const val MAX_AGE_SECONDS = 4 * 60 * 60L
        const val MORNING_HOUR = 8
    }
}

fun weatherDescription(code: Int): String? = when (code) {
    0 -> "晴"
    1 -> "大致晴朗"
    2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51 -> "小毛毛雨"
    53 -> "毛毛雨"
    55 -> "强毛毛雨"
    56, 57 -> "冻毛毛雨"
    61 -> "小雨"
    63 -> "中雨"
    65 -> "大雨"
    66, 67 -> "冻雨"
    71 -> "小雪"
    73 -> "中雪"
    75 -> "大雪"
    77 -> "雪粒"
    80, 81, 82 -> "阵雨"
    85, 86 -> "阵雪"
    95 -> "雷阵雨"
    96, 99 -> "雷阵雨伴冰雹"
    else -> null
}

val WeatherReading.isSnow: Boolean get() = code in setOf(71, 73, 75, 77, 85, 86)

val WeatherReading.isRain: Boolean
    get() = when (code) {
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82, 95, 96, 99 -> true
        else -> false
    }

/** 室内馆、风雨操场排除在外。球场沿用校园地图中的室外场地名称。 */
fun isOutdoorSportsPlace(place: String): Boolean =
    "室内" !in place && "风雨操场" !in place &&
        listOf("室外", "户外", "露天", "田径场", "操场", "运动场", "足球场", "篮球场", "网球场").any { it in place }

fun CampusWeather.rainDuring(date: LocalDate, startMinute: Int, endMinute: Int, now: Instant): Boolean {
    if (!isUsable(now) || date != now.toLocalDateTime(CampusTimeZone).date ||
        startMinute !in 0..1439 || endMinute !in (startMinute + 1)..1440
    ) return false
    val midnight = LocalDateTime(date, LocalTime(0, 0)).toInstant(CampusTimeZone).epochSeconds
    val start = midnight + startMinute * 60L
    val end = midnight + endMinute * 60L
    // Open-Meteo 的雨雪代码说的是前一小时：15 点有雨，指 14 点到 15 点
    return hourly.any { it.time - 3600 < end && it.time > start && it.isRain }
}
