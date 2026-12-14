package com.xjtu.toolbox.jiaocai1

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope

internal interface TextbookInkRenderer {
    fun draw(
        scope: DrawScope,
        kind: Jiaocai1AnnotationKind,
        points: List<Offset>,
        argb: Int,
        pressures: List<Float>,
        strokeKey: Any,
        strokeWidthPercent: Float?,
        zoom: Float,
    )
}

internal expect fun createTextbookInkRenderer(): TextbookInkRenderer?
