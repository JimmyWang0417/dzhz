package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Indication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize

/**
 * `combinedClickable` 的全 App 版本：指针档下点右键等于长按（[onLongClick]）。
 * 其余行为、参数与原版一致；触屏档就是原版。
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.appCombinedClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = combinedClickable(
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
    onLongClickLabel = onLongClickLabel,
    onLongClick = onLongClick,
    onDoubleClick = onDoubleClick,
    onClick = onClick,
).secondaryAsLongClick(enabled, onLongClick)

/** 同上，自带 [interactionSource] 与 [indication]。 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.appCombinedClickable(
    interactionSource: MutableInteractionSource?,
    indication: Indication?,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = combinedClickable(
    interactionSource = interactionSource,
    indication = indication,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
    onLongClickLabel = onLongClickLabel,
    onLongClick = onLongClick,
    onDoubleClick = onDoubleClick,
    onClick = onClick,
).secondaryAsLongClick(enabled, onLongClick)

private fun Modifier.secondaryAsLongClick(enabled: Boolean, onLongClick: (() -> Unit)?): Modifier =
    if (onLongClick == null) this else onSecondaryClick(enabled) { onLongClick() }

/**
 * 指针档下的右键点击，[onClick] 的参数是点击处（本节点坐标）。触屏档不响应。
 * 嵌套时最里面的一层接走，外层收不到。抬起时才触发：菜单若在按下时弹出，随后的抬起会落到菜单上。
 */
fun Modifier.onSecondaryClick(enabled: Boolean = true, onClick: (Offset) -> Unit): Modifier =
    this then SecondaryClickElement(enabled, onClick)

private data class SecondaryClickElement(
    val enabled: Boolean,
    val onClick: (Offset) -> Unit,
) : ModifierNodeElement<SecondaryClickNode>() {
    override fun create() = SecondaryClickNode(enabled, onClick)

    override fun update(node: SecondaryClickNode) {
        node.enabled = enabled
        node.onClick = onClick
        if (!enabled) node.onCancelPointerInput()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "onSecondaryClick"
        properties["enabled"] = enabled
    }
}

private class SecondaryClickNode(
    var enabled: Boolean,
    var onClick: (Offset) -> Unit,
) : Modifier.Node(), PointerInputModifierNode, CompositionLocalConsumerModifierNode {
    private var pressed = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Main || !enabled || !currentValueOf(LocalInputProfile).isPointer) return
        val change = pointerEvent.changes.firstOrNull() ?: return
        when (pointerEvent.type) {
            PointerEventType.Press -> if (pointerEvent.buttons.isSecondaryPressed && !change.isConsumed) {
                pressed = true
                change.consume()
            } else {
                // 右键按着又按了别的键：不算一次右键点击
                pressed = false
            }
            PointerEventType.Release -> if (pressed && !pointerEvent.buttons.isSecondaryPressed) {
                pressed = false
                val p = change.position
                val inside = p.x >= 0f && p.y >= 0f && p.x < bounds.width && p.y < bounds.height
                if (inside && !change.isConsumed) {
                    change.consume()
                    onClick(p)
                }
            }
            PointerEventType.Exit -> pressed = false
        }
    }

    override fun onCancelPointerInput() {
        pressed = false
    }
}
