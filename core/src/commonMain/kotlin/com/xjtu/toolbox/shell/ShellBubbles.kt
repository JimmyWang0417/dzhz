package com.xjtu.toolbox.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveBubbleView
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.inbox.InboxFocus
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.LocalGlassBarBackdrop
import kotlin.math.roundToInt

/** 小岱的主动气泡，连同点开、划掉之后要做的事。底栏版和侧栏版共用，各自只管定位。 */
@Composable
fun ShellProactiveBubble(
    handles: ShellHandles,
    msg: ProactiveMessage,
    maxWidth: Dp,
    pivot: TransformOrigin,
    open: (AppRoute) -> Unit,
    openAgent: () -> Unit,
) {
    ProactiveBubbleView(
        message = msg,
        maxWidth = maxWidth,
        pivot = pivot,
        // COUI 面板采的是页面内容那层
        pageBackdrop = if (handles.glassBarPresent) LocalGlassBarBackdrop.current?.asPageBackdrop() else null,
        onOpen = {
            ProactiveRules.markUseful(msg.id)
            ProactiveBubbleHost.clear()
            // 气泡说的事收纳里也有一份：点开就是看过，别让收纳的红点还挂着
            InboxStore.acknowledge(msg.inboxIds, msg.inboxCategory)
            val route = msg.openRoute
            msg.scheduleChangeHash?.let { com.xjtu.toolbox.schedule.ScheduleChangeFocus.request(it) }
            // 去收纳的气泡说的是某一条消息：落到「消息」栏并打开它，不停在待办
            if (route == AppRoute.Inbox) msg.inboxIds.firstOrNull()?.let(InboxFocus::request)
            if (route != null) {
                open(route)
            } else {
                if (msg.prompt.isNotBlank()) AgentPendingPrompt.set(msg.prompt, msg.eventSnapshot)
                openAgent()
            }
        },
        onDismiss = {
            ProactiveRules.markDismissed(msg.id)
            ProactiveBubbleHost.clear()
        },
        onTimeout = { ProactiveBubbleHost.clear() },
    )
}

/**
 * 底栏上方气泡的落点：零高度 layout 往上溢出绘制，出现时不撑高底栏、页面不跳。
 * [anchorX] 是屁岱那一格中心的根坐标：气泡尽量居中于它（夹在栏宽内）。
 * null（屁岱不在底栏上）时气泡居中。
 */
@Composable
fun BarBubbleSlot(anchorX: Float?, content: @Composable (pivot: TransformOrigin) -> Unit) {
    var hostLeft by remember { mutableFloatStateOf(0f) }
    var hostWidth by remember { mutableIntStateOf(0) }
    var bubbleWidth by remember { mutableIntStateOf(0) }
    fun leftOf(width: Int): Int? = anchorX?.let {
        (it - hostLeft - width / 2f).roundToInt().coerceIn(0, (hostWidth - width).coerceAtLeast(0))
    }
    Box(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                hostLeft = it.positionInRoot().x
                hostWidth = it.size.width
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, 0) { placeable.place(0, -placeable.height) }
            },
    ) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0))
                    val x = leftOf(placeable.width) ?: ((constraints.maxWidth - placeable.width) / 2)
                    layout(constraints.maxWidth, placeable.height) { placeable.place(x, 0) }
                }
                .onSizeChanged { bubbleWidth = it.width },
        ) {
            // 弹出的原点落在锚点（小岱球）上：横向是球在气泡里的位置，纵向在气泡底边再往下一截
            val left = leftOf(bubbleWidth)
            val pivotX = if (anchorX != null && left != null && bubbleWidth > 0) {
                ((anchorX - hostLeft - left) / bubbleWidth).coerceIn(0f, 1f)
            } else {
                0.5f
            }
            content(TransformOrigin(pivotX, 1.5f))
        }
    }
}

/** 竖向胶囊旁边的气泡，往屏幕里面长。锚点用函数传入只在这里读，免得胶囊进出时整个主界面每帧重组。 */
@Composable
fun SideBubble(
    anchor: () -> Rect?,
    overlayOrigin: () -> Offset,
    bubbleView: @Composable (ProactiveMessage, Dp, TransformOrigin) -> Unit,
) {
    val message = ProactiveBubbleHost.message ?: return
    val rect = anchor() ?: return
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize.width
    val onRight = rect.center.x > window / 2f
    val room = with(density) { (if (onRight) rect.left else window - rect.right).toDp() - 24.dp }.coerceIn(180.dp, 360.dp)
    val gap = with(density) { 8.dp.roundToPx() }
    Box(
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val origin = overlayOrigin()
                val x = if (onRight) (rect.left - origin.x).toInt() - gap - placeable.width else (rect.right - origin.x).toInt() + gap
                val y = (rect.center.y - origin.y - placeable.height / 2f).toInt()
                placeable.place(
                    x.coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0)),
                    y.coerceIn(0, (constraints.maxHeight - placeable.height).coerceAtLeast(0)),
                )
            }
        },
    ) { bubbleView(message, room, TransformOrigin(if (onRight) 1f else 0f, 0.5f)) }
}
