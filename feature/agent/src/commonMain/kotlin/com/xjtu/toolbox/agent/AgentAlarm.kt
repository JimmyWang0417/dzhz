package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonObject

/** `set_alarm` 的判据：参数合不合法、该重复哪几天。 */
sealed interface AgentAlarmPlan {

    /** 参数不合法：把这句话原样回给模型。 */
    data class Invalid(val reply: String) : AgentAlarmPlan

    /** 可以开闹钟。 */
    data class Ok(val hour: Int, val minute: Int, val repeatOnIsoDays: List<Int>) : AgentAlarmPlan
}

fun agentAlarmPlan(hour: Int?, minute: Int?, days: String?): AgentAlarmPlan {
    val h = hour ?: return AgentAlarmPlan.Invalid(ToolReply.missing("hour"))
    val m = minute ?: 0
    if (h !in 0..23) return AgentAlarmPlan.Invalid(ToolReply.outOfRange("hour", "0-23"))
    if (m !in 0..59) return AgentAlarmPlan.Invalid(ToolReply.outOfRange("minute", "0-59"))
    val repeatOnIsoDays = days.orEmpty()
        .split(",", "，", " ")
        .mapNotNull { day ->
            when (day.trim().uppercase()) {
                "MON", "MONDAY", "周一", "星期一" -> 1
                "TUE", "TUESDAY", "周二", "星期二" -> 2
                "WED", "WEDNESDAY", "周三", "星期三" -> 3
                "THU", "THURSDAY", "周四", "星期四" -> 4
                "FRI", "FRIDAY", "周五", "星期五" -> 5
                "SAT", "SATURDAY", "周六", "星期六" -> 6
                "SUN", "SUNDAY", "周日", "星期日" -> 7
                else -> null
            }
        }
    return AgentAlarmPlan.Ok(h, m, repeatOnIsoDays.distinct())
}

// The model-facing schema requires both fields. Do not round fractional input or turn
// a malformed minute into the optional default used by other agentAlarmPlan callers.
private fun JsonObject.alarmPlan(): AgentAlarmPlan {
    val hour = argStr("hour")?.toIntOrNull() ?: return AgentAlarmPlan.Invalid(ToolReply.missing("hour"))
    val minute = argStr("minute")?.toIntOrNull() ?: return AgentAlarmPlan.Invalid(ToolReply.missing("minute"))
    return agentAlarmPlan(hour, minute, argStr("days"))
}

/** Shared `set_alarm` tool adapter delegating system alarm creation to the host. */
fun alarmAgentTools(
    current: () -> Boolean,
    setAlarm: suspend (hour: Int?, minute: Int?, message: String?, days: String?) -> String,
): AgentTools = object : AgentTools {
    override val toolDefinitions: String = kotlinx.serialization.json.JsonArray(
        listOf(
            agentTool(
                "set_alarm",
                "添加系统提醒闹钟（时间按北京时间 24 小时制）。",
                agentParams(
                    "hour" to agentIntProp("小时，0-23"),
                    "minute" to agentIntProp("分钟，0-59"),
                    "message" to agentStrProp("闹钟备注"),
                    "days" to agentStrProp("重复星期，MON,TUE,WED,THU,FRI,SAT,SUN 逗号分隔；缺省仅一次"),
                    required = listOf("hour", "minute"),
                ),
            ),
        ),
    ).toString()

    override fun rateLimitKeyOf(toolName: String): String? = null

    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName != "set_alarm" || !current()) return null
        val args = runCatching {
            com.xjtu.toolbox.util.AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: return null
        val plan = args.alarmPlan() as? AgentAlarmPlan.Ok ?: return null
        val msg = args.argStr("message")?.trim().orEmpty().ifBlank { "闹钟提醒" }
        val days = plan.repeatOnIsoDays.joinToString(",") { "周" + "一二三四五六日"[it - 1] }.ifBlank { "一次" }
        return ToolApproval(
            "允许小岱设置系统闹钟？",
            "${plan.hour}:${plan.minute.toString().padStart(2, '0')}（$days）：$msg",
            ToolApproval.Kind.LOCAL,
        )
    }

    override suspend fun execute(name: String, argsJson: String): String {
        if (!current()) throw com.xjtu.toolbox.auth.StaleSessionOperation()
        if (name != "set_alarm") return ToolReply.notFound("tool", name)
        val args = runCatching {
            com.xjtu.toolbox.util.AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }) as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: return ToolReply.badFormat("args", "json_object")
        val reply = when (val plan = args.alarmPlan()) {
            is AgentAlarmPlan.Invalid -> return plan.reply
            is AgentAlarmPlan.Ok -> setAlarm(plan.hour, plan.minute, args.argStr("message"), args.argStr("days"))
        }
        if (!current()) throw com.xjtu.toolbox.auth.StaleSessionOperation()
        return reply
    }
}
