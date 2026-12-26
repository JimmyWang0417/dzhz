package com.xjtu.toolbox.agent

import androidx.compose.runtime.mutableStateListOf
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertEquals

class AgentRowsTest {
    private val user = ChatMessage("user", "查询", timestamp = 1)
    private val thought = ChatMessage("assistant", "", reasoningContent = "先查询", timestamp = 2)
    private val tool = ChatMessage("tool_event", "已查询", timestamp = 3)

    private fun assistants(messages: List<ChatMessage>, loading: Boolean = true) =
        groupAgentRows(messages, showReasoning = true, loading).filterIsInstance<AgentRow.Assistant>()

    @Test
    fun waitingReasoningAndToolContinuationKeepOneStableRow() {
        val waiting = assistants(listOf(user)).single()
        val before = assistants(listOf(user, thought, tool, ChatMessage("assistant", "", timestamp = 4))).single()
        val after = assistants(listOf(user, thought, tool, ChatMessage("assistant", "", reasoningContent = "继续分析", timestamp = 4))).single()
        assertEquals(waiting.key, before.key)
        assertEquals(before.key, after.key)
        assertEquals("先查询\n\n继续分析", after.msg.reasoningContent)
        assertEquals(listOf(tool), after.tools)
    }

    @Test
    fun proseSeparatesLaterReasoningAndKeepsToolsInTheirOwnSegment() {
        val answer = ChatMessage("assistant", "第一段回答", timestamp = 4)
        val nextTool = ChatMessage("tool_event", "补充查询", timestamp = 5)
        val pending = assistants(listOf(user, thought, tool, answer, nextTool))
        val continued = assistants(listOf(user, thought, tool, answer, nextTool,
            ChatMessage("assistant", "", reasoningContent = "补充分析", timestamp = 6)))
        assertEquals(2, continued.size)
        assertEquals(pending.map { it.key }, continued.map { it.key })
        assertEquals("第一段回答", continued[0].msg.content)
        assertEquals("先查询", continued[0].msg.reasoningContent)
        assertEquals(listOf(tool), continued[0].tools)
        assertEquals("补充分析", continued[1].msg.reasoningContent)
        assertEquals(listOf(nextTool), continued[1].tools)
    }

    @Test
    fun streamingReusesCompletedTurnsAndKeepsAbsoluteKeys() {
        val messages = mutableStateListOf<ChatMessage>()
        repeat(200) { i ->
            messages += user.copy(timestamp = i * 10L)
            messages += thought.copy(timestamp = i * 10L + 1)
            messages += tool.copy(timestamp = i * 10L + 2)
            messages += ChatMessage("assistant", "答复 $i", timestamp = i * 10L + 3)
        }
        messages += user.copy(timestamp = 2000)
        val cache = AgentRowCache(showReasoning = true)
        val first = cache.group(messages.toList(), loading = true)
        assertSame(first, cache.group(messages.toList(), loading = true))
        messages += thought.copy(timestamp = 2001)
        repeat(100) { i ->
            messages[messages.lastIndex] = messages.last().copy(content = "更新 $i")
            val rows = cache.group(messages.toList(), loading = true)
            for (j in 0 until 400) assertSame(first[j], rows[j])
            assertEquals(first.last().key, rows.last().key)
            assertEquals("更新 $i", (rows.last() as AgentRow.Assistant).msg.content)
        }
        assertEquals(groupAgentRows(messages, true), cache.group(messages.toList(), loading = false))
        assertEquals("", (first.last() as AgentRow.Assistant).msg.content)
    }

    @Test
    fun changedHistoryAndPushesMatchFullGrouping() {
        for (showReasoning in listOf(false, true)) {
            val cache = AgentRowCache(showReasoning)
            val messages = mutableStateListOf(user, thought, tool, user.copy(timestamp = 5))
            fun checkRows() {
                for (loading in listOf(true, false)) {
                    assertEquals(groupAgentRows(messages, showReasoning, loading), cache.group(messages.toList(), loading))
                }
            }
            checkRows()
            messages[2] = tool.copy(toolError = "失败")
            checkRows()
            messages[1] = thought.copy(content = "新回答", navSuggestions = listOf("日程" to "schedule"))
            checkRows()
            messages.add(0, ChatMessage("assistant", "推送", timestamp = 0))
            checkRows()
            messages.removeAt(messages.lastIndex)
            checkRows()
            messages.removeAt(1)
            checkRows()
            messages.clear()
            checkRows()
        }
    }
}
