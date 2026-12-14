package com.xjtu.toolbox.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * [readLimitedBytes] 的边界：API 31–32 上不能依赖 `InputStream.readNBytes`，这里钉住
 * 正常文本、恰好等于上限、超出上限三种情况（#750）。
 */
class StreamReadTest {

    @Test
    fun `正常 UTF-8 文本完整读回`() {
        val text = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nEND:VCALENDAR"
        val bytes = text.toByteArray(Charsets.UTF_8)
        val result = readLimitedBytes(ByteArrayInputStream(bytes), bytes.size)
        assertArrayEquals(bytes, result)
        assertEquals(text, String(result, Charsets.UTF_8))
    }

    @Test
    fun `恰好等于上限时完整读回`() {
        val size = 1024
        val bytes = ByteArray(size) { (it % 256).toByte() }
        val result = readLimitedBytes(ByteArrayInputStream(bytes), size)
        assertArrayEquals(bytes, result)
    }

    @Test
    fun `超出上限时抛出异常且不读入整段`() {
        val size = 1025
        val bytes = ByteArray(size) { (it % 256).toByte() }
        assertThrows(IllegalStateException::class.java) {
            readLimitedBytes(ByteArrayInputStream(bytes), size - 1)
        }
    }

    @Test
    fun `空输入返回空字节数组`() {
        val result = readLimitedBytes(ByteArrayInputStream(ByteArray(0)), 16)
        assertArrayEquals(ByteArray(0), result)
    }
}
