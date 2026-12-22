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

/** 实时获取失败时的兜底：若有缓存则返回带采集时刻的缓存内容，否则返回实时错误文案。 */
fun agentStaleFallback(cache: ScheduleCacheStore, cacheKey: String, liveError: String): String =
    scopedStaleFallback(cache, cacheKey, liveError) { it }

/** One bounded snapshot per tool and account. Never widen an offline query using a previous filter. */
internal fun ScheduleCacheStore.saveAgentReply(key: String, scope: String, text: String) =
    writeJson(key, buildJsonObject {
        put("scope", scope)
        put("text", text)
    }.toString())

internal fun ScheduleCacheStore.previousAgentReply(key: String, scope: String, tool: String): String =
    scopedStaleFallback(this, key, ToolReply.failed(tool, null)) { raw ->
        val snapshot = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (snapshot?.argStr("scope") == scope) snapshot.argStr("text") else null
    }

private fun scopedStaleFallback(
    cache: ScheduleCacheStore, cacheKey: String, liveError: String, decode: (String) -> String?,
): String {
    val cached = cache.readJsonStale(cacheKey)?.let(decode) ?: return ToolReply.noCache(liveError)
    val asOf = cache.ageMsOfJson(cacheKey)?.let { agentAsOf(kotlin.time.Clock.System.now().toEpochMilliseconds() - it) } ?: "unknown"
    return ToolReply.stale(asOf, cached)
}
