package com.xjtu.toolbox.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 编辑态的拖拽手势层，挂成**页面根 Box 自己的修饰符**（祖先，不是盖在上面的兄弟覆盖层——
 * 兄弟覆盖层带 pointerInput 会独占命中路径，把下面的滚动列 / 顶栏 / 卡片全挡掉）。
 *
 * 四个关键决定：
 *
 * 1. **缩放「按住就能拖」，移动与组排序「长按拿起再拖」。** 两种起手方式不一样，因为手指
 *    落在卡片上时有两种意图：划过是想滚页面、按住是想搬走它。缩放把手是右下角一小块热区，
 *    落在那里几乎只有一个意图（改大小），所以按下越过 slop 就起手；卡片体与组排序把手则先
 *    等长按（[awaitGrabOrCancellation]）——长按成立之前**一个事件都不消费**，普通上下滑
 *    因此照常交给下面的滚动列；长按一旦成立立刻吃掉后续事件，滚动列再也插不进来。
 *    两种方式都在 down 那一刻、在 `PointerEventPass.Initial` 上自己判定归属：这一层是滚动列的
 *    **祖先**，Initial pass 又是祖先先看到，所以「这一下归拖拽还是归滚动」一次定死。
 *    用官方 `detectDragGestures` 系列做不到这点：它们要等 touch slop，而 slop 判定会「发现
 *    变更已被别人消费过就取消」，偏偏滚动列就在这条路径上。
 *
 * 2. **slop / 长按之后才起手**：手指没真的动（或没按够时长）就不算拖，于是「点一下卡片」
 *    不会被当成拖拽（编辑态里卡片自己没有点击手势，但移除按钮那条热区走 Pass，不受影响）。
 *
 * 3. **坐标在起手那一刻现场问，不用缓存值**。组区左上角由
 *    `rootCoords.localPositionOf(boardCoords, Offset.Zero)` 现算——`LayoutCoordinates` 是
 *    活对象，读的时候就是当前值。之前把 `onGloballyPositioned` 回填的 Offset 存进 session 当
 *    基准，页面一滚动它就过期，命中全落空（「按住没反应」就是这个原因）。
 *
 * 4. **放行的落点一个事件都不碰**：移除按钮 / 删除组 / 添加 / 组名 / 空白都是
 *    [HomeHit.Pass]，down 原样留给下层点击节点与滚动。
 *
 * 编辑态里想**滚动页面**就从这些地方起手：组间空隙、网格里的空格、组标题行（把手右侧）、
 * 头卡与刊头、页面空白——它们全是 [HomeHit.Pass]；从卡片体上滑也行，只要别先按够长按时长。
 * 拖到屏幕上下边缘时有自动滚动兜底。
 */
@Composable
internal fun Modifier.homeDragLayer(
    session: HomeDragSession,
    /** 起手快照推出的几何表：命中测试的唯一依据。 */
    geometry: () -> HomeBoardGeometry,
    /** 缩放把手热区边长（px）。 */
    handlePx: Float,
    /** 移除按钮热区边长（px）。 */
    removePx: Float,
    /** 现在是不是编辑态。常规态只认「长按卡片」这一种起手。 */
    editing: () -> Boolean = { true },
    /** 页面根局部坐标里 y 小于它的按下不归拖拽层（顶栏那一带）。 */
    passAbove: () -> Float = { 0f },
    /**
     * 常规态长按成立：手指底下是卡片就进编辑态并返回它，这一下接着当拖拽用；不是卡片返回 null，放行。
     */
    idleGrab: (viewport: Offset) -> HomeHit? = { null },
    /** 进编辑态后版面摆好了没有：摆好才起手，否则拿旧版面算落点会偏。 */
    grabReady: () -> Boolean = { true },
    /** 命中拖拽目标：这一场开始。[viewport] 是页面根局部坐标。 */
    onDown: (hit: HomeHit, viewport: Offset) -> Unit,
    /** 长按「拿起」成立（只有移动卡片 / 组排序走这条）：给一次触感反馈。 */
    onPickUp: () -> Unit = {},
    /** 手指移动：[viewport] 是页面根局部坐标。 */
    onMove: (viewport: Offset) -> Unit,
    onUp: () -> Unit,
    onCancel: () -> Unit,
): Modifier {
    // 手势协程只启动一次，但回调每次重组都是新的——经 rememberUpdatedState 读最新值
    val currentGeometry by rememberUpdatedState(geometry)
    val currentHandlePx by rememberUpdatedState(handlePx)
    val currentRemovePx by rememberUpdatedState(removePx)
    val currentOnDown by rememberUpdatedState(onDown)
    val currentOnPickUp by rememberUpdatedState(onPickUp)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnUp by rememberUpdatedState(onUp)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentEditing by rememberUpdatedState(editing)
    val currentPassAbove by rememberUpdatedState(passAbove)
    val currentIdleGrab by rememberUpdatedState(idleGrab)
    val currentGrabReady by rememberUpdatedState(grabReady)

    return this.pointerInput("homeDragLayer") {
        awaitEachGesture {
            // 这里**不**要求「没被别人消费」：我们在 Initial pass 上是最先看到 down 的，
            // 而且下面还要用消费与否来决定这一下归谁
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)

            // 已经有别的拖拽在跑（多指）：绝不顶掉它，整场放行
            if (session.active) return@awaitEachGesture
            if (down.position.y < currentPassAbove()) return@awaitEachGesture

            if (!currentEditing()) {
                // 常规态：长按卡片直接拿起来挪位置（不进编辑态，和系统桌面拿起图标一样）。
                // 长按成立之前不消费，点按、滑动照旧归卡片和页面
                val press = awaitGrabOrCancellation(down.id) ?: return@awaitEachGesture
                val grab = currentIdleGrab(press.position)
                if (grab == null) return@awaitEachGesture
                currentOnPickUp()
                press.consume()
                // 长按成立的这一刻就拿起，不等版面：进编辑态的版面变化是连续的（整页缩放按实测比例换算、
                // 标题区按进度折算进几何表），起手用的又是卡片此刻在屏幕上的位置，所以不会跳
                session.refreshBoardFromCoordinates()
                currentOnDown(grab, press.position)
                var finished = false
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial)
                            .changes.firstOrNull { it.id == press.id } ?: break
                        if (!change.pressed) {
                            finished = true
                            currentOnUp()
                            break
                        }
                        currentOnMove(change.position)
                        change.consume()
                    }
                } finally {
                    if (!finished) currentOnCancel()
                }
                return@awaitEachGesture
            }

            // ← 现场把组区原点刷成"此刻"的值（不用任何回填缓存）
            session.refreshBoardFromCoordinates()
            val hit = currentGeometry().hit(
                session.toBoard(down.position),
                currentHandlePx,
                currentRemovePx,
            )
            // 不归拖拽管的落点：down 留给人家的点击节点 / 滚动列
            if (hit is HomeHit.Pass) return@awaitEachGesture

            // 缩放把手 = 按住就能拖；卡片体与组排序把手 = 先长按拿起（见类头第 1 条）
            val pressToDrag = hit is HomeHit.Resize
            var started = false
            var finished = false
            try {
                if (pressToDrag) {
                    // 先吃掉 down，滚动列就再也拿不到它
                    down.consume()
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial)
                            .changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            // 抬手：只有真的拖起来过才结算（没到 slop 就是一次点击）
                            if (started) {
                                finished = true
                                currentOnUp()
                            }
                            break
                        }
                        if (!started) {
                            if ((change.position - down.position).getDistance() > slop) {
                                started = true
                                // 起手位置用**此刻**的手指位置：grab 按它算，幽灵块正好在手指下
                                currentOnDown(hit, change.position)
                            }
                        } else {
                            currentOnMove(change.position)
                        }
                        change.consume()
                    }
                } else {
                    // 长按之前一个事件都不消费：普通上下滑照常归页面滚动。
                    // 长按没成立（抬手 / 滑过了 slop / 被下层消费）就是这一下与我们无关。
                    val press = awaitGrabOrCancellation(down.id) ?: return@awaitEachGesture
                    currentOnPickUp()
                    started = true
                    currentOnDown(hit, press.position)
                    press.consume()
                    // 拿起之后的每一帧都在 Initial pass 上吃掉：这一层是滚动列的祖先，
                    // 先于它看到事件，手指再快也不会被滚动列抢走
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial)
                            .changes.firstOrNull { it.id == press.id } ?: break
                        if (!change.pressed) {
                            finished = true
                            currentOnUp()
                            break
                        }
                        currentOnMove(change.position)
                        change.consume()
                    }
                }
            } finally {
                // 手势被系统抢走 / 组合被销毁：整场作废（拖动中从不写草稿，清会话即可）
                if (started && !finished) currentOnCancel()
            }
        }
    }
}

/**
 * 等「拿起」的长按：按住够久返回这根手指最近的一次变更，否则 null。
 *
 * 取消条件：抬手、出界、手指挪出 touch slop（那是想滚页面，同 Launcher3 CheckLongPressHelper）、
 * **位移**被下层消费、第二根手指落下（那是捏合）。时长就是系统长按时长。
 *
 * 不能直接用官方 `awaitLongPressOrCancellation`：它见到任何被消费的变更就取消，而常规态的卡片
 * 是可点的，按下那一下当场就被卡片自己消费了——于是这里永远等不到长按，进编辑态的是卡片自己的
 * 长按回调，手势层没接上手，卡片也就不跟手。按下被消费不算数，只有位移被消费才是「归别人了」。
 */
private suspend fun AwaitPointerEventScope.awaitGrabOrCancellation(pointerId: PointerId): PointerInputChange? {
    var latest = currentEvent.changes.firstOrNull { it.id == pointerId && it.pressed } ?: return null
    val timeout = viewConfiguration.longPressTimeoutMillis
    val origin = latest.position
    val slop = viewConfiguration.touchSlop
    try {
        withTimeout(timeout) {
            var cancelled = false
            while (!cancelled) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == pointerId }
                // 「归别人了」= 一次真的位移被消费；按下、原地不动的事件被消费不算
                fun taken(c: PointerInputChange) = c.isConsumed && c.positionChanged()
                if (change == null || !change.pressed || event.changes.count { it.pressed } > 1 ||
                    (change.position - origin).getDistance() > slop ||
                    event.changes.any { taken(it) || it.isOutOfBounds(size, extendedTouchPadding) }
                ) {
                    cancelled = true
                } else if (awaitPointerEvent(PointerEventPass.Final).changes.any { taken(it) }) {
                    // 滚动列在 Main 之后才消费位移：同一个事件的 Final pass 上再看一眼
                    cancelled = true
                } else {
                    latest = change
                }
            }
        }
    } catch (_: PointerEventTimeoutCancellationException) {
        return latest
    }
    return null
}

/**
 * 捏合最多把整页缩到这么小（比编辑态 [EDIT_BOARD_SCALE] 再小一截），松手弹回编辑态。
 * 捏合进度的单位是「编辑态缩了多少」：1 = 正好缩到编辑态那么小。
 */
private const val PINCH_MIN_SCALE = 0.86f

/** 松手时进度不到这里就弹回（缩了编辑态幅度的六成）。 */
private const val PINCH_COMMIT = 0.6f

/** 进度每毫秒涨这么多算「甩」，不到阈值也进：同 PinchToOverviewListener.FLING_VELOCITY。 */
private const val PINCH_FLING = 0.006f

/**
 * 常规态双指向内捏 = 进编辑态，进度跟手（做法同 Launcher3 7.1 的 PinchToOverviewListener）。
 *
 * 指距收拢超过两倍 touch slop（同 `ScaleGestureDetector` 的 span slop）才算捏合成立；成立之前
 * 不消费，单指手势与滚动不受影响，成立之后每个事件都在 Initial pass 吃掉，滚动列插不进来。
 * 进度按收拢的指距线性换算，逐事件经 [onProgress] 给出；抬手（或多出第三根手指）时经 [onEnd]
 * 交代结果：进不进、此刻进度、松手时进度的速度（每秒，向编辑态为正），余下那段由弹簧带着它走完。
 */
@Composable
internal fun Modifier.pinchInToEdit(
    enabled: Boolean,
    /** 第二根手指落下（还不知道是不是捏合）：让页面趁画面静止先把编辑态备好。 */
    onArm: () -> Unit,
    /** 手指都抬起了也没捏成：撤掉 [onArm] 备下的。捏成了走 [onEnd]，不再调它。 */
    onDisarm: () -> Unit,
    onProgress: (Float) -> Unit,
    onEnd: (commit: Boolean, progress: Float, velocity: Float) -> Unit,
): Modifier {
    val currentOnArm by rememberUpdatedState(onArm)
    val currentOnDisarm by rememberUpdatedState(onDisarm)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnEnd by rememberUpdatedState(onEnd)
    if (!enabled) return this
    return pointerInput("pinchInToEdit") {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val spanSlop = viewConfiguration.touchSlop * 2
            var start = 0f
            var started = false
            var armed = false
            var progress = 0f
            var velocity = 0f
            var lastTime = 0L
            var fingersDown = true
            // null = 还没交代结果；被系统抢走时在 finally 里按弹回交代
            var commit: Boolean? = null
            try {
                while (commit == null) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    fingersDown = pressed.isNotEmpty()
                    if (started) event.changes.forEach { it.consume() }
                    if (pressed.size != 2) {
                        if (started) {
                            // 抬手按进度或速度定；多出第三根手指一律弹回
                            commit = pressed.size < 2 && (progress >= PINCH_COMMIT || velocity >= PINCH_FLING)
                        } else if (pressed.isEmpty()) {
                            return@awaitEachGesture
                        } else {
                            start = 0f
                        }
                        continue
                    }
                    val span = (pressed[0].position - pressed[1].position).getDistance()
                    if (start == 0f) {
                        start = span
                        if (!armed) {
                            armed = true
                            currentOnArm()
                        }
                        continue
                    }
                    if (!started) {
                        if (start - span <= spanSlop) continue
                        started = true
                        // 从成立这一刻重新起算，进度从 0 开始、不跳
                        start = span
                        lastTime = pressed[0].uptimeMillis
                        event.changes.forEach { it.consume() }
                    }
                    // 起手时整页的缩放就是指距的比例（合拢几成缩几成），越往里越费劲，平滑地贴向最小值：
                    // 一条指数曲线，起点斜率为 1，中途没有拐点
                    val room = 1f - PINCH_MIN_SCALE
                    val shown = 1f - room * (1f - kotlin.math.exp(-(1f - span / start).coerceAtLeast(0f) / room))
                    val now = ((1f - shown) / (1f - EDIT_BOARD_SCALE)).coerceAtLeast(0f)
                    val time = pressed[0].uptimeMillis
                    if (time > lastTime) {
                        velocity = (now - progress) / (time - lastTime)
                        lastTime = time
                    }
                    progress = now
                    currentOnProgress(progress)
                }
            } finally {
                if (started) {
                    currentOnEnd(commit == true, progress, (velocity * 1000f).coerceIn(-8f, 8f))
                } else if (armed) {
                    currentOnDisarm()
                }
            }
            // 结果已定但手指还在屏上：余下的事件照样吃掉，别让页面跟着滚
            while (fingersDown) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                fingersDown = event.changes.any { it.pressed }
            }
        }
    }
}
