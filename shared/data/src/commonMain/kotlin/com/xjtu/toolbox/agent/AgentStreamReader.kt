package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/** The caller owns cancellation, byte limits and callback dispatch. */
class AgentStreamReader(
    private val readLine: suspend () -> String?,
    private val onDelta: suspend (String) -> Unit,
    private val onReasoningDelta: suspend (String) -> Unit,
) {
    class Interrupted : Exception("连接中断，回复尚未完成，请重试")
    class ProviderFailure(message: String) : RuntimeException(message)

    suspend fun read(format: String): AgentStreamResult = when (format) {
        AgentConfig.API_ANTHROPIC -> readAnthropic()
        AgentConfig.API_RESPONSES -> readResponses()
        AgentConfig.API_CHAT -> readChat()
        else -> error("未知的模型接口格式")
    }

    /** 流式累积一个 tool_call（OpenAI 把 id/name/arguments 分片下发，按 index 聚合）。 */
    private class ToolCallAcc(var id: String = "", var name: String = "") {
        val args = StringBuilder()
        val arguments: String get() = args.toString()
    }

    private suspend fun readChat(): AgentStreamResult {
        val contentSb = StringBuilder()
        val reasoningSb = StringBuilder()
        val toolMap = mutableMapOf<Int, ToolCallAcc>()
        var finishReason = "stop"
        var completed = false
        var totalTokens: Long? = null

        while (true) {
            currentCoroutineContext().ensureActive()
            val line = readLine() ?: break
            val frame = try {
                ChatCompletionFrame.parse(line)
            } catch (_: IllegalArgumentException) {
                null // Ignore malformed provider events as before.
            } ?: continue
            if (frame.done) { completed = true; break }
            frame.error?.let { throw ProviderFailure("LLM 请求失败：$it") }
            frame.totalTokens?.let { totalTokens = it }
            frame.finishReason?.let { finishReason = it; completed = true }
            frame.reasoning?.let {
                reasoningSb.append(it)
                onReasoningDelta(it)
            }
            frame.content?.let {
                contentSb.append(it)
                onDelta(it)
            }
            frame.toolCalls?.forEach { el ->
                val o = el.jsonObject
                val idx = o.get("index")?.takeIf { !it.isNull }?.intValue ?: 0
                val acc = toolMap.getOrPut(idx) { ToolCallAcc() }
                o.get("id")?.takeIf { !it.isNull }?.stringValue?.let { acc.id = it }
                o.obj("function")?.let { f ->
                    f.get("name")?.takeIf { !it.isNull }?.stringValue?.let { acc.name = it }
                    f.get("arguments")?.takeIf { !it.isNull }?.stringValue?.let { acc.args.append(it) }
                }
            }
        }
        if (!completed) throw Interrupted()
        return AgentStreamResult(
            contentSb.toString(),
            reasoningSb.toString(),
            toolMap.entries.sortedBy { it.key }.map { it.value }.filter { it.name.isNotBlank() }
                .map { AgentToolCall(it.id, it.name, it.arguments) },
            finishReason,
            totalTokens
        )
    }

    /**
     * Responses API 的流式事件（#427）。每行 `data:` 是一个带 `type` 的事件：
     * - `response.output_text.delta`：正文增量；
     * - `response.reasoning_summary_text.delta`：推理摘要增量（兼容端点的 `response.reasoning_text.delta` 也认），
     *   换了一段摘要时补一个空行；
     * - `response.output_item.added` / `.done`：`function_call` 条目的 call_id、name（done 里带完整 arguments）；
     * - `response.function_call_arguments.delta` / `.done`：参数分片，按 output_index 聚合；
     * - `response.completed` / `response.incomplete`：结束，带 usage 与终止原因；
     * - `response.failed` / `error`：直接抛。
     * 没等到结束事件就断了，和 Chat 路径一样抛 Interrupted，由传输层决定要不要重连。
     */
    private suspend fun readResponses(): AgentStreamResult {
        val contentSb = StringBuilder()
        val reasoningSb = StringBuilder()
        val calls = mutableMapOf<Int, ToolCallAcc>()
        val indexOfItem = mutableMapOf<String, Int>()
        var lastSummaryPart: String? = null
        var finishReason = "stop"
        var completed = false
        var totalTokens: Long? = null

        fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
        fun indexOf(ev: JsonObject): Int? = ev.int("output_index") ?: indexOfItem[ev.stringField("item_id")]

        while (true) {
            currentCoroutineContext().ensureActive()
            val line = readLine() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.substring(5).trim()
            if (data == "[DONE]") break
            val ev = runCatching { AppJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
            when (val type = ev.stringField("type")) {
                "response.output_text.delta" -> {
                    val frag = ev.stringField("delta")
                    if (frag.isNotEmpty()) {
                        contentSb.append(frag)
                        onDelta(frag)
                    }
                }
                "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> {
                    val frag = ev.stringField("delta")
                    if (frag.isNotEmpty()) {
                        val part = ev.stringField("item_id") + ":" + (ev.int("summary_index") ?: ev.int("content_index") ?: 0)
                        val text = if (lastSummaryPart != null && part != lastSummaryPart && reasoningSb.isNotEmpty()) "\n\n$frag" else frag
                        lastSummaryPart = part
                        reasoningSb.append(text)
                        onReasoningDelta(text)
                    }
                }
                "response.output_item.added", "response.output_item.done" -> {
                    val item = ev.obj("item")
                    if (item != null && item.stringField("type") == "function_call") {
                        val idx = ev.int("output_index") ?: calls.size
                        val acc = calls.getOrPut(idx) { ToolCallAcc() }
                        item.stringField("call_id").takeIf { it.isNotBlank() }?.let { acc.id = it }
                        item.stringField("name").takeIf { it.isNotBlank() }?.let { acc.name = it }
                        item.stringField("id").takeIf { it.isNotBlank() }?.let { indexOfItem[it] = idx }
                        if (type == "response.output_item.done") {
                            item.stringField("arguments").takeIf { it.isNotEmpty() }?.let { acc.args.clear(); acc.args.append(it) }
                        }
                    }
                }
                "response.function_call_arguments.delta" -> {
                    indexOf(ev)?.let { calls.getOrPut(it) { ToolCallAcc() }.args.append(ev.stringField("delta")) }
                }
                "response.function_call_arguments.done" -> {
                    val idx = indexOf(ev)
                    val args = ev.stringField("arguments")
                    if (idx != null && args.isNotEmpty()) calls.getOrPut(idx) { ToolCallAcc() }.args.apply { clear(); append(args) }
                }
                "response.completed", "response.incomplete" -> {
                    val r = ev.obj("response")
                    (r?.obj("usage")?.get("total_tokens") as? JsonPrimitive)?.longOrNull?.let { totalTokens = it }
                    finishReason = when {
                        type == "response.incomplete" -> when (r?.obj("incomplete_details")?.stringField("reason")) {
                            "content_filter" -> "content_filter"
                            else -> "length"
                        }
                        calls.values.any { it.name.isNotBlank() } -> "tool_calls"
                        else -> "stop"
                    }
                    completed = true
                    break
                }
                "response.failed", "error" -> {
                    val msg = ev.obj("response")?.obj("error")?.stringField("message")?.takeIf { it.isNotBlank() }
                        ?: ev.stringField("message").takeIf { it.isNotBlank() }
                        ?: ev.obj("error")?.stringField("message")?.takeIf { it.isNotBlank() }
                        ?: "未知错误"
                    throw ProviderFailure("LLM 请求失败：$msg")
                }
            }
        }
        if (!completed) throw Interrupted()
        return AgentStreamResult(
            contentSb.toString(),
            reasoningSb.toString(),
            calls.entries.sortedBy { it.key }.map { it.value }.filter { it.name.isNotBlank() }
                .map { AgentToolCall(it.id, it.name, it.arguments.ifBlank { "{}" }) },
            finishReason,
            totalTokens,
        )
    }

    /** Anthropic Messages 的流式事件（#790），聚合见 [AnthropicStreamParser]。 */
    private suspend fun readAnthropic(): AgentStreamResult {
        val parser = AnthropicStreamParser()
        while (!parser.completed) {
            currentCoroutineContext().ensureActive()
            val line = readLine() ?: break
            val delta = parser.feed(line) ?: continue
            if (delta.text.isNotEmpty()) onDelta(delta.text)
            if (delta.reasoning.isNotEmpty()) onReasoningDelta(delta.reasoning)
        }
        if (!parser.completed) throw Interrupted()
        return parser.result()
    }

}
