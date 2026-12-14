package com.xjtu.toolbox.jiaocai1

import android.graphics.Matrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.InProgressStroke
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke

internal actual fun createTextbookInkRenderer(): TextbookInkRenderer? = try {
    AndroidTextbookInkRenderer()
} catch (_: LinkageError) {
    null
}

private class AndroidTextbookInkRenderer : TextbookInkRenderer {
    private val renderer = CanvasStrokeRenderer.create()
    private val transform = Matrix()
    private val finished = android.util.LruCache<String, Stroke>(JIAOCAI_MAX_ANNOTATIONS)
    private val live = InProgressStroke()
    private val batch = MutableStrokeInputBatch()
    private val empty = MutableStrokeInputBatch()
    private var liveKey: Any? = null
    private var liveCount = 0
    private var liveFirst: Offset? = null
    private var liveLast: Offset? = null
    private var pageSize = Size.Zero

    override fun draw(
        scope: DrawScope,
        kind: Jiaocai1AnnotationKind,
        points: List<Offset>,
        argb: Int,
        pressures: List<Float>,
        strokeKey: Any,
        strokeWidthPercent: Float?,
        zoom: Float,
    ) {
        if (pageSize != scope.size) {
            pageSize = scope.size
            finished.evictAll()
            liveKey = null
        }
        scope.drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            // The Compose graphics layer applies the zoom outside the canvas. Ink needs its
            // scale to size edge antialiasing in screen pixels. Translation does not affect it.
            transform.setScale(zoom, zoom)
            if (strokeKey is String) {
                val stroke = finished[strokeKey] ?: run {
                    fillBatch(points, pressures, 0)
                    Stroke(brush(kind, argb, strokeWidthPercent), batch).also { finished.put(strokeKey, it) }
                }
                renderer.draw(native, stroke, transform)
            } else {
                // A long stroke can be resampled by the reader to bound storage.
                if (liveKey !== strokeKey || liveCount > points.size ||
                    liveFirst != points.first() || (liveCount > 0 && liveLast != points[liveCount - 1])) {
                    live.clear()
                    live.start(brush(kind, argb, strokeWidthPercent))
                    liveKey = strokeKey
                    liveCount = 0
                    liveFirst = points.first()
                }
                if (liveCount < points.size) {
                    fillBatch(points, pressures, liveCount)
                    live.enqueueInputs(batch, empty)
                    liveCount = points.size
                    liveLast = points.last()
                    live.updateShape((liveCount - 1L) * 8)
                }
                renderer.draw(native, live, transform)
            }
        }
    }

    private fun fillBatch(points: List<Offset>, pressures: List<Float>, start: Int) {
        batch.clear()
        for (index in start until points.size) {
            val position = renderedPagePoint(points[index], pageSize)
            batch.add(InputToolType.STYLUS, position.x, position.y, index * 8L, pressure = pressures.getOrElse(index) { 0.5f })
        }
    }

    private fun brush(kind: Jiaocai1AnnotationKind, argb: Int, strokeWidthPercent: Float?): Brush {
        val highlighter = kind == Jiaocai1AnnotationKind.Highlighter
        val size = pageSize.minDimension * kind.strokeWidthFraction(strokeWidthPercent)
        return Brush.createWithColorIntArgb(
            if (highlighter) StockBrushes.highlighter() else StockBrushes.pressurePen(),
            if (highlighter) (argb and 0x00FFFFFF) or 0x66000000 else argb,
            size,
            epsilon = minOf(0.075f, size * 0.1f),
        )
    }
}
