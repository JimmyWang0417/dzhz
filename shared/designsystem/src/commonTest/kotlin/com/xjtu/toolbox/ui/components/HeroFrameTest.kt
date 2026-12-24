package com.xjtu.toolbox.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeroFrameTest {
    @Test
    fun measuredHeadBecomesFractions() {
        val frame = assertNotNull(HeroFrame.of(Size(1000f, 800f), Rect(40f, 240f, 960f, 440f), fade = 200f, width = 400.dp))
        assertEquals(1.25f, frame.aspect)
        assertEquals(Rect(0.04f, 0.3f, 0.96f, 0.55f), frame.card)
        assertEquals(0.75f, frame.fadeStart, 1e-4f)
    }

    /** 很宽的窗口也照实给，裁剪框和首页才是同一个形状。 */
    @Test
    fun wideWindowKeepsItsRealShape() {
        assertEquals(6f, assertNotNull(HeroFrame.of(Size(2400f, 400f), Rect.Zero, fade = 100f, width = 2400.dp)).aspect)
    }

    @Test
    fun headWithoutCardHasNoCardArea() {
        assertTrue(assertNotNull(HeroFrame.of(Size(1000f, 800f), Rect.Zero, fade = 200f, width = 400.dp)).card.isEmpty)
    }

    @Test
    fun unmeasuredHeadIsIgnored() {
        assertNull(HeroFrame.of(Size(0f, 800f), Rect.Zero, fade = 200f, width = 0.dp))
        assertNull(HeroFrame.of(Size(1000f, 0f), Rect.Zero, fade = 200f, width = 400.dp))
    }
}
