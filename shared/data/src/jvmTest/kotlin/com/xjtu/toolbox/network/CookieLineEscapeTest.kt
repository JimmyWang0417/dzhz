package com.xjtu.toolbox.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** cookie 落盘字段的编码：竖线、换行、百分号本身都要能原样读回来。 */
class CookieLineEscapeTest {
    @Test
    fun roundTripsTrickyValues() {
        for (raw in listOf("plain", "a|b", "a%7Cb", "100%", "x\ny\rz", "%25|%0A", "")) {
            val escaped = escapeField(raw)
            assertFalse('|' in escaped || '\n' in escaped || '\r' in escaped, "编码后不能再有分隔符：$escaped")
            assertEquals(raw, unescapeField(escaped), "读回来要和原值一致：$raw")
        }
    }
}
