package com.xjtu.toolbox.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 查询位置固定为兴庆校区附近，不使用用户的定位。 */
internal const val OPEN_METEO_URL = "https://api.open-meteo.com/v1/forecast?latitude=34.24665&longitude=108.97858" +
    "&current=temperature_2m,weather_code,snow_depth&hourly=temperature_2m,weather_code&forecast_hours=48&timeformat=unixtime"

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
    fun toCampusWeather(fetchedAt: Long) = CampusWeather(
        fetchedAt = fetchedAt,
        current = WeatherReading(current.time, current.code, current.temperature),
        hasSnowCover = current.snowDepth?.let { it > 0 },
        hourly = hourly.time.mapIndexedNotNull { i, time ->
            WeatherReading(time, hourly.code.getOrNull(i) ?: return@mapIndexedNotNull null, hourly.temperature.getOrNull(i) ?: return@mapIndexedNotNull null)
        },
    )
}
