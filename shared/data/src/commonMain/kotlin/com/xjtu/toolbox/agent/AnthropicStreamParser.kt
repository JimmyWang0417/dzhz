package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Anthropic Messages 流式事件的聚合（#790），逐行喂 `data:` 行，按 index 重建每个内容块，
 * 结果的 [AgentStreamResult.nativeContent] 下一轮逐字回传。
 * - `content_block_start`：块的初始形状；服务端工具结果（`*_tool_result`）在这里就是完整的；
 * - `content_block_delta`：`text_delta` / `citations_delta` / `thinking_delta` / `signature_delta` / `input_json_delta`；
 * - `message_delta`：`stop_reason` 与累计 usage；`message_stop` 结束；`error` 直接抛。
 * 结束原因换算成 Chat 的叫法：max_tokens→length、tool_use→tool_calls、refusal→content_filter，
 * `pause_turn`（服务端工具还没跑完）原样交给循环续一轮。
 */
class AnthropicStreamParser {

    /** 一行事件带来的增量：正文、思维链（给界面边收边显示）。 */
    class Delta(val text: String = "", val reasoning: String = "")

    private class Block(val obj: JsonObject) {
        val text = StringBuilder()
        val signature = StringBuilder()
        val json = StringBuilder()
        val citations = mutableListOf<JsonElement>()
    }

    private val blocks = sortedMapOf<Int, Block>()
    private val content = StringBuilder()
    private val reasoning = StringBuilder()
    private val usage = mutableMapOf<String, Long>()
    private var stopReason = "end_turn"

    var completed = false
        private set

    fun feed(line: String): Delta? {
        if (!line.startsWith("data:")) return null
        val ev = runCatching { AppJson.parseToJsonElement(line.substring(5).trim()).jsonObject }.getOrNull() ?: return null
        val index = (ev["index"] as? JsonPrimitive)?.intOrNull
        when (ev.str("type")) {
            "message_start" -> absorbUsage(ev.objOf("message")?.objOf("usage"))
            "content_block_start" -> ev.objOf("content_block")?.let { if (index != null) blocks[index] = Block(it) }
            "content_block_delta" -> return delta(index?.let { blocks[it] }, ev.objOf("delta"))
            "message_delta" -> {
                ev.objOf("delta")?.str("stop_reason")?.takeIf { it.isNotBlank() }?.let { stopReason = it }
                absorbUsage(ev.objOf("usage"))
            }
            "message_stop" -> completed = true
            "error" -> throw RuntimeException("LLM 请求失败：${ev.objOf("error")?.str("message")?.ifBlank { null } ?: "未知错误"}")
        }
        return null
    }

    private fun delta(b: Block?, delta: JsonObject?): Delta? {
        if (b == null || delta == null) return null
        when (delta.str("type")) {
            "text_delta" -> {
                val frag = delta.str("text")
                b.text.append(frag)
                content.append(frag)
                return Delta(text = frag)
            }
            "thinking_delta" -> {
                val frag = delta.str("thinking")
                b.text.append(frag)
                reasoning.append(frag)
                return Delta(reasoning = frag)
            }
            "citations_delta" -> delta["citation"]?.let { b.citations += it }
            "signature_delta" -> b.signature.append(delta.str("signature"))
            "input_json_delta" -> b.json.append(delta.str("partial_json"))
        }
        return null
    }

    private fun absorbUsage(u: JsonObject?) {
        u ?: return
        for (key in listOf("input_tokens", "output_tokens", "cache_read_input_tokens", "cache_creation_input_tokens")) {
            (u[key] as? JsonPrimitive)?.longOrNull?.let { usage[key] = it }
        }
    }

    /**
     * 拼回完整的块。工具参数解析不了（多半是 max_tokens 把它截断了）时，回传的块里写空对象（协议要求是对象），
     * 交给工具层的参数仍是原文，工具层按不合法 JSON 报错，不会拿默认参数去执行。
     */
    fun result(): AgentStreamResult {
        val calls = mutableListOf<AgentToolCall>()
        val native = blocks.values.map { b ->
            val o = b.obj
            when (o.str("type")) {
                "text" -> JsonObject(o + ("text" to JsonPrimitive(o.str("text") + b.text)) +
                    if (b.citations.isEmpty()) emptyMap() else mapOf("citations" to JsonArray((o["citations"] as? JsonArray).orEmpty() + b.citations)))
                "thinking" -> JsonObject(o + ("thinking" to JsonPrimitive(o.str("thinking") + b.text)) +
                    ("signature" to JsonPrimitive(o.str("signature") + b.signature)))
                "tool_use", "server_tool_use" -> {
                    val raw = b.json.toString()
                    val parsed = if (raw.isEmpty()) o["input"] ?: JsonObject(emptyMap())
                    else runCatching { AppJson.parseToJsonElement(raw) }.getOrNull()
                    if (o.str("type") == "tool_use") calls += AgentToolCall(o.str("id"), o.str("name"), parsed?.toString() ?: raw)
                    JsonObject(o + ("input" to (parsed ?: JsonObject(emptyMap()))))
                }
                else -> o
            }
        }
        return AgentStreamResult(
            content.toString(),
            reasoning.toString(),
            calls,
            when (stopReason) {
                "max_tokens", "model_context_window_exceeded" -> "length"
                "tool_use" -> "tool_calls"
                "refusal" -> "content_filter"
                "pause_turn" -> "pause_turn"
                else -> "stop"
            },
            usage.values.sum().takeIf { usage.isNotEmpty() },
            nativeContent = JsonArray(native),
        )
    }

    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun JsonObject.objOf(key: String): JsonObject? = this[key] as? JsonObject
}
