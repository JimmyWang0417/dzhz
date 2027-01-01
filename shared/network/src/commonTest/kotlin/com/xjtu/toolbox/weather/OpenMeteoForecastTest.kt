package com.xjtu.toolbox.weather

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals

class OpenMeteoForecastTest {
    @Test
    fun convertsResponseAndSkipsHoursWithMissingValues() {
        val body = """{"latitude":34.27,"timezone":"GMT","current_units":{"time":"unixtime"},
            "current":{"time":1798366500,"interval":900,"temperature_2m":0.4,"weather_code":71,"snow_depth":0.02},
            "hourly":{"time":[1798365600,1798369200,1798372800],"temperature_2m":[0.8,null,-0.8],"weather_code":[71,73,61]}}"""
        val weather = AppJson.decodeFromString<OpenMeteoForecast>(body).toCampusWeather(fetchedAt = 1798366600)
        assertEquals(WeatherReading(1798366500, 71, 0.4), weather.current)
        assertEquals(true, weather.hasSnowCover)
        assertEquals(listOf(WeatherReading(1798365600, 71, 0.8), WeatherReading(1798372800, 61, -0.8)), weather.hourly)
    }

    /** 过去的钟点只用来留住今早八点，逐时预报里不能出现已经过去的。 */
    @Test
    fun keepsThisMorningButNotOtherPastHours() {
        // 2026-12-28 20:15、08:00、19:00、20:00、次日 08:00（北京时间）
        val body = """{"current":{"time":1798460100,"temperature_2m":3.0,"weather_code":0},
            "hourly":{"time":[1798416000,1798455600,1798459200,1798502400],"temperature_2m":[5.0,4.0,3.0,-4.0],"weather_code":[0,0,0,0]}}"""
        val weather = AppJson.decodeFromString<OpenMeteoForecast>(body).toCampusWeather(fetchedAt = 1798460100)
        assertEquals(WeatherReading(1798416000, 0, 5.0), weather.morning)
        assertEquals(listOf(1798459200L, 1798502400L), weather.hourly.map { it.time })
    }
}
