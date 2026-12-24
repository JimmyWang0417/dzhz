package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.MeshGradientPainter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize

@Composable
internal actual fun StaticMeshBackground(modifier: Modifier, vertexColors: List<List<Color>>) {
    val rows = vertexColors.size
    val cols = vertexColors.first().size
    val sizeState = remember { mutableStateOf(IntSize.Zero) }
    val painter = remember(vertexColors) {
        MeshGradientPainter(rows - 1, cols - 1) {
            val w = sizeState.value.width.toFloat()
            val h = sizeState.value.height.toFloat()
            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    setVertex(row, col, position = Offset(w * col / (cols - 1), h * row / (rows - 1)), color = vertexColors[row][col])
                }
            }
        }
    }
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { sizeState.value = it }
            .graphicsLayer()
            .paint(painter),
    )
}
