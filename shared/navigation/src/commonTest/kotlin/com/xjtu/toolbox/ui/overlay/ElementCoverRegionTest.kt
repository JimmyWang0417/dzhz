package com.xjtu.toolbox.ui.overlay

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 接手方只接手元素的一块（[ElementCover.region]）：藏不藏、藏哪一块都读同一份状态。 */
class ElementCoverRegionTest {

    private val region = Rect(0f, 600f, 1080f, 2200f)

    @Test
    fun `只接手一块时元素藏着的就是那一块，不再整块透明`() {
        val anchor = ElementAnchor()
        var active = true
        anchor.cover = ElementCover(active = { active }, region = { region })
        assertTrue(anchor.hidden)
        assertEquals(region, anchor.hiddenRegionInWindow)
        // 接手方停画的同一帧，元素整块回来
        active = false
        assertFalse(anchor.hidden)
        assertNull(anchor.hiddenRegionInWindow)
    }

    @Test
    fun `区域给 null 时整块藏起来（和不带区域的老用法一样）`() {
        val anchor = ElementAnchor()
        anchor.cover = ElementCover(active = { true }, region = { null })
        assertTrue(anchor.hidden)
        assertNull(anchor.hiddenRegionInWindow)
        val legacy = ElementAnchor()
        legacy.cover = ElementCover(active = { true })
        assertTrue(legacy.hidden)
        assertNull(legacy.hiddenRegionInWindow)
    }

    @Test
    fun `区域随接手方的状态逐帧变化`() {
        val anchor = ElementAnchor()
        var clip: Rect? = region
        anchor.cover = ElementCover(active = { true }, region = { clip })
        assertEquals(region, anchor.hiddenRegionInWindow)
        clip = Rect(0f, 300f, 1080f, 2400f)
        assertEquals(clip, anchor.hiddenRegionInWindow)
        clip = null
        assertNull(anchor.hiddenRegionInWindow)
        assertTrue(anchor.hidden)
    }
}
