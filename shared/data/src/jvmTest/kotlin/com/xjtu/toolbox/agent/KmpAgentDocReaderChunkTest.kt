package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KmpAgentDocReaderChunkTest {
    @Test
    fun consecutiveSurrogatePairsAtShiftedBoundariesAddAPageWithoutLosingText() {
        // 原文恰好 12000 个 UTF-16 单元，两处代理对恰好都跨过本段的 6000 单元边界。
        val expected = listOf("甲".repeat(5999), "🧪" + "乙".repeat(5997), "𠮷")
        val text = expected.joinToString("")
        val chunks = (1..3).map { agentTextChunk(text, it, 6000) }
        chunks.forEachIndexed { index, chunk ->
            assertEquals(index + 1, chunk.part)
            assertEquals(3, chunk.parts)
            assertTrue(chunk.body.length <= 6000)
            assertEquals(expected[index], chunk.body)
        }
        assertEquals(text, chunks.joinToString("") { it.body })
        assertEquals(chunks.first(), agentTextChunk(text, 0, 6000))
        assertEquals(chunks.last(), agentTextChunk(text, Int.MAX_VALUE, 6000))
    }

    @Test
    fun completePairsBesideTheBoundaryDoNotCreateAnExtraPage() {
        val first = "甲".repeat(5998) + "🧪"
        val last = "𠮷" + "乙".repeat(5998)
        assertEquals(AgentTextChunk(1, 1, first), agentTextChunk(first, 1, 6000))
        assertEquals(AgentTextChunk(1, 2, first), agentTextChunk(first + last, 1, 6000))
        assertEquals(AgentTextChunk(2, 2, last), agentTextChunk(first + last, 2, 6000))
    }
}
