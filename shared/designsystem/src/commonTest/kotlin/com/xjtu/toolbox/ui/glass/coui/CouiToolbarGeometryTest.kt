package com.xjtu.toolbox.ui.glass.coui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CouiToolbarGeometryTest {
    private fun group(vararg ids: String) = ToolbarGroup(ids.toList(), ids.size > 1)
    private fun ToolbarItems.at(progress: Float, rtl: Boolean = false) =
        frame(order.associateWith { 44 }, spacing = 4, inset = 6, progress = progress, gap = 0f, rtl = rtl)

    @Test fun overflowKeepsRoomForTheMoreButton() {
        assertEquals(3, toolbarDirectCount(3, 140, 44, 4))
        // 四个要 188，只有 140：露两个，第三格留给「更多」
        assertEquals(2, toolbarDirectCount(4, 140, 44, 4))
        assertEquals(0, toolbarDirectCount(3, 60, 44, 4))
        assertEquals(6, toolbarDirectCount(9, 2000, 44, 4))
    }

    @Test fun restingBarHugsItsItems() {
        val frame = ToolbarItems(group("a", "b"), group("a", "b")).at(0f)
        assertEquals(6f + 44f + 4f + 44f + 6f, frame.width)
        assertEquals(6f, frame.items.getValue("a").x)
        assertEquals(54f, frame.items.getValue("b").x)
    }

    @Test fun removedItemShrinksInPlaceAndTheBarNarrows() {
        val change = ToolbarItems(group("a", "b", "c"), group("a", "c"))
        assertEquals(listOf("a", "b", "c"), change.order)
        assertTrue(change.at(0.5f).width < change.at(0f).width)
        assertEquals(0f, change.at(1f).items.getValue("b").scale)
        assertEquals(ToolbarItems(group("a", "c"), group("a", "c")).at(0f).width, change.at(1f).width)
    }

    @Test fun rightToLeftMirrorsTheOrder() {
        val frame = ToolbarItems(group("a", "b"), group("a", "b")).at(0f, rtl = true)
        assertTrue(frame.items.getValue("b").x < frame.items.getValue("a").x)
    }
}
