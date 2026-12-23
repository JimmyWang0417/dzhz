package com.xjtu.toolbox.ui.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.util.singletonState
import top.yukonga.miuix.kmp.layout.BottomSheetDefaults
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet as MiuixOverlayBottomSheet

/**
 * 此刻开着的半屏抽屉（MIUIX 的 OverlayBottomSheet / WindowBottomSheet、同窗口的 MorphSheet 这些）有几个。
 *
 * 底栏小岱球和它头顶的气泡都画在抽屉下面：抽屉一出来，气泡冒在那颗球上就被盖住、看不见了。
 * 所以有抽屉开着时，剪贴板校园链接不再走小岱气泡，改走底部消息条（它画在抽屉上面，照样看得到、点得到）；
 * 主动提醒（升学提醒这类）只有气泡这一种形态，抽屉开着时先不冒（`autoSuppressed`），关了下一轮再冒。
 * 以前只认「主页设置」一个抽屉，别的抽屉（通知来源、通知规则、收纳设置……）开着时照样冒泡，所以这里统一登记。
 *
 * 只在抽屉所属的页面真显示着时才计数（见 [TrackOpenDrawer]）：底栏别的页在后台提前落地、
 * 抽屉状态还留着时，不该影响主界面上的提醒。
 *
 * 另有两口 **自带独立窗口** 的抽屉（`WindowBottomSheet`，如「新建待办」「添加日程」）：
 * 它们盖在主窗口之上，画在主窗口里的底部消息条会被它们整个挡住。这类单独记在 [anyWindowOpen]，
 * 让监听器把提醒先留着不显示，等抽屉关了再提醒——宁可晚一拍，也不要把提醒记成「已提醒」却没人看见。
 */
object OpenDrawers {
    private var count by singletonState { mutableIntStateOf(0) }
    private var windowCount by singletonState { mutableIntStateOf(0) }

    /** 此刻至少开着一个抽屉。在组合里读会跟着开关重组。 */
    val anyOpen: Boolean get() = count > 0

    /** 此刻有自带独立窗口的抽屉开着（主窗口里的东西都画在它下面）。 */
    val anyWindowOpen: Boolean get() = windowCount > 0

    internal fun opened(separateWindow: Boolean) {
        count++
        if (separateWindow) windowCount++
    }

    internal fun closed(separateWindow: Boolean) {
        count = (count - 1).coerceAtLeast(0)
        if (separateWindow) windowCount = (windowCount - 1).coerceAtLeast(0)
    }
}

/**
 * 让 [show] 为真的这段时间算作「开着一个抽屉」。
 *
 * 页面被切走（`LocalPageVisible` 为假）时[OpenDrawers] 不再计数：抽屉本身也可能还挂着，
 * 但那不是主界面该让位的理由。重新切回来、抽屉还开着时会再登记一次。
 *
 * @param separateWindow 这个抽屉是不是另开了一个窗口（`WindowBottomSheet`）：是的话主窗口里的底部消息条
 *   也会被它挡住，监听器会把提醒留到它关了再显示。
 */
@Composable
fun TrackOpenDrawer(show: Boolean, separateWindow: Boolean = false) {
    val pageVisible = LocalPageVisible.current.value
    val tracked = show && pageVisible
    DisposableEffect(tracked, separateWindow) {
        if (tracked) OpenDrawers.opened(separateWindow)
        onDispose { if (tracked) OpenDrawers.closed(separateWindow) }
    }
}

/**
 * 底部抽屉的统一入口：参数和 MIUIX 的 `OverlayBottomSheet` 一一对应（只列调用处用到的那些），
 * 只多做一件事——在 [OpenDrawers] 里登记「开着一个抽屉」，让剪贴板提醒改走底部消息条、主动气泡先不冒。
 * 用法与直接调 MIUIX 完全一样：
 *
 * ```
 * OverlayBottomSheet(show = show, title = "通知来源", onDismissRequest = onDismiss) { … }
 * ```
 *
 * 名字沿用 MIUIX 的，调用处只换 import（`top.yukonga.miuix.kmp.overlay.OverlayBottomSheet`
 * → `com.xjtu.toolbox.ui.overlay.OverlayBottomSheet`），门槛最低、也最不容易漏掉新加的抽屉。
 */
@Composable
fun OverlayBottomSheet(
    show: Boolean,
    onDismissRequest: (() -> Unit)? = null,
    title: String? = null,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    insideMargin: DpSize? = null,
    enableWindowDim: Boolean = true,
    allowDismiss: Boolean = true,
    content: @Composable () -> Unit,
) {
    TrackOpenDrawer(show)
    MiuixOverlayBottomSheet(
        show = show,
        modifier = modifier,
        title = title,
        backgroundColor = backgroundColor ?: BottomSheetDefaults.backgroundColor(),
        enableWindowDim = enableWindowDim,
        insideMargin = insideMargin ?: BottomSheetDefaults.insideMargin,
        onDismissRequest = onDismissRequest,
        allowDismiss = allowDismiss,
        content = content,
    )
}
