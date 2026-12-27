package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeatherStore
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlin.time.Clock
import kotlin.time.Instant

/** 用户主动查询时可以刷新；后台小岱只读本机缓存。 */
class WeatherAgentTools(private val refresh: Boolean) : AgentTools {
    override val toolDefinitions = JsonArray(listOf(agentTool(
        "get_campus_weather",
        "查西安交大附近此刻和未来约 48 小时的逐小时天气（北京时间）。用户问带伞、" +
            "下雨、下雪、气温或户外出行天气时优先使用这个工具。数据缺失或超出覆盖时间时请说明。",
    ))).toString()

    override fun rateLimitKeyOf(toolName: String): String? = null
    override fun runsInParallel(toolName: String): Boolean = true

    override suspend fun execute(name: String, argsJson: String): String {
        if (name != "get_campus_weather") return ToolReply.notFound("tool", name)
        val weather = if (refresh) CampusWeatherStore.refresh() else CampusWeatherStore.cached()
        if (weather == null) return "暂时没有可用的校园天气数据。"
        val now = Clock.System.now()
        return buildString {
            appendLine("西安交大兴庆校区附近 · 北京时间 · Open-Meteo")
            appendLine("更新时间：${Instant.fromEpochSeconds(weather.fetchedAt).toLocalDateTime(CampusTimeZone)}")
            appendLine("当前天气（${weather.current.campusTime}）：${weather.current.label ?: "天气未知"}")
            weather.hasSnowCover?.let { appendLine(if (it) "地面有积雪" else "地面无积雪") }
            appendLine("逐小时预报（气温和云、雾为该时刻，雨雪为该时刻之前的一小时）：")
            for (hour in weather.hourly) {
                if (hour.time > now.epochSeconds) {
                    appendLine("${hour.campusTime} ${hour.label ?: "天气未知"}")
                }
            }
        }
    }
}
