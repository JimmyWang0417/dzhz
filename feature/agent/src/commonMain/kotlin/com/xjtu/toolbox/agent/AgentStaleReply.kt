package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.serialization.json.*

/** 结果里的时刻（北京时间 `yyyy-MM-dd HH:mm`）。写时刻不写「X 前」：相对时间留在对话历史里会过期。 */
fun agentAsOf(epochMs: Long): String {
    val t = campusDateTimeOf(epochMs)
    return "${t.date} ${formatTwoDigits(t.hour)}:${formatTwoDigits(t.minute)}"
}

/** 每个工具每个账号只留最近一份回复；[scope] 是这次的查询条件，条件不同的不能拿来顶替。 */
internal fun ScheduleCacheStore.saveAgentReply(key: String, scope: String, text: String) =
    writeJson(key, buildJsonObject {
        put("scope", scope)
        put("text", text)
    }.toString())

internal fun ScheduleCacheStore.previousAgentReply(key: String, scope: String, tool: String, error: Exception?): String =
    previousAgentReply(key, scope, agentFailure(tool, error))

/** 查不到时退回同一条件上次的回复，写明是什么时候的；没有就返回 [liveError]（这次没查到的原因）。 */
internal fun ScheduleCacheStore.previousAgentReply(key: String, scope: String, liveError: String): String {
    val saved = readJsonStale(key)?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    val text = saved?.takeIf { it.argStr("scope") == scope }?.argStr("text") ?: return ToolReply.noCache(liveError)
    val asOf = ageMsOfJson(key)?.let { agentAsOf(kotlin.time.Clock.System.now().toEpochMilliseconds() - it) } ?: "unknown"
    return ToolReply.stale(asOf, text)
}
