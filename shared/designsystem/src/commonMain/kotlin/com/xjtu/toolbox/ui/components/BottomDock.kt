package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.roundToInt

/**
 * 贴在窗口底部、会被浮在上面的提示压住的输入区登记处（目前是剪贴板校园链接的底部消息条在读）。
 *
 * 消息条默认停在输入法与导航条上方；可小岱页、半屏小岱里的输入栏也停在那里，消息条就会压在输入框和
 * 发送键上（审核 #1131）。这些输入区显示期间经 [reportBottomDock] 把自己在窗口里的顶边报上来，
 * 消息条按**同一窗口**里最高的一条（顶边最靠上的）再往上让，停在输入栏上方。
 *
 * 只登记真正显示着的页面（[LocalPageVisible]）：底栏里在后台预组合的页、被压栈页盖住的主界面不报，
 * 免得别的页面上消息条也被无谓地抬高。
 */
@Stable
object BottomDock {
    private data class Entry(val window: Any, val topPx: Int)

    private val entries = mutableStateMapOf<Any, Entry>()

    internal fun report(key: Any, window: Any, topPx: Int) {
        val entry = Entry(window, topPx)
        if (entries[key] != entry) entries[key] = entry
    }

    internal fun clear(key: Any) {
        entries.remove(key)
    }

    /**
     * [window] 里登记着的输入区最高顶边（窗口坐标，px）；没有登记返回 null。
     * 在组合里读会订阅变化：输入栏长高、键盘顶起来时跟着更新。
     */
    fun topIn(window: Any?): Int? {
        if (window == null) return null
        var top: Int? = null
        for (entry in entries.values) {
            if (entry.window !== window) continue
            if (top == null || entry.topPx < top) top = entry.topPx
        }
        return top
    }
}

/**
 * 把当前节点（一条贴底的输入区，例如小岱对话的输入栏、半屏面板底部的输入栏）登记到 [BottomDock]：
 * 位置随布局变化实时更新（输入法弹出、附件让输入栏长高都会重新量）；离开组合、页面不再可见
 * （[LocalPageVisible] 为假）或 [active] 为假时撤销登记。只取节点在窗口里的顶边，节点本身画成什么样不限。
 */
@Composable
fun Modifier.reportBottomDock(active: Boolean = true): Modifier {
    val key = remember { Any() }
    val window = LocalWindowInfo.current
    val visible = active && LocalPageVisible.current.value
    // 最近一次量到的顶边（px）：页面重新可见时布局不一定再变，靠它把旧位置补报上去
    val lastTop = remember { intArrayOf(-1) }
    DisposableEffect(key, window, visible) {
        if (visible && lastTop[0] >= 0) BottomDock.report(key, window, lastTop[0])
        onDispose { BottomDock.clear(key) }
    }
    return onGloballyPositioned { coordinates ->
        if (!coordinates.isAttached) return@onGloballyPositioned
        // 节点被完全裁剪出窗口（例如把半屏面板的把手往下拖、输入栏整个移出窗口）时 boundsInWindow() 返回 Rect.Zero：
        // 那不是「顶边在 0px」，不能当成有效位置报上去（否则消息条会被抬到屏幕顶）。撤销登记、忘掉旧位置，
        // 等它重新进入窗口量到真实顶边再报。
        val bounds = coordinates.boundsInWindow()
        if (bounds.isEmpty) {
            lastTop[0] = -1
            BottomDock.clear(key)
            return@onGloballyPositioned
        }
        val top = bounds.top.roundToInt()
        lastTop[0] = top
        if (visible) BottomDock.report(key, window, top)
    }
}
