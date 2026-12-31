package com.xjtu.toolbox.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAgentShareTest {
    @Test
    fun `放得下时原样拼接`() {
        assertEquals("看看\n\n正文\n\n「a.docx」\n内容",
            joinSharedTexts("看看", listOf(SharedText(null, "正文"), SharedText("「a.docx」", "内容")), 1_000))
    }

    @Test
    fun `放不下时截长的、留短的，截断处写明字数`() {
        val joined = joinSharedTexts("", listOf(SharedText(null, "甲".repeat(900)), SharedText("「a.docx」", "乙".repeat(200))), 1_000)
        assertTrue(joined.length <= 1_000)
        assertEquals(200, joined.count { it == '乙' })
        val kept = joined.count { it == '甲' }
        assertTrue(kept in 1 until 900)
        assertTrue("$kept" in joined.lineSequence().first())
    }
}
