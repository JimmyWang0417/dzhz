package com.xjtu.toolbox.ios

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosPluginImageSizeTest {
    @Test
    fun resizeUsesTheSourcePixelCountAndIncludesTheExactLimit() {
        assertTrue(canResizeIosPluginImage(1, 1))
        assertTrue(canResizeIosPluginImage(4_096, 4_096))
        assertTrue(canResizeIosPluginImage(8_192, 2_048))
        assertFalse(canResizeIosPluginImage(4_096, 4_097))
        assertFalse(canResizeIosPluginImage(30_000, 30_000))
    }

    @Test
    fun resizeRejectsInvalidDimensionsAndIntOverflow() {
        assertFalse(canResizeIosPluginImage(0, 1))
        assertFalse(canResizeIosPluginImage(1, -1))
        assertFalse(canResizeIosPluginImage(65_536, 65_536))
        assertFalse(canResizeIosPluginImage(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
