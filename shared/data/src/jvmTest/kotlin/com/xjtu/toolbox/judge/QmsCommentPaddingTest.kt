package com.xjtu.toolbox.judge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 评教主观题：不够最小字数时补到够为止。 */
class QmsCommentPaddingTest {

    @Test
    fun `够字数时原样返回`() {
        assertEquals("讲得很好。", QmsJudgeApi.padComment("  讲得很好。 ", 3))
    }

    @Test
    fun `要求五十字、一百字时一直补到够，且不重复同一句`() {
        for (min in listOf(50, 100, 200)) {
            val text = QmsJudgeApi.padComment("不错，", min)
            assertTrue(text.length >= min, "min=$min 实际 ${text.length}：$text")
            assertTrue(text.startsWith("不错。"), "自己写的在前，逗号收成句号：$text")
        }
        val fifty = QmsJudgeApi.padComment("不错", 50)
        val sentences = fifty.split('。').filter { it.isNotBlank() }
        assertEquals(sentences.size, sentences.toSet().size, "五十字内不该出现重复的句子：$fifty")
    }

    @Test
    fun `没写评语时用默认句起头`() {
        assertTrue(QmsJudgeApi.padComment("", 0).startsWith(QmsJudgeApi.DEFAULT_COMMENT))
    }
}
