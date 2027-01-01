package com.xjtu.toolbox.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*
import kotlinx.serialization.json.*

class KtorAgentWireTest {
    private val custom = AgentConfig(provider = AgentConfig.PROVIDER_CUSTOM, baseUrl = "https://models.invalid/v1",
        apiKey = "fixture", model = "test")

    private fun client(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) { followRedirects = false }

    @Test fun selectedFormatControlsEndpointAndStream() = runBlocking {
        val paths = mutableListOf<String>()
        client { req ->
            val path = req.url.encodedPath
            paths += path
            assertEquals("Bearer fixture", req.headers[HttpHeaders.Authorization])
            val frames = when (path) {
                "/v1/chat/completions" -> listOf(
                    """{"choices":[{"delta":{"content":"hi"},"finish_reason":"stop"}]}""",
                    """{"usage":{"total_tokens":7},"choices":[]}""", "[DONE]")
                "/v1/responses" -> listOf(
                    """{"type":"response.output_text.delta","delta":"hi"}""",
                    """{"type":"response.completed","response":{"usage":{"total_tokens":7}}}""")
                "/anthropic/v1/messages" -> {
                    assertEquals("2023-06-01", req.headers["anthropic-version"])
                    assertNull(req.headers["anthropic-beta"])
                    listOf(
                        """{"type":"content_block_start","index":0,"content_block":{"type":"text"}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"hi"}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}""",
                        """{"type":"message_stop"}""")
                }
                else -> error(path)
            }
            respond(frames.joinToString("") { "data: $it\n\n" })
        }.use { http ->
            val wire = KtorAgentWire(http, { true }, Dispatchers.Unconfined)
            for (config in listOf(custom, custom.copy(apiFormat = AgentConfig.API_RESPONSES), AgentConfig(apiKey = "fixture"))) {
                val text = mutableListOf<String>()
                val result = wire.stream(config, JsonObject(emptyMap()), { text += it }, {})
                assertEquals(listOf("hi"), text)
                assertEquals("hi", result.content)
                assertEquals(7L, result.totalTokens)
                assertEquals("stop", result.finishReason)
                assertNull(result.nativeContent)
                assertTrue(result.toolCalls.isEmpty())
            }
        }
        assertEquals(listOf("/v1/chat/completions", "/v1/responses", "/anthropic/v1/messages"), paths)
    }

    @Test fun abortedReplyCannotExecuteToolsOrContinue() = runBlocking {
        var calls = 0
        client {
            calls++
            respond("""data: {"choices":[{"delta":{"content":"hi","tool_calls":[{"index":0,"function":{"name":"x"}}]},"finish_reason":"length"}]}""" + "\n")
        }.use {
            val result = KtorAgentWire(it, { true }, Dispatchers.Unconfined).stream(custom, JsonObject(emptyMap()), {}, {})
            assertEquals("length", result.finishReason)
            assertTrue(result.toolCalls.isEmpty())
        }
        assertEquals(1, calls)
    }

    @Test fun switchWhileReadingStopsSubsequentCallbacks() = runBlocking {
        var active = true
        var seen = 0
        client { respond(("""data: {"choices":[{"delta":{"content":"a"}}]}""" + "\n").repeat(2)) }.use {
            val wire = KtorAgentWire(it, { active }, Dispatchers.Unconfined)
            assertFailsWith<CancellationException> { wire.stream(custom, JsonObject(emptyMap()), { seen++; active = false }, {}) }
        }
        assertEquals(1, seen)
    }

    @Test fun providerRejectionDoesNotRetryOrEchoResponse() = runBlocking {
        var calls = 0
        client { calls++; respond("private response", HttpStatusCode.BadRequest) }.use { http ->
            val failure = assertFailsWith<IllegalStateException> {
                KtorAgentWire(http, { true }).stream(custom.copy(apiFormat = AgentConfig.API_RESPONSES),
                    JsonObject(emptyMap()), {}, {})
            }
            assertTrue("思考" in failure.message.orEmpty())
            assertFalse("private response" in failure.message.orEmpty())
        }
        assertEquals(1, calls)
    }

    @Test fun modelListUsesTheSameParserAndRejectsEmptyResults() = runBlocking {
        client {
            assertEquals("/v1/models", it.url.encodedPath)
            respond("""{"data":[{"id":"b"},{"id":"a"},{"id":"a"}]}""")
        }.use { assertEquals(listOf("a","b"), KtorAgentWire(it, { true }).models(custom)) }
        assertFailsWith<RuntimeException> { parseAgentModels("""{"data":[]}""") }
        Unit
    }

    private val fn = Json.parseToJsonElement(
        """{"type":"function","function":{"name":"schedule","parameters":{"type":"object"}}}"""
    ).jsonObject
    private val tools = JsonArray(listOf(fn))
    private fun events(vararg frames: String) = frames.joinToString("") { "data: $it\n\n" }
    private fun chat(finish: String, vararg calls: String) = events(
        """{"choices":[{"delta":{"tool_calls":[${calls.joinToString()}]},"finish_reason":"$finish"}]}""",
        "[DONE]",
    )
    private val call = """{"index":0,"id":"c1","function":{"name":"schedule","arguments":"{}"}}"""

    @Test fun onlyThisRequestsFunctionsCanReturnCallsAcrossAllFormats() = runBlocking {
        val configs = listOf(custom, custom.copy(apiFormat = AgentConfig.API_RESPONSES), AgentConfig(apiKey = "fixture"))
        val declarations = listOf(tools, AgentResponsesFormat.tools(tools),
            AgentAnthropicFormat.tools(listOf(fn), emptyList(), serverSearch = false))
        var sent = 0
        client { req ->
            sent++
            respond(when (req.url.encodedPath) {
                "/v1/chat/completions" -> chat("tool_calls", call)
                "/v1/responses" -> events(
                    """{"type":"response.output_item.done","output_index":0,"item":{"type":"function_call","name":"schedule","call_id":"c1","arguments":"{}"}}""",
                    """{"type":"response.completed","response":{"usage":{"total_tokens":8}}}""",
                )
                "/anthropic/v1/messages" -> events(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":"opaque"}}""",
                    """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","name":"schedule","id":"c1","input":{}}}""",
                    """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
                    """{"type":"message_stop"}""",
                )
                else -> error("unexpected endpoint")
            })
        }.use { http ->
            val wire = KtorAgentWire(http, { true }, Dispatchers.Unconfined)
            assertFalse(wire.allowAutomaticContinuation)
            for ((config, defs) in configs.zip(declarations)) {
                val result = wire.stream(config, buildJsonObject { put("tools", defs) }, {}, {})
                assertEquals("tool_calls", result.finishReason)
                val tool = result.toolCalls.single()
                assertEquals("c1", tool.id)
                assertEquals("schedule", tool.name)
                assertEquals("{}", tool.arguments)
                if (config.effectiveApiFormat == AgentConfig.API_ANTHROPIC) {
                    assertEquals(JsonPrimitive("opaque"), assertNotNull(result.nativeContent).first().jsonObject["signature"])
                } else assertNull(result.nativeContent)
                if (config.effectiveApiFormat == AgentConfig.API_RESPONSES) assertEquals(8L, result.totalTokens)
                for (body in listOf(JsonObject(emptyMap()), buildJsonObject { put("tools", JsonArray(emptyList())) })) {
                    assertFailsWith<IllegalStateException> { wire.stream(config, body, {}, {}) }
                }
            }
        }
        assertEquals(9, sent)
    }

    @Test fun rejectsWholeInvalidBatchesAndStripsCutoffCallsWithoutRetry() = runBlocking {
        val second = call.replace("\"index\":0", "\"index\":1")
        val replies = listOf(
            chat("stop", call),
            chat("length", call),
            chat("tool_calls"),
            chat("tool_calls", call.replace("c1", "")),
            chat("tool_calls", call.replace("{}", "[]")),
            chat("tool_calls", call.replace("{}", "{")),
            chat("tool_calls", call, second),
            chat("tool_calls", call, second.replace("c1", "c2").replace("schedule", "other")),
        )
        var sent = 0
        client { respond(replies[sent++]) }.use { http ->
            val wire = KtorAgentWire(http, { true }, Dispatchers.Unconfined)
            val body = buildJsonObject { put("tools", tools) }
            assertEquals("schedule", wire.stream(custom, body, {}, {}).toolCalls.single().name)
            val cutoff = wire.stream(custom, body, {}, {})
            assertEquals("length", cutoff.finishReason)
            assertTrue(cutoff.toolCalls.isEmpty())
            repeat(replies.size - 2) {
                assertFailsWith<IllegalStateException> { wire.stream(custom, body, {}, {}) }
            }
        }
        assertEquals(replies.size, sent)
    }
}
