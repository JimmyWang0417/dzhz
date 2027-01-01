package com.xjtu.toolbox.harmony

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pure-KMP screen-space origin rectangle (px) passed to the native WebView overlay. */
internal data class OverlayOriginRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val cornerPx: Float = 0f,
) {
    fun sanitized(): OverlayOriginRect? {
        if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite() || !cornerPx.isFinite()) return null
        if (width <= 0f || height <= 0f) return null
        return copy(cornerPx = cornerPx.coerceAtLeast(0f))
    }

    fun toJsonObject(): JsonObject = buildJsonObject {
        put("x", x.toDouble())
        put("y", y.toDouble())
        put("width", width.toDouble())
        put("height", height.toDouble())
        put("cornerPx", cornerPx.coerceAtLeast(0f).toDouble())
    }
}
