package com.xjtu.toolbox.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorPidaiApprovalTest {
    private class Script(vararg val turns: List<AgentToolCall>) : AgentTransport {
        val sent = mutableListOf<JsonObject>()
        override suspend fun stream(
            config: AgentConfig,
            reqBody: JsonObject,
            onDelta: suspend (String) -> Unit,
            onReasoningDelta: suspend (String) -> Unit,
        ): AgentStreamResult {
            val calls = turns.getOrNull(sent.size).orEmpty()
            sent += reqBody
            return AgentStreamResult("""{"title":"test","body":"done"}""", "", calls, "stop", null)
        }
    }

    private class Tools : AgentTools {
        override val toolDefinitions = """[{"function":{"name":"read"}},{"function":{"name":"confirm"}}]"""
        override fun rateLimitKeyOf(toolName: String) = null
        override fun isExternalSource(toolName: String) = toolName == "read"
        val checks = mutableListOf<Boolean>()
        val calls = mutableListOf<String>()
        override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
            checks += context.tainted
            return if (context.tainted || toolName == "confirm") {
                ToolApproval("confirm", "outbound", ToolApproval.Kind.OUTBOUND)
            } else null
        }
        override suspend fun execute(name: String, argsJson: String): String {
            calls += name
            return "x".repeat(13_000)
        }
    }

    @Test
    fun neverGrantsApprovalAndCarriesExternalContextAcrossTurns() = runTest {
        val wire = Script(
            listOf(AgentToolCall("a", "confirm", "{}"), AgentToolCall("b", "read", "{}"), AgentToolCall("c", "read", "{}")),
            listOf(AgentToolCall("d", "read", "{}")),
        )
        val tools = Tools()
        val brief = KtorPidaiBackgroundRunner.runPublicTask(wire, AgentConfig(), "today", "task", tools, { true })
        assertEquals("test" to "done", brief)
        assertEquals(listOf(false, false, true, true), tools.checks)
        assertEquals(listOf("read"), tools.calls)
        assertTrue(ToolReply.EXTERNAL_DATA in wire.sent.last().toString())
        assertTrue("approval_required" in wire.sent.last().toString())
    }

    @Test
    fun oversizedRoundExecutesNothing() = runTest {
        val wire = Script(List(21) { AgentToolCall("$it", "read", "{}") })
        val tools = Tools()
        assertNull(KtorPidaiBackgroundRunner.runPublicTask(wire, AgentConfig(), "today", "task", tools, { true }))
        assertTrue(tools.calls.isEmpty())
    }
}
