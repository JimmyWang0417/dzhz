package com.xjtu.toolbox.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TextFileLimitTest {
    private fun read(total: Int): String {
        var left = total
        return readTextFile { buffer ->
            val count = minOf(left, buffer.size)
            buffer.fill('a'.code.toByte(), 0, count)
            left -= count
            if (count == 0) -1 else count
        }
    }

    /** 刚好到上限要能读，多一个字节才拒绝。 */
    @Test
    fun limitIsExact() {
        assertEquals(MAX_TEXT_FILE_BYTES, read(MAX_TEXT_FILE_BYTES).length)
        assertFailsWith<TextFileTooLarge> { read(MAX_TEXT_FILE_BYTES + 1) }
    }

    @Test
    fun charactersSplitAcrossReadsStayWhole() {
        val bytes = "日程".encodeToByteArray()
        var at = 0
        val text = readTextFile { buffer ->
            if (at == bytes.size) -1
            else {
                buffer[0] = bytes[at++]
                1
            }
        }
        assertEquals("日程", text)
    }
}
