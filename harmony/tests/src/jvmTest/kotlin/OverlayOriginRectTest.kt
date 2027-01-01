package com.xjtu.toolbox.harmony

import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OverlayOriginRectTest {
    @Test
    fun validRectIsPreservedAndSerialized() {
        val raw = OverlayOriginRect(x = 12.5f, y = 40f, width = 180f, height = 220f, cornerPx = 24f)
        val clean = assertNotNull(raw.sanitized())
        assertEquals(raw, clean)

        val json = clean.toJsonObject()
        assertEquals(setOf("x", "y", "width", "height", "cornerPx"), json.keys)
        assertEquals(12.5, json["x"]?.jsonPrimitive?.double)
        assertEquals(40.0, json["y"]?.jsonPrimitive?.double)
        assertEquals(180.0, json["width"]?.jsonPrimitive?.double)
        assertEquals(220.0, json["height"]?.jsonPrimitive?.double)
        assertEquals(24.0, json["cornerPx"]?.jsonPrimitive?.double)
    }

    @Test
    fun negativeCornerIsClampedToZero() {
        val raw = OverlayOriginRect(x = 0f, y = 0f, width = 100f, height = 100f, cornerPx = -12f)
        val clean = assertNotNull(raw.sanitized())
        assertEquals(0f, clean.cornerPx)
        assertEquals(0.0, raw.toJsonObject()["cornerPx"]?.jsonPrimitive?.double)
    }

    @Test
    fun nonFiniteAndNonPositiveDimensionsAreRejected() {
        val invalid = listOf(
            OverlayOriginRect(Float.NaN, 0f, 100f, 100f, 0f),
            OverlayOriginRect(0f, Float.POSITIVE_INFINITY, 100f, 100f, 0f),
            OverlayOriginRect(0f, 0f, Float.NEGATIVE_INFINITY, 100f, 0f),
            OverlayOriginRect(0f, 0f, 100f, Float.NaN, 0f),
            OverlayOriginRect(0f, 0f, 100f, 100f, Float.POSITIVE_INFINITY),
            OverlayOriginRect(0f, 0f, 0f, 100f, 0f),
            OverlayOriginRect(0f, 0f, -1f, 100f, 0f),
            OverlayOriginRect(0f, 0f, 100f, 0f, 0f),
            OverlayOriginRect(0f, 0f, 100f, -5f, 0f),
        )
        for (rect in invalid) {
            assertNull(rect.sanitized(), "Expected $rect to be rejected")
        }
    }
}
