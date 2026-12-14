package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun Modifier.frostedCardFinish(radius: Dp, fill: Color, softLight: Brush, dark: Boolean): Modifier {
    val rim = remember(dark) {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = if (dark) 0.28f else 0.85f),
            0.5f to Color.White.copy(alpha = if (dark) 0.08f else 0.25f),
            1f to Color.White.copy(alpha = if (dark) 0.16f else 0.55f),
        )
    }
    return drawWithCache {
        val r = radius.toPx().coerceAtMost(size.minDimension / 2f)
        val stroke = 0.8.dp.toPx()
        val strokeStyle = Stroke(stroke)
        onDrawBehind {
            if (fill.alpha > 0f) drawRoundRect(fill, cornerRadius = CornerRadius(r))
            drawRoundRect(softLight, cornerRadius = CornerRadius(r))
            drawRoundRect(
                brush = rim,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f)),
                cornerRadius = CornerRadius((r - stroke / 2f).coerceAtLeast(0f)),
                style = strokeStyle,
            )
        }
    }
}
