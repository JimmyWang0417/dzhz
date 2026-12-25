package com.xjtu.toolbox.agent

import kotlinx.serialization.json.*

/** 查询条件与展示条件共用同一口径，避免模型传了节次却查询实时状态。 */
data class AgentRoomRequest(
    val view: String, val sections: List<Int>, val minimum: Int,
    /** 只看这一间。 */
    val room: String? = null,
    /** 从此刻起要能一直坐到这个时刻（距 00:00 的分钟）。 */
    val until: Int? = null,
)

/** `get_empty_rooms` 的 `seat`：记下 / 取消「我坐这儿」。弹确认和执行都用它解析，两边认的写法才一致。 */
enum class AgentSeatAction { SET, CLEAR;
    companion object {
        /** 没给返回 null；给了认不出的值抛 [IllegalArgumentException]。 */
        fun of(args: JsonObject): AgentSeatAction? = when (args.argStr("seat")?.trim()?.lowercase()) {
            null, "" -> null
            "set" -> SET
            "clear" -> CLEAR
            else -> throw IllegalArgumentException("seat 可选 set/clear")
        }
    }
}

fun agentRoomRequest(args: JsonObject): AgentRoomRequest {
    // argStr treats objects and arrays as absent, which would silently query today.
    args["date"]?.let { require(it == JsonNull || it is JsonPrimitive && it.isString) { "日期须为今天、明天或 yyyy-MM-dd" } }
    val display = args["display"] as? JsonObject
    fun value(key: String) = args[key] ?: display?.get(key)
    val sections = value("sections")?.let { raw ->
        require(raw is JsonArray) { "sections 须为节次数组" }
        raw.map { (it as? JsonPrimitive)?.intOrNull?.also { n -> require(n in 1..11) { "节次须为 1–11" } }
            ?: error("sections 须为节次数组") }.distinct()
    }.orEmpty()
    val minimum = value("min_free_sections")?.let {
        (it as? JsonPrimitive)?.intOrNull?.also { n -> require(n in 1..11) { "min_free_sections 须为 1–11" } }
            ?: error("min_free_sections 须为整数")
    } ?: 1
    val fields = display?.get("fields") as? JsonArray
    args["section"]?.let { raw -> require(raw.jsonPrimitive.intOrNull in 1..11) { "section 须为 1–11" } }
    val room = args.argStr("room")?.trim()?.takeIf { it.isNotEmpty() }
    val until = args.argStr("until")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
        val match = requireNotNull(Regex("""(\d{1,2})[:：](\d{2})""").matchEntire(raw)) { "until 须为 HH:mm" }
        val (hour, minute) = match.destructured
        require(hour.toInt() in 0..23 && minute.toInt() in 0..59) { "until 须为 HH:mm" }
        hour.toInt() * 60 + minute.toInt()
    }
    val needsSlots = room != null || until != null || sections.isNotEmpty() || args["section"] != null || value("min_free_sections") != null || fields?.any { it.jsonPrimitive.content == "slots" } == true
    val needsLive = display?.get("statuses") != null || fields?.any { it.jsonPrimitive.content == "status" } == true
    val view = value("view")?.jsonPrimitive?.content ?: "auto"
    require(view in setOf("auto", "slots", "status", "both")) { "view 可选 auto/slots/status/both" }
    require(view != "status" || !needsSlots) { "节次条件请使用 view=slots/both" }
    return AgentRoomRequest(if (view == "auto" && needsSlots) { if (needsLive) "both" else "slots" } else view, sections, minimum, room, until)
}
