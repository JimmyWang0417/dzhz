package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates

internal interface TextbookStrokePredictor {
    fun predict(event: PointerEvent, change: PointerInputChange, coordinates: LayoutCoordinates?): Offset?
    fun reset()
}

@Composable
internal expect fun rememberTextbookStrokePredictor(): TextbookStrokePredictor?

internal expect fun PointerEvent.platformStrokeCancelled(): Boolean?

internal fun PointerEvent.isTextbookStrokeCancelled(change: PointerInputChange): Boolean =
    platformStrokeCancelled() ?: (
        change.isConsumed && change.uptimeMillis == change.previousUptimeMillis &&
            change.position == change.previousPosition
    )
