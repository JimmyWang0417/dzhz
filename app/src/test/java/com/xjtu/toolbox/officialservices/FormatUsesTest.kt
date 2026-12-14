package com.xjtu.toolbox.officialservices

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatUsesTest {
    @Test
    fun formatsUsesReadably() {
        assertEquals("9999", formatUses(9_999))
        assertEquals("1万", formatUses(10_000))
        assertEquals("3.6万", formatUses(36_420))
        assertEquals("309万", formatUses(3_096_123))
        assertEquals("1.2亿", formatUses(123_456_789))
    }
}
