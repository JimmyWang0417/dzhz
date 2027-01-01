package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolCallContextTest {
    private fun history(json: String): List<JsonElement> = AppJson.parseToJsonElement(json).jsonArray

    @Test
    fun `模型在服务端搜到的结果也算外部内容`() {
        val context = AgentRunner.callContext(history("""[
            {"role":"user","content":"最近有什么讲座"},
            {"role":"assistant","content":"有一场","${AgentAnthropicFormat.NATIVE_KEY}":[
                {"type":"server_tool_use","id":"s1","name":"web_search","input":{}},
                {"type":"web_search_tool_result","tool_use_id":"s1","content":[{"type":"web_search_result","url":"https://example.com/talk","title":"讲座"}]},
                {"type":"text","text":"有一场"}]}
        ]"""))
        assertTrue(context.tainted)
    }

    @Test
    fun `存档去掉原始块以后，重新打开仍记得搜过，旧存档也认`() {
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
        assertFalse(AgentRunner.callContext(archived.drop(1)).tainted)
        // 以前这一格存的是搜到的地址，没搜到也是空列表
        assertTrue(AgentRunner.callContext(history("""[{"role":"assistant","content":"有一场","${AgentAnthropicFormat.SEARCHED_KEY}":[]}]""")).tainted)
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
