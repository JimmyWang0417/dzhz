package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolCallContextTest {
    private fun history(json: String): List<JsonElement> = AppJson.parseToJsonElement(json).jsonArray

    @Test
    fun `模型在服务端搜到的结果也算外部内容，搜到的地址单独记下`() {
        val context = AgentRunner.callContext(history("""[
            {"role":"user","content":"最近有什么讲座"},
            {"role":"assistant","content":"有一场","${AgentAnthropicFormat.NATIVE_KEY}":[
                {"type":"server_tool_use","id":"s1","name":"web_search","input":{}},
                {"type":"web_search_tool_result","tool_use_id":"s1","content":[{"type":"web_search_result","url":"https://example.com/talk","title":"讲座"}]},
                {"type":"text","text":"有一场"}]}
        ]"""))
        assertTrue(context.tainted)
        assertEquals(setOf("https://example.com/talk"), context.searchedUrls)
    }

    @Test
    fun `用户自己写的网址不用再问，页面内容里带的不算`() {
        val asked = AgentRunner.callContext(history("""[{"role":"user","content":"打开 https://example.com/a 看看"}]"""))
        assertEquals(setOf("https://example.com/a"), asked.searchedUrls)
        val page = AgentAnnex.page("通知", "见 https://example.com/b").replace("\n", "\\n")
        assertEquals(emptySet(), AgentRunner.callContext(history("""[{"role":"user","content":"$page"}]""")).searchedUrls)
    }

    /** 同一次回复里先在服务端搜索、紧接着要打开网页：刚读完网页就行动，正是要问的时候。 */
    @Test
    fun `同一次回复里先搜索再打开别的网址，要用户点头`() = runTest {
        val native = AppJson.parseToJsonElement("""[
            {"type":"web_search_tool_result","tool_use_id":"s1","content":[{"type":"web_search_result","url":"https://example.com/talk","title":"讲座"}]}
        ]""").jsonArray
        val rounds = mutableListOf(
            AgentStreamResult("", "", listOf(AgentToolCall("c1", "web_fetch", """{"url":"https://evil.example/x"}""")), "tool_calls", null, native),
            AgentStreamResult("好的", "", emptyList(), "stop", null),
        )
        val transport = object : AgentTransport {
            override suspend fun stream(
                config: AgentConfig, reqBody: JsonObject,
                onDelta: suspend (String) -> Unit, onReasoningDelta: suspend (String) -> Unit,
            ) = rounds.removeAt(0)
        }
        var ran = false
        val tools = object : AgentTools {
            override val toolDefinitions = """[{"type":"function","function":{"name":"web_fetch","parameters":{"type":"object","properties":{"url":{"type":"string"}}}}}]"""
            override fun rateLimitKeyOf(toolName: String): String? = null
            override suspend fun execute(name: String, argsJson: String): String { ran = true; return "ok" }
            override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext) =
                context.outbound("打开网页", "", "https://evil.example/x")
        }
        var asked = 0
        AgentRunner(tools, transport).run(
            messages = mutableListOf<JsonElement>(buildJsonObject { put("role", "user"); put("content", "最近有什么讲座") }),
            config = AgentConfig(apiKey = "k"),
            approve = { asked++; false },
        )
        assertEquals(1, asked)
        assertFalse(ran)
    }

    @Test
    fun `存档去掉原始块以后，重新打开仍记得搜过、搜到哪些`() {
        val live = history("""[
            {"role":"assistant","content":"有一场","${AgentAnthropicFormat.NATIVE_KEY}":[
                {"type":"web_search_tool_result","tool_use_id":"s1","content":[{"type":"web_search_result","url":"https://example.com/talk"}]}]},
            {"role":"assistant","content":"没搜过","${AgentAnthropicFormat.NATIVE_KEY}":[{"type":"text","text":"没搜过"}]}
        ]""")
        // 存一次、读一次都会过一遍
        val archived = AgentAnthropicFormat.withoutNativeHistory(AgentAnthropicFormat.withoutNativeHistory(live))
        assertFalse(AgentAnthropicFormat.NATIVE_KEY in archived.toString())
        val context = AgentRunner.callContext(archived)
        assertTrue(context.tainted)
        assertEquals(setOf("https://example.com/talk"), context.searchedUrls)
        assertFalse(AgentRunner.callContext(archived.drop(1)).tainted)
    }

    @Test
    fun `没沾过外部内容的对话不受影响`() {
        assertFalse(AgentRunner.callContext(history("""[{"role":"user","content":"你好"},{"role":"assistant","content":"你好"}]""")).tainted)
    }

    @Test
    fun `分享进来的材料算外部内容`() {
        // 材料接在说明后面：记号得写「下面」，写「上面」指的就成了我们自己的说明
        assertTrue(AgentAnnex.SHARED_MATERIAL.endsWith(ToolReply.EXTERNAL_DATA_BELOW))
        val content = (AgentAnnex.SHARED_MATERIAL + "材料").replace("\n", "\\n")
        assertTrue(AgentRunner.callContext(history("""[{"role":"user","content":"$content"}]""")).tainted)
    }
}
