package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AgentAnthropicFormatTest {

    private fun json(s: String): JsonElement = AppJson.parseToJsonElement(s)
    private fun def(name: String) = json("""{"type":"function","function":{"name":"$name","description":"d","parameters":{"type":"object","properties":{}}}}""").jsonObject
    private val JsonElement.o get() = jsonObject
    private fun JsonObject.s(key: String) = this[key]?.jsonPrimitive?.content

    private val config = AgentConfig(provider = AgentConfig.PROVIDER_DEEPSEEK, apiFormat = AgentConfig.API_ANTHROPIC, reasoningEffort = AgentConfig.REASONING_HIGH)

    @Test fun 历史换算成交替的块() {
        val history = listOf(
            json("""{"role":"system","content":"你是小岱"}"""),
            json("""{"role":"user","content":"查成绩"}"""),
            json("""{"role":"assistant","content":"","reasoning_content":"想一下","tool_calls":[{"id":"c1","type":"function","function":{"name":"get_grades","arguments":"{\"term\":\"1\"}"}}]}"""),
            json("""{"role":"tool","tool_call_id":"c1","content":"高数 90"}"""),
            json("""{"role":"user","content":[{"type":"text","text":"看图"},{"type":"image_url","image_url":{"url":"data:image/png;base64,AAAA"}}]}"""),
        )
        val body = AgentAnthropicFormat.request(config, history, listOf(def("get_grades")), emptyList(), serverSearch = false, allowTools = true)
        assertEquals("你是小岱", body.s("system"))
        assertEquals("high", body["output_config"]!!.o.s("effort"))
        val msgs = body["messages"]!!.jsonArray.map { it.o }
        assertEquals(listOf("user", "assistant", "user"), msgs.map { it.s("role") })
        val toolUse = msgs[1]["content"]!!.jsonArray.single().o
        assertEquals("tool_use", toolUse.s("type"))
        assertEquals("1", toolUse["input"]!!.o.s("term"))
        // tool_result 与随后的 user 合进同一条
        val user = msgs[2]["content"]!!.jsonArray.map { it.o }
        assertEquals(listOf("tool_result", "text", "image"), user.map { it.s("type") })
        assertEquals("base64", user[2]["source"]!!.o.s("type"))
        assertTrue("reasoning_content" !in body.toString(), "别的线的思维链不回传")
    }

    @Test fun 本线原始块逐字回传() {
        val native = """[{"type":"thinking","thinking":"t","signature":"sig"},{"type":"server_tool_use","id":"s","name":"web_search","input":{"query":"q"}},{"type":"web_search_tool_result","tool_use_id":"s","content":[{"type":"web_search_result","encrypted_content":"ENC"}]},{"type":"text","text":"答"}]"""
        val history = listOf(
            json("""{"role":"user","content":"搜"}"""),
            json("""{"role":"assistant","content":"答","${AgentAnthropicFormat.NATIVE_KEY}":$native}"""),
            json("""{"role":"user","content":"再说"}"""),
        )
        val msgs = AgentAnthropicFormat.messages(history, AgentToolDeck(emptyList()))
        assertEquals(json(native), msgs[1].o["content"])
    }

    @Test fun 延迟工具与服务端搜索() {
        val tools = AgentAnthropicFormat.tools(listOf(def("get_grades"), def("web_search")), listOf(def("set_alarm")), serverSearch = true)
            .map { it.o }
        assertEquals(AgentAnthropicFormat.SERVER_SEARCH, tools[0].s("type"))
        assertEquals(listOf("web_search", "get_grades", "set_alarm"), tools.map { it.s("name") })
        assertNull(tools[1]["defer_loading"])
        assertEquals("true", tools[2].s("defer_loading"))
    }

    @Test fun 检索命中后放出延迟工具() {
        val definition = def("set_alarm")
        val deck = AgentToolDeck(listOf(definition)) { "old-owner" }
        val result = deck.discoveryReply(listOf(definition), emptySet())
        val history = listOf(
            json("""{"role":"user","content":"定个闹钟"}"""),
            json("""{"role":"assistant","content":"","tool_calls":[{"id":"s1","type":"function","function":{"name":"tool_search","arguments":"{\"query\":\"闹钟\"}"}}]}"""),
            JsonObject(mapOf(
                "role" to kotlinx.serialization.json.JsonPrimitive("tool"),
                "tool_call_id" to kotlinx.serialization.json.JsonPrimitive("s1"),
                "content" to kotlinx.serialization.json.JsonPrimitive(result.text),
                AgentToolDeck.DISCOVERY_KEY to result.released,
            )),
        )
        val msgs = AgentAnthropicFormat.messages(history, deck)
        val addition = msgs.last().o
        assertEquals("system", addition.s("role"))
        val block = (addition["content"] as JsonArray).single().o
        assertEquals("tool_addition", block.s("type"))
        assertEquals("set_alarm", block["tool"]!!.o.s("name"))
        // 已放出的工具在 tool_result 里只留名字，schema 不重复发（#835）
        val sent = (msgs[2].o["content"] as JsonArray).single().o.s("content").orEmpty()
        kotlin.test.assertTrue("- name: set_alarm" in sent && "input_schema" !in sent)
        // 不在延迟表里的名字不放（引用表里没有的名字会 400）
        assertEquals(3, AgentAnthropicFormat.messages(history, AgentToolDeck(listOf(definition)) { "new-owner" }).size)
    }
}
