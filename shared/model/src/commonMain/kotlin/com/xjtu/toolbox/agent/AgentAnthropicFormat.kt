package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * DeepSeek 官方 Anthropic 兼容线（`/anthropic/v1/messages`）的请求体换算（#790）。
 *
 * 历史仍按 Chat Completions 结构存，只在发请求时换算：
 * - assistant 带 [NATIVE_KEY] 的（本线上一轮的原始内容块：思考、服务端搜索结果含加密字段）逐字回传；
 *   别的线产生的 assistant 由正文和 tool_calls 拼成 text / tool_use 块，思维链不回传（本线允许缺块）。
 * - tool 结果并成 user 消息里的 tool_result 块；相邻同角色消息合并，保证 user / assistant 交替。
 * - 延迟工具带 `defer_loading`，经 [AgentToolDeck.SEARCH] 检索命中后，在那条 tool_result 之后放一条
 *   `tool_addition` system 消息按名字放出，工具表本身不动。
 * - 联网搜索换成服务端 `web_search_20260209`：在对话里触发的搜索不按次计费，只计 token。
 *
 * 能力依据 Prism 的实测（2026-12-02）：`web_fetch_*`、`web_search_20260318` 会 422；
 * `deepseek_web_search` / `deepseek_read_url` 不能和 `defer_loading` 同用，所以只用 `web_search_20260209`。
 */
object AgentAnthropicFormat {

    /** assistant 消息里存本线原始内容块的字段；其他线发请求前去掉。 */
    const val NATIVE_KEY = "anthropic_content"
    /** 存档时原始块换成的记号：这一轮在服务端搜过网页，值是搜到的地址。只在本机用，发请求前去掉。 */
    const val SEARCHED_KEY = "server_searched_urls"
    const val SERVER_SEARCH = "web_search_20260209"
    const val TOOL_ADDITION_BETA = "mid-conversation-tool-changes-2026-07-01"

    /** Signed provider blocks are live-only. Rebuild archived turns from masked text and tool calls. */
    fun withoutNativeHistory(history: List<JsonElement>): JsonArray = JsonArray(history.map { entry ->
        if (entry !is JsonObject || NATIVE_KEY !in entry) return@map entry
        JsonObject(buildMap {
            putAll(entry - NATIVE_KEY)
            searchedUrls(entry)?.let { put(SEARCHED_KEY, JsonArray(it.map(::JsonPrimitive))) }
        })
    })

    /** 这条 assistant 消息在服务端搜到的地址；没搜过是 null。对话中看原始块，存档里看 [SEARCHED_KEY]。 */
    fun searchedUrls(message: JsonObject): List<String>? {
        (message[SEARCHED_KEY] as? JsonArray)?.let { saved -> return saved.mapNotNull { (it as? JsonPrimitive)?.content } }
        val results = (message[NATIVE_KEY] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { it.stringField("type").endsWith("_tool_result") }
        if (results.isEmpty()) return null
        return results.flatMap { (it["content"] as? JsonArray).orEmpty() }.filterIsInstance<JsonObject>()
            .flatMap { ToolCallContext.urlsIn(it.stringField("url")) }
    }

    fun request(
        config: AgentConfig,
        messages: List<JsonElement>,
        resident: List<JsonObject>,
        deferred: List<JsonObject>,
        serverSearch: Boolean,
        allowTools: Boolean,
        deck: AgentToolDeck = AgentToolDeck(deferred),
    ): JsonObject = buildJsonObject {
        put("model", config.effectiveModel)
        put("max_tokens", maxTokens(config))
        systemOf(messages)?.let { put("system", it) }
        put("messages", messages(messages, deck))
        put("stream", true)
        put("thinking", buildJsonObject { put("type", if (config.thinkingEnabled) "enabled" else "disabled") })
        if (config.thinkingEnabled && config.reasoningEffort != AgentConfig.REASONING_AUTO) {
            put("output_config", buildJsonObject { put("effort", config.reasoningEffort) })
        }
        val tools = tools(resident, deferred, serverSearch)
        if (tools.isNotEmpty()) {
            put("tools", tools)
            // 保险丝烧了仍带工具表（历史里有 tool_use），只禁止再调
            if (!allowTools) put("tool_choice", buildJsonObject { put("type", "none") })
        }
    }

    /** 思考档 64K、最大档 128K，非思考 8K（DeepSeek 文档的默认值）。 */
    private fun maxTokens(config: AgentConfig): Int = when {
        !config.thinkingEnabled -> 8_192
        config.reasoningEffort == AgentConfig.REASONING_MAX -> 131_072
        else -> 65_536
    }

    fun tools(resident: List<JsonObject>, deferred: List<JsonObject>, serverSearch: Boolean): JsonArray = buildJsonArray {
        if (serverSearch) add(buildJsonObject {
            put("type", SERVER_SEARCH)
            put("name", "web_search")
            put("max_uses", 5)
        })
        fun convert(def: JsonObject, defer: Boolean) {
            val name = AgentToolDeck.nameOf(def) ?: return
            if (serverSearch && name == "web_search") return
            add(buildJsonObject {
                put("name", name)
                put("description", AgentToolDeck.descriptionOf(def))
                put("input_schema", AgentToolDeck.parametersOf(def).ifEmptyObject())
                if (defer) put("defer_loading", true)
            })
        }
        resident.forEach { convert(it, defer = false) }
        deferred.forEach { convert(it, defer = true) }
    }

    private fun JsonObject.ifEmptyObject(): JsonObject =
        if (isEmpty()) JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(emptyMap()))) else this

    private fun systemOf(messages: List<JsonElement>): String? =
        messages.mapNotNull { it as? JsonObject }.filter { it.stringField("role") == "system" }
            .joinToString("\n\n") { textOf(it["content"]) }.ifBlank { null }

    /** 一个回合：同角色相邻消息合并后的块，以及其中本轮放出的工具。 */
    private class Turn(val role: String) {
        val blocks = mutableListOf<JsonElement>()
        val releasedNames = linkedSetOf<String>()
    }

    fun messages(history: List<JsonElement>, deck: AgentToolDeck): JsonArray {
        val turns = turnsOf(history, deck)
        return buildJsonArray {
            val released = HashSet<String>()
            turns.forEachIndexed { i, turn ->
                add(buildJsonObject { put("role", turn.role); put("content", JsonArray(turn.blocks)) })
                // tool_addition 必须紧跟 user 回合，后面接 assistant 或到末尾
                val next = turns.getOrNull(i + 1)?.role
                if (turn.role == "user" && (next == null || next == "assistant")) {
                    toolAddition(turn, released)?.let(::add)
                }
            }
        }
    }

    private fun turnsOf(history: List<JsonElement>, deck: AgentToolDeck): List<Turn> {
        val turns = mutableListOf<Turn>()
        fun turn(role: String): Turn =
            turns.lastOrNull()?.takeIf { it.role == role } ?: Turn(role).also { turns += it }
        for (el in history) {
            val m = el as? JsonObject ?: continue
            when (m.stringField("role")) {
                "system" -> Unit
                "tool" -> {
                    val id = m.stringField("tool_call_id")
                    val released = deck.releasedBy(m)
                    val text = AgentToolDeck.withoutReleasedSchemas(textOf(m["content"]), released).ifBlank { "（空）" }
                    val t = turn("user")
                    t.blocks += toolResult(id, text)
                    t.releasedNames += released
                }
                "assistant" -> {
                    turn("assistant").blocks += (m[NATIVE_KEY] as? JsonArray)?.takeIf { it.isNotEmpty() }
                        ?: assistantBlocks(m).ifEmpty { listOf(text("…")) }
                }
                else -> userBlocks(m["content"]).takeIf { it.isNotEmpty() }?.let { turn("user").blocks += it }
            }
        }
        return turns
    }

    private fun toolResult(id: String, text: String) = buildJsonObject {
        put("type", "tool_result")
        put("tool_use_id", id)
        put("content", text)
    }

    /** 这个回合里检索命中、还没放出过的延迟工具，放成一条 system 消息。 */
    private fun toolAddition(turn: Turn, released: MutableSet<String>): JsonObject? {
        val names = turn.releasedNames.filter { released.add(it) }
        if (names.isEmpty()) return null
        return buildJsonObject {
            put("role", "system")
            put("content", JsonArray(names.map { n ->
                buildJsonObject {
                    put("type", "tool_addition")
                    put("tool", buildJsonObject { put("type", "tool_reference"); put("name", n) })
                }
            }))
        }
    }

    /** 请求里有没有放出延迟工具：有就带 beta 头（DeepSeek 不要求，带上也无妨）。 */
    fun usesToolAddition(body: JsonObject): Boolean =
        (body["messages"] as? JsonArray)?.any { (it as? JsonObject)?.stringField("role") == "system" } == true

    private fun assistantBlocks(m: JsonObject): List<JsonElement> = buildList {
        textOf(m["content"]).takeIf { it.isNotBlank() }?.let { add(text(it)) }
        (m["tool_calls"] as? JsonArray)?.forEach { tc ->
            val call = tc as? JsonObject ?: return@forEach
            val fn = call["function"] as? JsonObject
            add(buildJsonObject {
                put("type", "tool_use")
                put("id", call.stringField("id"))
                put("name", fn?.stringField("name").orEmpty())
                put("input", AgentSchemaCheck.parseObject(fn?.stringField("arguments").orEmpty()) ?: JsonObject(emptyMap()))
            })
        }
    }

    private fun userBlocks(content: JsonElement?): List<JsonElement> = when (content) {
        is JsonArray -> content.mapNotNull { part ->
            val p = part as? JsonObject ?: return@mapNotNull null
            when (p.stringField("type")) {
                "text" -> p.stringField("text").takeIf { it.isNotBlank() }?.let(::text)
                "image_url" -> imageBlock((p["image_url"] as? JsonObject)?.stringField("url") ?: p.stringField("image_url"))
                else -> null
            }
        }
        else -> textOf(content).takeIf { it.isNotBlank() }?.let { listOf(text(it)) }.orEmpty()
    }

    private fun imageBlock(url: String): JsonObject? {
        if (url.isBlank()) return null
        val data = Regex("^data:([^;]+);base64,(.*)$", RegexOption.DOT_MATCHES_ALL).find(url)
        return buildJsonObject {
            put("type", "image")
            put("source", buildJsonObject {
                if (data != null) {
                    put("type", "base64"); put("media_type", data.groupValues[1]); put("data", data.groupValues[2])
                } else {
                    put("type", "url"); put("url", url)
                }
            })
        }
    }

    private fun text(s: String) = buildJsonObject { put("type", "text"); put("text", s) }

    private fun textOf(content: JsonElement?): String = when (content) {
        is JsonPrimitive -> if (content.isString) content.content else ""
        is JsonArray -> content.joinToString("") { (it as? JsonObject)?.stringField("text").orEmpty() }
        else -> ""
    }
}
