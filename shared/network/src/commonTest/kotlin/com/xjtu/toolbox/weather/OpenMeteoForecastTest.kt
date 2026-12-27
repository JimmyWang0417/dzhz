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
}
