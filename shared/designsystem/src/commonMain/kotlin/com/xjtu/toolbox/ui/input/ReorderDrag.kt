package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp

/** 鼠标按下后挪出这么远才算拖。比系统的鼠标阈值（几乎为 0）大，点击时手抖一下不会变成拖动。 */
private val MouseDragSlop = 4.dp

/**
 * 等鼠标从 [down] 挪出拖动阈值，返回那一刻的变更；没挪就抬起、或位移已被别人用掉时返回 null。
 * 成立之前不消费，点击照旧归控件。只认左键，右键和中键按住移动不算拖。
 */
suspend fun AwaitPointerEventScope.awaitMouseDragStart(
    down: PointerInputChange,
    pass: PointerEventPass = PointerEventPass.Main,
): PointerInputChange? {
    if (!currentEvent.buttons.isPrimaryPressed) return null
    val slop = MouseDragSlop.toPx()
    while (true) {
        val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed || (change.isConsumed && change.positionChange() != Offset.Zero)) return null
        if ((change.position - down.position).getDistance() > slop) return change
    }
}

/** 列表排序的拖动：手指要先长按，指针档下鼠标按住就能拖。[pointer] 传 `LocalInputProfile.current.isPointer`。 */
suspend fun PointerInputScope.detectReorderDragGestures(
    pointer: Boolean,
    onDragStart: () -> Unit,
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    if (!pointer) {
        return detectDragGesturesAfterLongPress({ onDragStart() }, onDragEnd, onDragCancel, onDrag)
    }
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = if (down.type == PointerType.Mouse) awaitMouseDragStart(down) else awaitLongPressOrCancellation(down.id)
        if (start == null) return@awaitEachGesture
        onDragStart()
        start.consume()
        onDrag(start, start.position - down.position)
        if (drag(start.id) { onDrag(it, it.positionChange()); it.consume() }) onDragEnd() else onDragCancel()
    }
}
