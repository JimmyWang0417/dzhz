package com.xjtu.toolbox.agent

import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.BubbleTail
import io.github.dzhz.ui.overlay.DockSheetState
import io.github.dzhz.ui.overlay.DockSheet
import io.github.dzhz.ui.overlay.DockDetent
import io.github.dzhz.ui.feedback.BubbleHost
import io.github.dzhz.ui.feedback.Bubble
import androidx.compose.ui.unit.DpSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 这张卡片开着多少、在哪一档。每个窗口一份，挂在小岱的舞台上。卡片本身是组件库的 `DockSheet`，这里管小岱怎么踩在上面。 */
@Stable
class PidaiPanelState {
    /** 卡片长到几成、哪一档、上沿在哪。 */
    val sheet = DockSheetState()

    val agent = AgentPanelState { sheet.isBar }

    /** 小岱跳起来（或从边上掉下来）到踩出这张卡片，走了几成：0 还在原处，1 踩住了。 */
    val fly = Animatable(0f)

    /** 连戳时翻到卡片后面几成：1 是整只掉下去，负数是蹦起来。 */
    val tumble = Animatable(0f)

    /** 小岱刚说的一句话，从它身上冒出来，过几秒自己收。 */
    var whisper: String? by mutableStateOf(null)

    /** 收完之后复位，下次打开又是一条输入栏。卡片收完就离开组合了，所以由外面调。 */
    suspend fun reset() {
        agent.focusRequested = false
        agent.keepDraft = false
        whisper = null
        tumble.snapTo(0f)
        // 卡片没长出来就收起的，组件库来不及复位档位
        sheet.moveTo(DockDetent.Bar)
    }

    /** 翻到卡片后面，过一会儿自己蹦上来。 */
    suspend fun fallOver() {
        try {
            tumble.animateTo(-0.22f, tween(110, easing = LinearOutSlowInEasing))
            tumble.animateTo(1f, tween(210, easing = FastOutLinearInEasing))
            delay(260)
            tumble.animateTo(-0.28f, tween(200, easing = LinearOutSlowInEasing))
            tumble.animateTo(0f, tween(130, easing = FastOutLinearInEasing))
        } finally {
            withContext(NonCancellable) { tumble.snapTo(0f) }
        }
    }
}

/**
 * 小岱的输入框和回答窗：同一张卡片，是小岱踩出来的。主界面上它蹦起来踩在底栏（[dock]）上，底栏一沉、弹开成一条
 * 输入栏；没有底栏的地方（[dock] 为 null）它从边上掉到屏幕底下，在落脚的地方砸出一条。踩住的那一刻才叫键盘，不然键盘先上来会把落脚的地方盖住。
 * 发出去以后长成弹窗（铺满宽、贴着屏幕底），再往上拉铺满。打开时页面压暗；点外面、按返回、往下拽都收回去。
 *
 * [figure] 是这只小岱：从 [figureOrigin] 出发，之后一直踩着卡片上沿，靠左还是靠右由 [onLeft] 定，卡片顶到屏幕上沿时隐去。
 * [figureOrigin] 为 null 时它没有地方可回：打开时从卡片后面探出来，收起时随卡片落到后面。
 * 位置都是窗口坐标，在布局阶段读。[onTakeOff]、[onLand] 是起跳和踩住的那一刻。[still] 为真时（朴素图标）没有这一段。
 * [floor] 是这次最矮能收到哪一档。
 */
@Composable
fun PidaiInputPanel(
    state: PidaiPanelState,
    visible: Boolean,
    dock: ElementAnchor?,
    figureOrigin: (() -> Rect?)?,
    figure: @Composable (room: () -> Float) -> Unit,
    onDismiss: () -> Unit,
    onLeft: Boolean = false,
    still: Boolean = false,
    onTakeOff: () -> Unit = {},
    onLand: () -> Unit = {},
    floor: DockDetent = DockDetent.Bar,
    content: @Composable () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val sheet = state.sheet
    LaunchedEffect(visible) {
        if (visible) return@LaunchedEffect
        if (dock == null && figureOrigin != null && sheet.open.value > 0f) {
            // 从边上来的跳回边上
            state.fly.animateTo(0f, tween(BACK_MS, easing = LinearEasing))
        } else {
            // 别的就地站着，跟着卡片收完才算回到原处；卡片还没长出来的直接回去
            sheet.awaitClosed()
            state.fly.snapTo(0f)
        }
    }
    LaunchedEffect(state.whisper) {
        if (state.whisper == null) return@LaunchedEffect
        delay(WHISPER_MS)
        state.whisper = null
    }
    SideEffect {
        state.agent.expand = { full ->
            val to = if (full) DockDetent.Full else DockDetent.Half
            // 展开是要看内容，键盘先让开
            keyboard?.hide()
            if (sheet.target < to) scope.launch { sheet.moveTo(to) }
        }
    }

    val density = LocalDensity.current
    val status = WindowInsets.statusBars
    val gap = with(density) { 8.dp.toPx() }
    val perch = with(density) { PERCH_BOX.toPx() }
    DockSheet(
        sheet, visible, onDismiss, dock,
        barHeight = { state.agent.composerHeight.toFloat() },
        floor = floor, pinned = state.agent.pinned,
        // 砸出来的那一条从落脚的地方开始，比小岱略宽
        spot = DpSize(PERCH_BOX + 16.dp, 52.dp), spotAtStart = onLeft,
        beforeOpen = if (still || figureOrigin == null) null else {
            {
                onTakeOff()
                state.fly.animateTo(1f, tween(if (dock == null) DROP_MS else HOP_MS, easing = LinearEasing))
            }
        },
        onOpen = {
            // 收到一半又点开、朴素图标、从卡片后面出来的：没有跳这一段，直接站上去
            if (state.fly.value < 1f) scope.launch { state.fly.animateTo(1f, tween(if (still || figureOrigin == null) 0 else 160)) }
            onLand()
        },
        above = {
            // 小岱站在卡片上沿；往上没地方站了就隐去
            val room: () -> Float = { ((sheet.top - status.getTop(density)) / perch * 2f - 1f).coerceIn(0f, 1f) }
            // 没有地方可回时藏在卡片后面几成：跟着卡片长起来露出，卡片淡掉之前藏严
            val sunk: () -> Float = { if (figureOrigin?.invoke() != null) 0f else 1f - ((sheet.open.value - 0.45f) / 0.5f).coerceIn(0f, 1f) }
            val drop: () -> Float = { sunk().let { if (it > 0f) maxOf(it, state.tumble.value) else state.tumble.value } }
            Layout({
                Box(
                    // 翻到卡片后面时，卡片上沿以下的不画
                    Modifier.drawWithContent {
                        if (drop() <= 0f) drawContent()
                        else clipRect(left = -size.width, top = -size.height * 2, right = size.width * 2, bottom = size.height) { this@drawWithContent.drawContent() }
                    }.graphicsLayer { translationY = drop() * size.height * 1.3f },
                ) { figure(room) }
            }) { measurables, constraints ->
                val placeable = measurables.single().measure(Constraints())
                val p = sheet.open.value
                val from = sheet.origin
                val end = sheet.settled
                fun standOn(left: Float, right: Float, top: Float) = Offset(if (onLeft) left + gap else right - gap - placeable.width, top - placeable.height)
                val start = standOn(from.left, from.right, from.top)
                val stand = standOn(lerp(from.left, end.left, p), lerp(from.right, end.right, p), sheet.top)
                val at = figureOrigin?.invoke()?.topLeft?.let { home ->
                    // 踩住之后一直踩着卡片上沿走；在底栏上时和站位差的那一点路上补齐
                    val off = if (dock == null) Offset.Zero else home - start
                    val ground = stand + off * (1f - p)
                    // 踩住之前：横向匀速、竖向越掉越快，叠一道小抛物线
                    val t = state.fly.value
                    Offset(lerp(home.x, ground.x, t), lerp(home.y, ground.y, t * t) - HOP.toPx() * PidaiMotion.hopArc(t))
                } ?: stand
                layout(constraints.maxWidth, constraints.maxHeight) { if (sunk() < 1f) placeable.place(at.x.roundToInt(), at.y.roundToInt()) }
            }
            PidaiSpeech(
                text = state.whisper.takeIf { sheet.open.value > 0.6f && visible },
                onLeft = onLeft,
                modifier = Modifier
                    .graphicsLayer { alpha = room() }
                    .layout { measurable, constraints ->
                        // 挨着它的头，不盖住它也不出卡片的边
                        val beside = perch + 2 * gap
                        val r = sheet.settled
                        val placeable = measurable.measure(Constraints(maxWidth = (r.width - beside - gap).roundToInt().coerceAtLeast(0)))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val x = if (onLeft) r.left + beside else r.right - beside - placeable.width
                            placeable.place(x.roundToInt(), (sheet.top - 2 * gap - placeable.height).roundToInt())
                        }
                    },
            )
        },
    ) { CompositionLocalProvider(LocalAgentPanel provides state.agent) { content() } }
}

/** 小岱说的话：贴着它冒出来的一个小气泡，尖角朝着它。不拦点按。 */
@Composable
private fun PidaiSpeech(text: String?, onLeft: Boolean, modifier: Modifier) {
    // 收起的那一段还得显示原来那句
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val tail = if (onLeft) BubbleTail.BottomStart else BubbleTail.BottomEnd
    BubbleHost(text != null, tail, modifier) {
        Bubble(Modifier.widthIn(max = 240.dp), tail, floating = true) { Text(last, style = DzhzTheme.type.small, maxLines = 2) }
    }
}

/** 在底栏上蹦多高、蹦一下多久；从边上掉下来、跳回去各多久。 */
private val HOP = 26.dp
private const val HOP_MS = 170
private const val DROP_MS = 230
private const val BACK_MS = 320

/** 小岱说的话停多久。 */
private const val WHISPER_MS = 3_800L
