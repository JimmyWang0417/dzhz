// 移植自 COUI-Kit `navigation/NavigationBar.kt`（0.0.1-alpha10，MPL 2.0，见 THIRD_PARTY_NOTICES.md）：手势与松手提交规则。
//
// 和原厂不同的地方：
//   1. selectedIndex 允许 -1（当前页不属于任何一格 → 无高亮）；原厂 require 是 in items.indices。
//   2. 格子内容全由 [itemContent] 画（图标、文字、屁岱机器人、徽标）；原厂的「图标 + 文字」默认画法删了。
//   3. 格子等宽、只有图标，底下一枚药丸跟着选中项滑；原厂是图标在上文字在下、只靠颜色区分选中。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.drawSkinArt

/** 格子离胶囊边的内距，也是选中药丸离胶囊边的距离（上下左右一样，药丸和胶囊同心）。 */
private val ItemInset = 8.dp
private val ItemGap = 4.dp

/** 各端共用格子、拖动和选中动画，外层负责平台的材质和触摸取消信号。 */
@Composable
internal fun NavigationItems(
    itemCount: Int,
    selectedIndex: Int,
    dark: Boolean,
    itemContent: @Composable RowScope.(index: Int, selected: Boolean) -> Unit,
    onSelection: (Int) -> Unit,
    isCancelled: (PointerEvent) -> Boolean,
    feedback: @Composable Modifier.(MutableInteractionSource) -> Modifier = { this },
) {
    var previewSelection by remember { mutableIntStateOf(selectedIndex) }
    val currentSelection by rememberUpdatedState(selectedIndex)
    val onSelect by rememberUpdatedState(onSelection)
    LaunchedEffect(selectedIndex) { previewSelection = selectedIndex }
    val itemBounds = remember(itemCount) { mutableMapOf<Int, Rect>() }
    var menuCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // 每格的选中进度 0..1：药丸位置按它算，换格时药丸从旧格滑到新格
    val selection = key(itemCount) {
        List(itemCount) { index ->
            animateFloatAsState(if (previewSelection == index) 1f else 0f,
                spring(dampingRatio = 0.9f, stiffness = 460f), label = "navSelection")
        }
    }
    val pill = LocalSkinTone.current?.accent
        ?: if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.07f)
    val perch = AppSkins.current?.perch
    Row(
        Modifier.fillMaxSize().selectableGroup().onGloballyPositioned { menuCoordinates = it }
            .pointerInput(itemCount) {
                var active: PointerId? = null
                var pending: Int? = null
                var downItem: Int? = null
                fun hit(position: Offset): Int? = itemBounds.entries.firstOrNull { it.value.contains(position) }?.key
                fun finish(cancelled: Boolean, position: Offset?) {
                    val target = couiNavigationReleaseTarget(
                        previewSelection, pending, downItem, position?.let(::hit), cancelled,
                    )
                    if (target != null) {
                        previewSelection = target
                        onSelect(target)
                    }
                    active = null
                    pending = null
                    downItem = null
                }
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (isCancelled(event)) {
                                finish(true, null)
                                continue
                            }
                            val tracked = event.changes.firstOrNull { it.id == active }
                            val pointer = tracked?.takeIf { it.pressed }
                                ?: event.changes.firstOrNull { it.pressed }
                                ?: tracked ?: continue
                            if (active == null) {
                                downItem = hit(pointer.position)
                            } else if (pointer.pressed && pointer.position != pointer.previousPosition) {
                                hit(pointer.position)?.let { index ->
                                    if (previewSelection != index) {
                                        previewSelection = index
                                        pending = index
                                    }
                                }
                            }
                            active = pointer.id
                            if (!pointer.pressed) finish(false, pointer.position)
                            event.changes.forEach { it.consume() }
                        }
                    }
                } finally {
                    // 节点移除不等于原厂 ACTION_CANCEL, 不能在离开页面时触发导航。
                    previewSelection = currentSelection
                }
            }.drawBehind {
                val total = selection.sumOf { it.value.coerceAtLeast(0f).toDouble() }.toFloat()
                if (total < 0.01f) return@drawBehind
                val inset = ItemInset.toPx()
                val unit = (size.width - 2 * inset - ItemGap.toPx() * (itemCount - 1)) / itemCount
                // 药丸 = 各格位置按选中进度加权：两格都在半路时它正好在两格之间
                var left = 0f
                selection.forEachIndexed { index, state ->
                    left += state.value.coerceAtLeast(0f) * (inset + index * (unit + ItemGap.toPx()))
                }
                val height = size.height - 2 * inset
                drawRoundRect(pill, Offset(left / total, inset), Size(unit, height),
                    CornerRadius(height / 2), alpha = total.coerceAtMost(1f))
                // 主题的小装饰站在选中块上沿，跟着它一起滑；高度正好是选中块到胶囊边的那道缝
                if (perch != null) {
                    val w = inset * perch.aspect
                    drawSkinArt(perch, Offset(left / total + 15.dp.toPx(), 0.5.dp.toPx()), w, alpha = total.coerceAtMost(1f))
                }
            }.padding(horizontal = ItemInset),
        horizontalArrangement = Arrangement.spacedBy(ItemGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(itemCount) { index ->
            val isSelected = previewSelection == index
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                Modifier.weight(1f).height(48.dp)
                    .onGloballyPositioned { node -> menuCoordinates?.let { itemBounds[index] = it.localBoundingBoxOf(node, false) } }
                    .semantics(mergeDescendants = true) {
                        role = Role.Tab
                        selected = isSelected
                        onClick {
                            if (index != currentSelection) onSelect(index)
                            true
                        }
                    }.onKeyEvent {
                        if (it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.Spacebar)) {
                            if (index != currentSelection) onSelect(index)
                            true
                        } else false
                    }.focusable(interactionSource = interactionSource),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.fillMaxSize().feedback(interactionSource),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { itemContent(index, isSelected) }
            }
        }
    }
}

// 对应 Base 的 UP 子项 click, 再接 NavigationBarMenuView 的 pending dispatch。
internal fun couiNavigationReleaseTarget(
    preview: Int, pending: Int?, down: Int?, up: Int?, cancelled: Boolean,
): Int? {
    if (!cancelled && up != null && up != down && up != preview) return up
    if (pending != null && pending == preview) return pending
    if (!cancelled && up != null && up == down && up != preview) return up
    return null
}
