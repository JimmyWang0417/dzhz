package com.xjtu.toolbox.ui.overlay

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.PredictiveBackHandler
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.popup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import com.xjtu.toolbox.platform.BackHandler
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/*
 * 同窗口的根部覆盖层（参考 MIUIX 的 TopLayerHost / GlassTransformPopup）。
 *
 * 为什么不用 Popup：Popup 是另一个系统窗口，和主窗口各自提交帧，系统不保证两者落在同一帧上屏。
 * 元素变成浮层时，交接那一下（元素藏、浮层出）要是分在两个窗口里，就会有一两帧两份叠着
 * （投影加重）或一份都没有（闪空）。浮层画在主窗口自己的根部，和元素同一棵树、同一次绘制，
 * 「元素藏、浮层画」在同一帧切换，这个问题就没有了。
 *
 * 宿主挂在 App 根部、所有内容（含底栏）的后面一个兄弟节点：画在一切之上，
 * 又在任何采样源（窗口采样源、顶栏采样源）之外——玻璃浮层采样时采不到自己。
 *
 * 用法：在 App 根部包一层 [OverlayHost]；要画到覆盖层的地方调用 [OverlayLayer]。
 * 内容在宿主那里组合，调用处的 CompositionLocal 原样带过去（主题、密度、排版方向、采样源……）。
 * Popup 白给的东西这里自己补：外部点击（[OverlayLayer] 的 onOutsideTap）、返回键（onBack）、
 * 无障碍（遍历分组 + 弹层语义 + 关闭动作；有交互中的层时下面的页面退出无障碍树，焦点见 [overlayInitialFocus]）、
 * 遮罩（scrim）、层级（zIndex）、不交互时触摸穿透；跟手返回见 [OverlayBackGesture]。
 */

/** 登记着的一层。字段都是状态：调用处重组时直接改，宿主那一层跟着重组。 */
internal class OverlayEntry {
    var zIndex by mutableFloatStateOf(0f)
    var interactive by mutableStateOf(false)
    var scrim: (() -> Color)? by mutableStateOf(null)
    var onOutsideTap: ((Offset) -> Unit)? by mutableStateOf(null)
    var onBack: (() -> Unit)? by mutableStateOf(null)
    var content: @Composable BoxScope.() -> Unit by mutableStateOf({})
}

/**
 * 跟手返回（预测式返回）：返回手势拖动的这一段由这一层自己演（例如往元素那边缩回去一截），
 * 而不是等松手才动。和 [OverlayLayer] 的 onBack 一起给：
 * - 手势开始 [onStarted]，拖动中 [onProgress]（0..1，系统给的进度，已带缓动）；
 * - 松手取消 [onCancelled]：弹回打开的样子；
 * - 松手确认 [onCommitted]（[velocity] 是确认前进度每秒的变化量，≥ 0），紧接着调 onBack，
 *   收起接着手势的速度往下走。直接按返回键（没有拖动）时只调 onBack，不调这几个。
 *
 * 平台不支持跟手返回（桌面、Web、Android 13 及以下）时只有 onBack。
 */
@Stable
interface OverlayBackGesture {
    fun onStarted() {}
    fun onProgress(progress: Float)
    fun onCancelled()
    fun onCommitted(velocity: Float) {}
}

/** 根部覆盖层宿主的状态：登记着的各层、宿主所在的窗口与位置。 */
@Stable
class OverlayHostState internal constructor(
    internal val window: Any,
    internal val predictiveBack: Boolean,
) {
    internal val entries = mutableStateListOf<OverlayEntry>()
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    /** 宿主左上角的窗口坐标：覆盖层里按「窗口坐标 − 它」摆放。 */
    val originInWindow: Offset
        get() = coordinates?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero

    /** 宿主（≈ 整个窗口）的尺寸。 */
    val size: IntSize
        get() = coordinates?.takeIf { it.isAttached }?.size ?: IntSize.Zero

    /**
     * 有交互中的层：挡住下面的页面、页面退出无障碍树。都不交互时触摸穿透到页面。
     * 画在根部覆盖层里的浮层（MorphSheet、MorphDialog、菜单）在交互期间为 true；
     * 根部之外的其他浮条/miuiX 页面内抽屉不算在内。
     */
    val blocking: Boolean
        get() = entries.any { it.interactive }
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHostState?> { null }

/**
 * App 根部的同窗口覆盖层宿主。[content] 是整个 App；覆盖层排在它后面（画在它上面）。
 * 必须放在窗口采样源之外（采样源包住的是 [content] 里那一层），覆盖层才不会采到自己。
 * @param predictiveBack 宿主能否向 Compose 分发返回手势进度。只分发返回事件的宿主使用平台 BackHandler。
 */
@Composable
fun OverlayHost(
    modifier: Modifier = Modifier,
    predictiveBack: Boolean = true,
    content: @Composable () -> Unit,
) {
    val window = LocalWindowInfo.current
    val state = remember(window, predictiveBack) { OverlayHostState(window, predictiveBack) }
    Box(modifier.fillMaxSize()) {
        // 有交互中的层（对话框、弹层、菜单）时，下面的页面不进无障碍树：TalkBack 只摸得到浮层，
        // 和独立窗口的对话框一样（Popup / Dialog 窗口天然如此）。只换这一层的修饰符，页面本身不重组
        Box(Modifier.fillMaxSize().then(if (state.blocking) Modifier.clearAndSetSemantics {} else Modifier)) {
            CompositionLocalProvider(LocalOverlayHost provides state, content = content)
        }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { state.coordinates = it }
                .then(if (state.entries.isEmpty()) Modifier else Modifier.passPointerThrough { !state.blocking }),
        ) {
            for (entry in state.entries) {
                key(entry) { OverlayEntryContent(entry) }
            }
        }
    }
}

/**
 * 和调用处同一个窗口的宿主；调用处在别的窗口里（对话框、底部弹窗、Popup 内）或没有宿主时为 null，
 * 调用方应退回自己的画法（例如 Popup）。
 */
@Composable
fun rememberOverlayHost(): OverlayHostState? {
    val host = LocalOverlayHost.current ?: return null
    return host.takeIf { it.window === LocalWindowInfo.current }
}

/**
 * 把 [content] 画到同窗口的根部覆盖层里（铺满整个宿主，内容自己定位，坐标见 [OverlayHostState.originInWindow]）。
 * 返回 false 表示这个窗口没有宿主，什么都没画，调用方退回自己的画法。
 *
 * @param interactive 这一层是否在交互：为真时挡住下面的页面，并处理外部点击与返回键；
 *   为假时（例如收起动画）只画不收触摸，触摸穿透到下面。
 * @param zIndex 层级，大的在上；相同时后登记的在上。
 * @param scrim 遮罩颜色（绘制阶段读，可以随动画变）；null 不画遮罩。
 * @param onOutsideTap 按在内容之外时调用（参数是覆盖层坐标），按下会被吃掉、不落到页面上。
 *   判断方式和 Popup 一样：遮罩节点是内容的兄弟、排在内容下面，只有内容没接住的按下才落到它。
 *   内容的根节点如果是铺满的、带触摸的节点，会把它挡住，那样就在内容里自己处理外部点击。
 * @param onBack 系统返回键；同时作为无障碍的「关闭」动作。只在 [interactive] 时登记，
 *   登记时机是打开的那一刻，所以优先于页面里先登记的返回处理。
 * @param backGesture 跟手返回：给了的话返回手势拖动的这一段交给它演，确认后再调 [onBack]（见 [OverlayBackGesture]）；
 *   null 时只在松手 / 按键时调 [onBack]。没有 [onBack] 时不起作用。
 */
@Composable
fun OverlayLayer(
    interactive: Boolean,
    zIndex: Float = 0f,
    scrim: (() -> Color)? = null,
    onOutsideTap: ((Offset) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    backGesture: OverlayBackGesture? = null,
    content: @Composable BoxScope.() -> Unit,
): Boolean {
    val host = rememberOverlayHost() ?: return false
    val entry = remember(host) { OverlayEntry() }
    // 内容在宿主那里组合：把调用处的 CompositionLocal 整份带过去
    val locals = currentCompositionLocalContext
    entry.zIndex = zIndex
    entry.interactive = interactive
    entry.scrim = scrim
    entry.onOutsideTap = onOutsideTap
    entry.onBack = onBack
    entry.content = {
        CompositionLocalProvider(locals) {
            // 返回键在调用处的上下文里登记（和页面自己的返回处理同一个分发器），只在交互期间组合：
            // 登记时机是打开的那一刻，排在页面里先登记的返回处理前面
            if (interactive && onBack != null) {
                if (host.predictiveBack && backGesture != null) {
                    OverlayPredictiveBack(backGesture, onBack)
                } else {
                    BackHandler { onBack() }
                }
            }
            content()
        }
    }
    DisposableEffect(host, entry) {
        host.entries.add(entry)
        onDispose { host.entries.remove(entry) }
    }
    return true
}

/**
 * 跟手返回的登记：和 [BackHandler] 同一个分发器（Android 上是 Activity 的 OnBackPressedDispatcher /
 * NavigationEvent，miuix-nav 的页面跟手返回也挂在这上面），后登记的优先。
 * 手势拖动时把进度交给 [gesture]，松手确认调 [onBack]，取消（含这一层在手势途中不再交互）调 [OverlayBackGesture.onCancelled]。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Suppress("OPT_IN_USAGE", "DEPRECATION")
@Composable
private fun OverlayPredictiveBack(gesture: OverlayBackGesture, onBack: () -> Unit) {
    val currentGesture by rememberUpdatedState(gesture)
    val currentOnBack by rememberUpdatedState(onBack)
    PredictiveBackHandler { events ->
        var started = false
        var lastProgress = 0f
        var lastMark = TimeSource.Monotonic.markNow()
        var velocity = 0f
        try {
            events.collect { event ->
                val progress = event.progress.coerceIn(0f, 1f)
                if (!started) {
                    started = true
                    lastProgress = progress
                    lastMark = TimeSource.Monotonic.markNow()
                    currentGesture.onStarted()
                } else {
                    // 进度速度：相邻两次的差分，做一点平滑（事件间隔不匀）
                    val dt = lastMark.elapsedNow().inWholeNanoseconds / 1e9f
                    if (dt > 0.001f) {
                        val instant = (progress - lastProgress) / dt
                        velocity = velocity * 0.4f + instant * 0.6f
                        lastProgress = progress
                        lastMark = TimeSource.Monotonic.markNow()
                    }
                }
                currentGesture.onProgress(progress)
            }
            if (started) currentGesture.onCommitted(velocity.coerceAtLeast(0f))
            currentOnBack()
        } catch (e: CancellationException) {
            if (started) currentGesture.onCancelled()
            throw e
        }
    }
}

/**
 * 打开时把焦点移进这块内容（对话框、弹层的面板）：键盘焦点进来，TalkBack 跟着焦点进来、读面板标题（paneTitle）；
 * 页面上原来的输入框随之失焦、收起输入法——和独立窗口的对话框一样。
 * 里面已经有东西拿着焦点（例如输入框自己请求了焦点）就不抢。[open] 变 false 时不动焦点。
 */
@Composable
fun Modifier.overlayInitialFocus(open: Boolean): Modifier {
    val requester = remember { FocusRequester() }
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        // 等这一帧排好、挂上再请求（刚组合时焦点节点还没挂到树上）
        withFrameNanos { }
        if (!inside) runCatching { requester.requestFocus() }
    }
    return this
        .focusRequester(requester)
        .onFocusChanged { inside = it.hasFocus }
        .focusable()
}

@Composable
private fun OverlayEntryContent(entry: OverlayEntry) {
    val interactive = entry.interactive
    val onBack = entry.onBack
    val onOutsideTap = entry.onOutsideTap
    val scrim = entry.scrim
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(entry.zIndex)
            .then(if (interactive) Modifier else Modifier.passPointerThrough { true })
            .semantics {
                isTraversalGroup = true
                if (interactive) {
                    popup()
                    if (onBack != null) dismiss { onBack(); true }
                }
            },
    ) {
        Spacer(
            Modifier
                .fillMaxSize()
                .then(if (scrim != null) Modifier.drawBehind { drawRect(scrim()) } else Modifier)
                .then(
                    if (interactive && onOutsideTap != null) {
                        Modifier.pointerInput(onOutsideTap) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                onOutsideTap(down.position)
                                // 这一下按住、拖动、抬起都不再交给页面
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                    } else Modifier,
                ),
        )
        entry.content(this)
    }
}

/**
 * 触摸穿透：节点本身什么都不处理；[passThrough] 为真时告诉命中测试「下面的兄弟节点也要收到这次触摸」。
 * 只影响挂着它的这个节点和它下面的兄弟节点，不影响它自己的子节点照常收触摸。
 */
private fun Modifier.passPointerThrough(passThrough: () -> Boolean): Modifier = this then PassThroughElement(passThrough)

private class PassThroughElement(val passThrough: () -> Boolean) : ModifierNodeElement<PassThroughNode>() {
    override fun create() = PassThroughNode(passThrough)
    override fun update(node: PassThroughNode) {
        node.passThrough = passThrough
    }
    override fun equals(other: Any?) = other is PassThroughElement && other.passThrough === passThrough
    override fun hashCode() = passThrough.hashCode()
}

private class PassThroughNode(var passThrough: () -> Boolean) : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit
    override fun onCancelPointerInput() = Unit
    override fun sharePointerInputWithSiblings(): Boolean = passThrough()
}
