package com.xjtu.toolbox.weather

import com.xjtu.toolbox.profile.UsualCampus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 查询位置固定为各校区附近，不使用用户的定位。 */
private val CAMPUS_POINTS = mapOf(
    "兴庆校区" to "latitude=34.24665&longitude=108.97858", // l10n-ignore
    "雁塔校区" to "latitude=34.21791&longitude=108.93552", // l10n-ignore
    "曲江校区" to "latitude=34.22549&longitude=108.99605", // l10n-ignore
    "创新港校区" to "latitude=34.25755&longitude=108.65215", // l10n-ignore
    "苏州校区" to "latitude=31.26955&longitude=120.74100", // l10n-ignore
)

internal fun openMeteoUrl(campus: String): String =
    "https://api.open-meteo.com/v1/forecast?${CAMPUS_POINTS[campus] ?: CAMPUS_POINTS.getValue(UsualCampus.DEFAULT)}" +
        "&current=temperature_2m,weather_code,snow_depth&hourly=temperature_2m,weather_code&past_hours=24&forecast_hours=48&timeformat=unixtime"

@Serializable
internal data class OpenMeteoForecast(val current: Current, val hourly: Hourly) {
    @Serializable
    data class Current(
        val time: Long,
        @SerialName("temperature_2m") val temperature: Double,
        @SerialName("weather_code") val code: Int,
        @SerialName("snow_depth") val snowDepth: Double? = null,
    )

    @Serializable
    data class Hourly(
        val time: List<Long>,
        @SerialName("temperature_2m") val temperature: List<Double?>,
        @SerialName("weather_code") val code: List<Int?>,
    )

    /** 缺值的小时跳过，不当成没有雨雪。 */
    fun toCampusWeather(fetchedAt: Long, campus: String = UsualCampus.DEFAULT): CampusWeather {
        val now = WeatherReading(current.time, current.code, current.temperature)
        val all = hourly.time.mapIndexedNotNull { i, time ->
            WeatherReading(time, hourly.code.getOrNull(i) ?: return@mapIndexedNotNull null, hourly.temperature.getOrNull(i) ?: return@mapIndexedNotNull null)
        }
        return CampusWeather(
            campus = campus,
            fetchedAt = fetchedAt,
            current = now,
            hasSnowCover = current.snowDepth?.let { it > 0 },
            hourly = all.filter { it.time > now.time - 3600 },
            morning = all.firstOrNull { it.campusTime.date == now.campusTime.date && it.campusTime.hour == CampusWeather.MORNING_HOUR },
        )
    }
}
