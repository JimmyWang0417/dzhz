package com.xjtu.toolbox.agent

import kotlin.test.*

class ChatCompletionFrameTest {
    @Test fun streamBoundaries() {
        assertNull(ChatCompletionFrame.parse(": heartbeat"))
        assertNull(ChatCompletionFrame.parse("data: "))
        val part = assertNotNull(ChatCompletionFrame.parse("""data: {"error":null,"choices":[{"finish_reason":null,"delta":{"content":"字","reasoning_content":"","reasoning":"r"}}]}"""))
        assertEquals("字", part.content)
        assertEquals("r", part.reasoning)
        assertNull(part.finishReason)
        assertFalse(part.done)
        assertEquals("stop", ChatCompletionFrame.parse("""data: {"choices":[{"finish_reason":"stop"}]}""")?.finishReason)
        assertEquals(42L, ChatCompletionFrame.parse("""data: {"usage":{"total_tokens":42},"choices":[]}""")?.totalTokens)
        assertTrue(ChatCompletionFrame.parse("data: [DONE]")!!.done)
    }

    @Test fun errorsTakePrecedence() {
        val failure = assertNotNull(ChatCompletionFrame.parse("""data: {"error":{"message":"failed","code":401},"choices":[{"delta":{"content":"discard"}}]}"""))
        assertEquals("failed（401）", failure.error)
        assertNull(failure.content)
        assertEquals("bad", ChatCompletionFrame.parse("""data: {"error":"bad"}""")?.error)
    }
}
