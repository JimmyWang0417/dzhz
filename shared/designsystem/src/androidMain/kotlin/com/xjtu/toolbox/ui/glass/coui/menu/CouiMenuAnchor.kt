package com.xjtu.toolbox.ui.glass.coui.menu

import android.graphics.Rect
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntRect
import com.xjtu.toolbox.ui.overlay.ElementAnchor
import kotlin.math.roundToInt

/**
 * 菜单出现的位置。
 *
 * - [Touch]：从按下的触点长出来（原厂行为，适合设置行、长按菜单这类「点哪从哪展开」）。
 *   有同窗口的覆盖层宿主时也画在根部覆盖层里（和页面同一帧上屏），没有（对话框、底部弹窗里）才用 Popup 窗口。
 * - [FromElement]：元素本身变成菜单（顶栏圆钮）：面板从元素的可见轮廓长出来、全程盖住它，
 *   收起时缩回原位再交还。面板画在和元素同一个窗口的根部覆盖层里（见 OverlayHost），
 *   元素挂 [com.xjtu.toolbox.ui.overlay.elementAnchor]（[CouiMenuAnchor.element]），变形期间由菜单藏起来。
 *   这个窗口没有覆盖层宿主（对话框、底部弹窗里）时退回 [Touch]。
 */
enum class CouiMenuPlacement { Touch, FromElement }

/** 设置行与其菜单共用的触点锚点, 定位时再转换坐标以跟随滚动和布局变化。 */
@Stable
class CouiMenuAnchor internal constructor(private val view: View) {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var pendingTouchPosition: Offset? = null
    private var clickPosition: Offset? by mutableStateOf(null)

    /**
     * [CouiMenuPlacement.FromElement] 用的元素锚点：元素交出自己的外观、变形期间被菜单藏起来。
     * 元素外层挂 `Modifier.elementAnchor(anchor.element)`，元素组件在 `LocalElementAnchor` 下发布外观。
     */
    internal val element = ElementAnchor()

    internal val positionInWindow: Offset?
        get() {
            val position = clickPosition ?: return null
            val layout = coordinates?.takeIf { it.isAttached } ?: return null
            return layout.localToWindow(position).takeIf {
                it.isSpecified && it.x.isFinite() && it.y.isFinite()
            }
        }

    /** 锚点元素的窗口坐标矩形：[CouiMenuPlacement.FromElement] 用它定位。 */
    internal val boundsInWindow: IntRect?
        get() {
            val layout = coordinates?.takeIf { it.isAttached } ?: return null
            val bounds = layout.boundsInWindow()
            if (!bounds.width.isFinite() || !bounds.height.isFinite() || bounds.width <= 0f) return null
            return IntRect(
                bounds.left.roundToInt(), bounds.top.roundToInt(),
                bounds.right.roundToInt(), bounds.bottom.roundToInt(),
            )
        }

    internal val visibleWindowBounds: IntRect?
        get() = view.visibleWindowFrame()

    /** 从原有 onClick 调用; 键盘和无障碍点击没有触点, 使用菜单原有锚点。 */
    fun open(onOpen: () -> Unit) {
        clickPosition = pendingTouchPosition
        pendingTouchPosition = null
        onOpen()
    }
}

/**
 * 视图所在窗口此刻的可见区域（窗口坐标）：扣掉系统栏和输入法，就是 Popup 窗口能占的那块。
 * 拿不到（视图没挂上、区域为空）时为 null。
 */
internal fun View.visibleWindowFrame(): IntRect? {
    if (!isAttachedToWindow) return null
    val frame = Rect()
    getWindowVisibleDisplayFrame(frame)
    if (frame.isEmpty) return null
    val screenLocation = IntArray(2)
    val windowLocation = IntArray(2)
    getLocationOnScreen(screenLocation)
    getLocationInWindow(windowLocation)
    // 可见区域包含系统栏和 IME 避让, 必须与触点使用相同的窗口坐标。
    frame.offset(windowLocation[0] - screenLocation[0], windowLocation[1] - screenLocation[1])
    return IntRect(frame.left, frame.top, frame.right, frame.bottom)
}

@Composable
fun rememberCouiMenuAnchor(): CouiMenuAnchor {
    val view = LocalView.current
    return remember(view) { CouiMenuAnchor(view) }
}

/** 挂在触发行或其容器上, 仅观察触点, 不消费事件或替代 clickable。 */
fun Modifier.couiMenuAnchor(anchor: CouiMenuAnchor): Modifier =
    onGloballyPositioned { anchor.coordinates = it }
        .pointerInput(anchor) {
            try {
                awaitPointerEventScope {
                    var pointerId: PointerId? = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (pointerId == null) {
                            pointerId = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }?.id
                        }
                        val change = event.changes.firstOrNull { it.id == pointerId }
                        anchor.pendingTouchPosition = change?.position

                        // 子节点在 Main 阶段执行点击, Final 再清理, 防止取消手势留下旧触点。
                        awaitPointerEvent(PointerEventPass.Final)
                        if (change == null || !change.pressed) {
                            pointerId = null
                            anchor.pendingTouchPosition = null
                        }
                    }
                }
            } finally {
                anchor.pendingTouchPosition = null
            }
        }
