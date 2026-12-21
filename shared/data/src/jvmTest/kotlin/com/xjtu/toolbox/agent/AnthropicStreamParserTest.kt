package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AnthropicStreamParserTest {

    private fun parse(vararg events: String): AnthropicStreamParser =
        AnthropicStreamParser().also { p -> events.forEach { p.feed("data: $it") } }

    @Test fun 正文引用与完整工具参数() {
        val r = parse(
            """{"type":"message_start","message":{"usage":{"input_tokens":10}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"你好"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"citations_delta","citation":{"type":"web_search_result_location","url":"u"}}}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"get_grades","input":{}}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"term\":"}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"1\"}"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":5}}""",
            """{"type":"message_stop"}""",
        ).result()
        assertEquals("你好", r.content)
        assertEquals("tool_calls", r.finishReason)
        assertEquals(15L, r.totalTokens)
        assertEquals("""{"term":"1"}""", r.toolCalls.single().arguments)
        val text = r.nativeContent!![0].jsonObject
        assertEquals("u", text["citations"]!!.toString().let { AppJson.parseToJsonElement(it) }.let { (it as kotlinx.serialization.json.JsonArray)[0].jsonObject["url"]!!.jsonPrimitive.content })
    }

    @Test fun 截断的工具参数不当成空对象执行() {
        val r = parse(
            """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t1","name":"set_alarm","input":{}}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"hour\":"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""",
            """{"type":"message_stop"}""",
        ).result()
        assertEquals("length", r.finishReason)
        // 交给工具层的是原文，工具层按不合法 JSON 报错
        assertEquals("""{"hour":""", r.toolCalls.single().arguments)
        assertTrue(runCatching { AppJson.parseToJsonElement(r.toolCalls.single().arguments) }.isFailure)
        // 回传的块里 input 仍是对象（协议要求）
        assertEquals("{}", r.nativeContent!![0].jsonObject["input"].toString())
    }

    @Test fun 服务端工具开始与结果会透出事件() {
        val parser = AnthropicStreamParser()
        val start = parser.feed(
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"server_tool_use","id":"srv_1","name":"web_search","input":{}}}""",
        )
        assertEquals("web_search", start?.serverToolStart)

        val ok = parser.feed(
            """data: {"type":"content_block_start","index":1,"content_block":{"type":"web_search_tool_result","tool_use_id":"srv_1","content":[]}}""",
        )
        assertEquals("web_search", ok?.serverToolResult?.name)
        assertEquals(true, ok?.serverToolResult?.success)
        assertEquals(null, ok?.serverToolResult?.errorMessage)

        val errStart = parser.feed(
            """data: {"type":"content_block_start","index":2,"content_block":{"type":"server_tool_use","id":"srv_2","name":"web_search","input":{}}}""",
        )
        assertEquals("web_search", errStart?.serverToolStart)

        val fail = parser.feed(
            """data: {"type":"content_block_start","index":3,"content_block":{"type":"web_search_tool_result","tool_use_id":"srv_2","content":{"type":"web_search_tool_result_error","error_code":"too_many_requests"}}}""",
        )
        assertEquals("web_search", fail?.serverToolResult?.name)
        assertEquals(false, fail?.serverToolResult?.success)
        assertEquals("too_many_requests", fail?.serverToolResult?.errorMessage)

        // 服务端工具仍只保留在 nativeContent，不当成本地工具重复执行
        assertTrue(parser.result().toolCalls.isEmpty())
    }
}
