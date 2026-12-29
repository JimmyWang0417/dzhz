package com.xjtu.toolbox.agent

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/** 调用方负责取消控制、字节上限与回调调度。 */
class AgentStreamReader(
    private val readLine: suspend () -> String?,
    private val onDelta: suspend (String) -> Unit,
    private val onReasoningDelta: suspend (String) -> Unit,
) {
    class Interrupted : Exception(SharedDataStrings.current.agentStreamInterrupted)
    class ProviderFailure(message: String) : RuntimeException(message)

    suspend fun read(format: String): AgentStreamResult = when (format) {
        AgentConfig.API_ANTHROPIC -> readAnthropic()
        AgentConfig.API_RESPONSES -> readResponses()
        AgentConfig.API_CHAT -> readChat()
        else -> error(SharedDataStrings.current.agentUnknownApiFormat)
    }

    /** 流式累积一个 tool_call（OpenAI 把 id/name/arguments 分片下发，按 index 聚合）。 */
    private class ToolCallAcc(var id: String = "", var name: String = "") {
        val args = StringBuilder()
        val arguments: String get() = args.toString()
    }

    private class ResponsesState {
        val contentSb = StringBuilder()
        val reasoningSb = StringBuilder()
        val calls = mutableMapOf<Int, ToolCallAcc>()
        val indexOfItem = mutableMapOf<String, Int>()
        var lastSummaryPart: String? = null
        var finishReason = "stop"
        var completed = false
        var totalTokens: Long? = null

        fun indexOf(ev: JsonObject): Int? = ev.intField("output_index") ?: indexOfItem[ev.stringField("item_id")]

        fun toResult() = AgentStreamResult(
            contentSb.toString(),
            reasoningSb.toString(),
            calls.entries.sortedBy { it.key }.map { it.value }.filter { it.name.isNotBlank() }
                .map { AgentToolCall(it.id, it.name, it.arguments.ifBlank { "{}" }) },
            finishReason,
            totalTokens,
        )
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
                null // 按原有行为忽略格式异常的服务端事件。
            } ?: continue
            if (frame.done) { completed = true; break }
            frame.error?.let { throw ProviderFailure(SharedDataStrings.current.agentLlmRequestFailed(it)) }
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
            appendChatToolCalls(toolMap, frame.toolCalls)
        }
        if (!completed) throw Interrupted()
        return AgentStreamResult(
            contentSb.toString(),
            reasoningSb.toString(),
            toolMap.entries.sortedBy { it.key }.map { it.value }.filter { it.name.isNotBlank() }
                .map { AgentToolCall(it.id, it.name, it.arguments) },
            finishReason,
            totalTokens,
        )
    }

    private fun appendChatToolCalls(toolMap: MutableMap<Int, ToolCallAcc>, toolCalls: JsonArray?) {
        toolCalls?.forEach { el ->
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

    /** Responses API 的流式事件（#427）；未收到结束事件即断开时抛 [Interrupted]。 */
    private suspend fun readResponses(): AgentStreamResult {
        val state = ResponsesState()
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = readLine() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.substring(5).trim()
            if (data == "[DONE]") break
            val ev = runCatching { AppJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
            if (handleResponseEvent(state, ev)) break
        }
        if (!state.completed) throw Interrupted()
        return state.toResult()
    }

    private suspend fun handleResponseEvent(state: ResponsesState, ev: JsonObject): Boolean {
        val type = ev.stringField("type")
        return when (type) {
            "response.output_text.delta" -> { appendResponseText(state, ev); false }
            "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> {
                appendResponseReasoning(state, ev); false
            }
            "response.output_item.added", "response.output_item.done" -> {
                handleResponseOutputItem(state, ev, type == "response.output_item.done"); false
            }
            "response.function_call_arguments.delta" -> {
                state.indexOf(ev)?.let { state.calls.getOrPut(it) { ToolCallAcc() }.args.append(ev.stringField("delta")) }
                false
            }
            "response.function_call_arguments.done" -> {
                replaceResponseArgs(state, ev); false
            }
            "response.completed", "response.incomplete" -> {
                completeResponse(state, ev, type == "response.incomplete"); true
            }
            "response.failed", "error" -> throw responseFailure(ev)
            else -> false
        }
    }

    private suspend fun appendResponseText(state: ResponsesState, ev: JsonObject) {
        val frag = ev.stringField("delta")
        if (frag.isEmpty()) return
        state.contentSb.append(frag)
        onDelta(frag)
    }

    private suspend fun appendResponseReasoning(state: ResponsesState, ev: JsonObject) {
        val frag = ev.stringField("delta")
        if (frag.isEmpty()) return
        val part = ev.stringField("item_id") + ":" + (ev.intField("summary_index") ?: ev.intField("content_index") ?: 0)
        val separated = state.lastSummaryPart != null && part != state.lastSummaryPart && state.reasoningSb.isNotEmpty()
        val text = if (separated) "\n\n$frag" else frag
        state.lastSummaryPart = part
        state.reasoningSb.append(text)
        onReasoningDelta(text)
    }

    private fun handleResponseOutputItem(state: ResponsesState, ev: JsonObject, done: Boolean) {
        val item = ev.obj("item") ?: return
        if (item.stringField("type") != "function_call") return
        val idx = ev.intField("output_index") ?: state.calls.size
        val acc = state.calls.getOrPut(idx) { ToolCallAcc() }
        item.stringField("call_id").takeIf { it.isNotBlank() }?.let { acc.id = it }
        item.stringField("name").takeIf { it.isNotBlank() }?.let { acc.name = it }
        item.stringField("id").takeIf { it.isNotBlank() }?.let { state.indexOfItem[it] = idx }
        if (done) {
            item.stringField("arguments").takeIf { it.isNotEmpty() }?.let {
                acc.args.clear()
                acc.args.append(it)
            }
        }
    }

    private fun replaceResponseArgs(state: ResponsesState, ev: JsonObject) {
        val idx = state.indexOf(ev) ?: return
        val args = ev.stringField("arguments")
        if (args.isNotEmpty()) state.calls.getOrPut(idx) { ToolCallAcc() }.args.apply { clear(); append(args) }
    }

    private fun completeResponse(state: ResponsesState, ev: JsonObject, incomplete: Boolean) {
        val response = ev.obj("response")
        (response?.obj("usage")?.get("total_tokens") as? JsonPrimitive)?.longOrNull?.let { state.totalTokens = it }
        state.finishReason = when {
            incomplete && response?.obj("incomplete_details")?.stringField("reason") == "content_filter" -> "content_filter"
            incomplete -> "length"
            state.calls.values.any { it.name.isNotBlank() } -> "tool_calls"
            else -> "stop"
        }
        state.completed = true
    }

    private fun responseFailure(ev: JsonObject): ProviderFailure {
        val msg = ev.obj("response")?.obj("error")?.stringField("message")?.takeIf { it.isNotBlank() }
            ?: ev.stringField("message").takeIf { it.isNotBlank() }
            ?: ev.obj("error")?.stringField("message")?.takeIf { it.isNotBlank() }
            ?: SharedDataStrings.current.commonUnknownError
        return ProviderFailure(SharedDataStrings.current.agentLlmRequestFailed(msg))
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

private fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
