package com.xjtu.toolbox.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 按模型 ID 判断认不认图（[AgentVision.supportsVision]）。 */
class AgentVisionTest {

    private fun openAi(model: String = "") = AgentConfig(provider = AgentConfig.PROVIDER_OPENAI, model = model)

    @Test
    fun `visible transcript sends user-selected photos and omits background context`() {
        val history = listOf(
            ChatMessage("system", "hidden account data", images = listOf("system.jpg")),
            ChatMessage("user", "请比较照片", images = listOf("one.jpg", "two.jpg")),
            ChatMessage("tool_event", "hidden course data", isToolCall = true),
            ChatMessage("assistant", "收到", images = listOf("assistant.jpg"), reasoningContent = "hidden draft"),
            ChatMessage("user", "", images = listOf("three.jpg")),
        )
        val local = AgentVision.visibleChatHistory(history, withImages = true)
        val resolved = mutableListOf<String>()
        val rendered = AgentVision.forWire(local) { path ->
            resolved += path
            "data:image/jpeg;base64,synthetic"
        }
        assertEquals(listOf("one.jpg", "two.jpg", "three.jpg"), resolved)
        assertEquals(listOf("user", "assistant", "user"), rendered.map { it.jsonObject["role"]?.jsonPrimitive?.content })
        assertEquals(3, rendered[0].jsonObject.getValue("content").jsonArray.size)
        for (config in listOf(openAi(), AgentConfig(), openAi().copy(apiFormat = AgentConfig.API_CHAT))) {
            val requests = mutableListOf<JsonObject>()
            val transport = object : AgentTransport {
                override val allowAutomaticContinuation = false
                override suspend fun stream(
                    config: AgentConfig, reqBody: JsonObject, onDelta: suspend (String) -> Unit,
                    onReasoningDelta: suspend (String) -> Unit,
                ): AgentStreamResult {
                    requests += reqBody
                    return AgentStreamResult("partial", "", emptyList(), "length", 1L)
                }
            }
            val answer = runBlocking { AgentRunner(AgentTools.None, transport).run(rendered.toMutableList(), config) }
            assertTrue("长度上限" in answer)
            val request = requests.single()
            assertFalse("tools" in request)
            assertFalse("system" in request)
            assertFalse(request.toString().contains("hidden"))
            assertTrue(request.toString().contains("请比较照片"))
            assertTrue(request.toString().contains("synthetic"))
            if (config.effectiveApiFormat == AgentConfig.API_RESPONSES) {
                assertEquals("false", request["store"].toString())
            }
        }
        val serialized = JsonArray(rendered).toString()
        assertFalse("hidden" in serialized || "image_path" in serialized || ".jpg" in serialized)
        val textOnly = AgentVision.visibleChatHistory(history, withImages = false)
        assertEquals(2, textOnly.size)
        assertFalse("image_path" in JsonArray(textOnly).toString())
    }

    @Test
    fun `the visible-history projection applies the original older photo pruning rules`() {
        val history = (1..7).map { ChatMessage("user", "照片 $it", images = listOf("$it.jpg")) }
        val resolved = mutableListOf<String>()
        AgentVision.forWire(AgentVision.visibleChatHistory(history, withImages = true)) {
            resolved += it
            null
        }
        assertEquals(listOf("6.jpg", "7.jpg"), resolved)
    }

    @Test
    fun `OpenAI default model accepts images`() {
        // 默认模型认图，相册按钮才会出现；以前只认到 gpt-5，换成 GPT-6 一代后按钮会消失
        assertTrue(AgentVision.supportsVision(openAi()))
    }

    @Test
    fun `OpenAI current mainline models accept images`() {
        listOf("gpt-4o", "gpt-4.1-mini", "gpt-5-mini", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6-luna", "o3", "o4-mini")
            .forEach { assertTrue(AgentVision.supportsVision(openAi(it)), it) }
    }

    @Test
    fun `OpenAI audio and realtime models do not`() {
        listOf("gpt-4o-audio-preview", "gpt-realtime-2.1", "gpt-3.5-turbo")
            .forEach { assertFalse(AgentVision.supportsVision(openAi(it)), it) }
    }

    @Test
    fun `DeepSeek default model accepts images`() {
        assertTrue(AgentVision.supportsVision(AgentConfig()))
        assertFalse(AgentVision.supportsVision(AgentConfig(model = "deepseek-v4-pro")))
    }
}