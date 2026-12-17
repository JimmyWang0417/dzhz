package com.xjtu.toolbox.util

import kotlin.test.Test
import kotlin.test.assertEquals

class WhitespaceTest {
    @Test
    fun `连续空白折成一个空格并去掉首尾`() {
        assertEquals("a b c", "  a \n\t b   c \n".collapseWhitespace())
        assertEquals("", " \n ".collapseWhitespace())
    }
}
