package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.*

/** One Chat Completions SSE data line. Tool execution and retry policy belong to the caller. */
class ChatCompletionFrame private constructor(
    val done: Boolean = false,
    val error: String? = null,
    val totalTokens: Long? = null,
    val finishReason: String? = null,
    val content: String? = null,
    val reasoning: String? = null,
    val toolCalls: JsonArray? = null,
) {
    companion object {
        private fun JsonObject.text(key: String) =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }

        fun parse(line: String): ChatCompletionFrame? {
            if (!line.startsWith("data:")) return null
            val data = line.substring(5).trim()
            if (data == "[DONE]") return ChatCompletionFrame(done = true)
            if (data.isEmpty()) return null
            val event = AppJson.parseToJsonElement(data).jsonObject
            val error = event["error"]
            if (error != null && error != JsonNull) {
                val obj = error as? JsonObject
                val message = (error as? JsonPrimitive)?.content ?: obj?.text("message")
                val code = (obj?.get("code") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                val detail = message.orEmpty() + (code?.let { "（$it）" } ?: "")
                return ChatCompletionFrame(error = detail.ifBlank { "未知错误" })
            }
            // Usage may arrive separately with an empty choices array after finish_reason.
            val usage = event["usage"] as? JsonObject
            val choice = (event["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            val delta = choice?.get("delta") as? JsonObject
            return ChatCompletionFrame(
                totalTokens = (usage?.get("total_tokens") as? JsonPrimitive)?.longOrNull,
                finishReason = choice?.text("finish_reason"),
                content = delta?.text("content"),
                reasoning = delta?.text("reasoning_content") ?: delta?.text("reasoning"),
                toolCalls = delta?.get("tool_calls") as? JsonArray,
            )
        }
    }
}
