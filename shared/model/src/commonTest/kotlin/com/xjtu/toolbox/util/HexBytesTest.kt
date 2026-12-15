package com.xjtu.toolbox.util

import kotlin.test.Test
import kotlin.test.assertEquals

class HexBytesTest {
    @Test
    fun `每字节两位小写，负字节按无符号算`() {
        assertEquals("", ByteArray(0).toHex())
        assertEquals("000f10ff7f80", byteArrayOf(0, 15, 16, -1, 127, -128).toHex())
    }
}
