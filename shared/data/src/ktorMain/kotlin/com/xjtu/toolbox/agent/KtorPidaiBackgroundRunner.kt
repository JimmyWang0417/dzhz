// l10n-ignore-file — 与小岱后台任务共用的中文提示词和 JSON 输出协议。
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal const val PIDAI_BACKGROUND_SYSTEM_PROMPT =
    "你是小岱，正在后台执行用户设定的定时任务。后台没有登录学校系统，不能查询课表、成绩或余额，" +
        "只能使用提供给你的只读公开查询工具。" +
        "若没有值得提醒的内容，请只输出 {\"title\":\"\",\"body\":\"\"}。" +
        "否则只输出 JSON：{\"title\":\"不超过 16 字\",\"body\":\"不超过 150 字，纯文本不含 Markdown\"}。"

private const val MAX_TOOL_RESULT_CHARS = 12_000

/**
 * Pure-KMP Ktor background task runner shared by non-Android hosts:
 * runs a single scheduled public task with up to [maxRounds] rounds of read-only tool calls
 * across `API_CHAT`, `API_RESPONSES`, and `API_ANTHROPIC`, then parses the final JSON brief.
 */
internal object KtorPidaiBackgroundRunner {

    fun parsePidaiBrief(raw: String): Pair<String, String>? {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val json = if (start >= 0 && end > start) {
            runCatching { AppJson.parseToJsonElement(cleaned.substring(start, end + 1)).jsonObject }.getOrNull()
        } else null
        val title = InboxRules.markdownToPlain(json?.get("title")?.safeStringOrNull().orEmpty()).trim()
        val body = InboxRules.markdownToPlain(json?.get("body")?.safeStringOrNull().orEmpty()).trim()
        if (title.isEmpty() || body.isEmpty()) return null
        return title to body
    }

    suspend fun runPublicTask(
        wire: KtorAgentWire,
        config: AgentConfig,
        today: String,
        prompt: String,
        tools: AgentTools,
        current: () -> Boolean,
        maxRounds: Int = 4,
    ): Pair<String, String>? {
        val toolDefs = runCatching { AppJson.parseToJsonElement(tools.toolDefinitions).jsonArray }.getOrNull()
            ?.filterIsInstance<JsonObject>().orEmpty()
        val allowedNames = toolDefs.mapNotNullTo(mutableSetOf()) { AgentToolDeck.nameOf(it) }
        val toolArray = JsonArray(toolDefs)
        val contextNote = if (toolDefs.isNotEmpty()) {
            "（可使用只读公开查询工具获取最新公开信息，最后按要求只输出 JSON。）"
        } else {
            "（当前未启用联网搜索，仅做纯离线提醒。）"
        }
        val history = mutableListOf<JsonElement>(
            buildJsonObject { put("role", "system"); put("content", PIDAI_BACKGROUND_SYSTEM_PROMPT) },
            buildJsonObject { put("role", "user"); put("content", "今天：$today\n任务：$prompt\n$contextNote") },
        )
        val format = config.copy(thinkingEnabled = false)
        val rounds = maxRounds.coerceAtLeast(1)

        return try {
            for (round in 0 until rounds) {
                currentCoroutineContext().ensureActive()
                if (!current()) return null
                val allowTools = toolDefs.isNotEmpty() && round < rounds - 1
                val reqBody = buildRequest(format, history, toolDefs, toolArray, allowTools)
                val reply = wire.stream(format, reqBody, {}, {})
                if (!current()) return null
                if (allowTools && reply.toolCalls.isNotEmpty()) {
                    history += buildJsonObject {
                        put("role", "assistant")
                        if (reply.content.isNotBlank()) put("content", reply.content)
                        put("tool_calls", buildJsonArray {
                            reply.toolCalls.forEach { call ->
                                add(buildJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.arguments)
                                    })
                                })
                            }
                        })
                        val nativeContent = reply.nativeContent
                        if (format.effectiveApiFormat == AgentConfig.API_ANTHROPIC && nativeContent != null) {
                            put(AgentAnthropicFormat.NATIVE_KEY, nativeContent)
                        }
                    }
                    for (call in reply.toolCalls) {
                        currentCoroutineContext().ensureActive()
                        if (!current()) return null
                        val output = if (call.name in allowedNames) {
                            try {
                                tools.execute(call.name, call.arguments)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                "error: tool_failed"
                            }
                        } else {
                            ToolReply.notFound("tool", call.name)
                        }
                        history += buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", call.id)
                            put("content", output.take(MAX_TOOL_RESULT_CHARS))
                        }
                    }
                    continue
                }
                return reply.content.takeIf { it.isNotBlank() }?.let(::parsePidaiBrief)
            }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun buildRequest(
        format: AgentConfig,
        messages: List<JsonElement>,
        toolDefs: List<JsonObject>,
        toolArray: JsonArray,
        allowTools: Boolean,
    ): JsonObject = when (format.effectiveApiFormat) {
        AgentConfig.API_RESPONSES -> AgentResponsesFormat.request(format, messages, if (allowTools) toolArray else null)
        AgentConfig.API_ANTHROPIC -> AgentAnthropicFormat.request(
            format, messages, if (allowTools) toolDefs else emptyList(), emptyList(),
            serverSearch = false, allowTools = allowTools,
        )
        else -> buildJsonObject {
            put("model", format.effectiveModel)
            put("stream", true)
            put("messages", JsonArray(messages))
            if (allowTools) {
                put("tools", toolArray)
                put("tool_choice", "auto")
            }
        }
    }
}
