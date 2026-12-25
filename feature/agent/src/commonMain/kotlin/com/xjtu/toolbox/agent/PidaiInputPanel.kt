package com.xjtu.toolbox.agent

import androidx.compose.animation.animateColorAsState
import top.yukonga.miuix.kmp.basic.Text
import kotlinx.coroutines.CoroutineScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.clickable
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.glass.LocalContainerTopInset
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** 三档：只有输入栏（悬浮的一条）、弹窗（铺满宽、贴着屏幕底）、铺满。 */
enum class PidaiDetent { BAR, SHEET, FULL }

/** 三档各多高（像素），从矮到高。键盘弹出、输入栏长高时整组重算，档位不变。 */
internal class PidaiPanelHeights(composer: Float, window: Float, room: Float) {
    private val stops: FloatArray

    init {
        // 键盘弹出后可能连输入栏都放不下（横屏、带图又好几行）：不超出屏幕，上面被裁掉的是附件那一截
        val full = room.coerceAtLeast(1f)
        val bar = composer.coerceAtMost(full)
        // 上面留出的一截够放下页面的大标题，看得出是从哪一页叫出来的
        val sheet = (window * 0.8f).coerceIn(bar, full)
        stops = floatArrayOf(bar, sheet, full)
    }

    /** 第 [level] 档的高度，两档之间按比例。 */
    fun at(level: Float): Float {
        val l = level.coerceIn(0f, 2f)
        val i = l.toInt().coerceAtMost(1)
        return lerp(stops[i], stops[i + 1], l - i)
    }

    fun levelAt(height: Float): Float {
        for (i in 0..1) {
            if (height > stops[i + 1]) continue
            val span = stops[i + 1] - stops[i]
            return if (span < 1f) i.toFloat() else i + ((height - stops[i]) / span).coerceIn(0f, 1f)
        }
        return 2f
    }

    /** 松手后停在哪一档：按速度再走一小段，取最近的，不低于 [floor]。[velocity] 向下为正。 */
    fun settle(level: Float, velocity: Float, floor: PidaiDetent): PidaiDetent {
        val aim = at(level) - velocity * 0.2f
        return PidaiDetent.entries.filter { it >= floor }.minBy { abs(at(it.ordinal.toFloat()) - aim) }
    }
}

/** 这张卡片开着多少、在哪一档。每个窗口一份，挂在小岱的舞台上。 */
@Stable
class PidaiPanelState {
    val agent = AgentPanelState()

    /** 从底栏（或屏幕边的小岱）长成卡片走了几成：0 还是底栏，1 完全是卡片。 */
    val open = Animatable(0f)
    val level = Animatable(0f)

    /** 小岱跳起来（或从边上掉下来）到踩出这张卡片，走了几成：0 还在原处，1 踩住了。 */
    val fly = Animatable(0f)

    /** 卡片被踩、被戳得往下沉多少（像素）。 */
    val dip = Animatable(0f)

    /** 连戳时翻到卡片后面几成：1 是整只掉下去，负数是蹦起来。 */
    val tumble = Animatable(0f)
    var target by mutableStateOf(PidaiDetent.BAR)

    /** 往下拽过头的那一截（像素），松手时够远就收起。 */
    val pull = Animatable(0f)

    /** 小岱刚说的一句话，从它身上冒出来，过几秒自己收。 */
    var whisper: String? by mutableStateOf(null)

    /** 布局时算出来的：各档高度、卡片长成后的位置、底下留给导航条的一截。 */
    internal var heights = PidaiPanelHeights(0f, 0f, 0f)
    internal var settled = Rect.Zero
    internal var inset = 0f

    /** 长出来之前在哪（底栏或屏幕边的小岱）。 */
    internal var from = Rect.Zero

    /** 卡片上沿（窗口像素）。 */
    var top by mutableFloatStateOf(0f)

    /** 收完之后复位，下次打开又是一条输入栏。卡片收完就离开组合了，所以由外面调。 */
    suspend fun reset() {
        agent.focusRequested = false
        agent.keepDraft = false
        whisper = null
        tumble.snapTo(0f)
        dip.snapTo(0f)
        target = PidaiDetent.BAR
        level.snapTo(0f)
        agent.collapsed = true
    }

    /** 沉一下再弹回来。[force] 是 1 时约沉 9dp（[unit] 是 1dp 多少像素）。 */
    suspend fun sink(unit: Float, force: Float = 1f) =
        dip.animateTo(0f, spring(dampingRatio = 0.34f, stiffness = 480f), initialVelocity = 330f * unit * force)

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

    suspend fun moveTo(detent: PidaiDetent, velocity: Float = 0f) {
        target = detent
        level.animateTo(detent.ordinal.toFloat(), spring(dampingRatio = 0.86f, stiffness = 380f), velocity)
    }
}

/**
 * 小岱的输入框和回答窗：同一张卡片，是小岱踩出来的。主界面上它蹦起来踩在底栏（[dock]）上，底栏一沉、弹开成一条
 * 输入栏；没有底栏的地方（[dock] 为 null）它从边上掉到屏幕底下，在落脚的地方砸出一条。踩住的那一刻才叫键盘，不然键盘先上来会把落脚的地方盖住。
 * 发出去以后长成弹窗（铺满宽、贴着屏幕底），再往上拉铺满。打开时页面压暗；点外面、按返回、往下拽都收回去。
 *
 * [figure] 是这只小岱：从 [figureOrigin] 出发，之后一直踩着卡片上沿，靠左还是靠右由 [onLeft] 定，卡片顶到屏幕上沿时隐去。
 * 位置都是窗口坐标，在布局阶段读。[onTakeOff]、[onLand] 是起跳和踩住的那一刻。[still] 为真时（朴素图标）没有这一段。
 * [floor] 是这次最矮能收到哪一档。
 */
@Composable
fun PidaiInputPanel(
    state: PidaiPanelState,
    visible: Boolean,
    dock: () -> Rect?,
    figureOrigin: () -> Rect?,
    figure: @Composable (room: () -> Float) -> Unit,
    onDismiss: () -> Unit,
    onLeft: Boolean = false,
    still: Boolean = false,
    onTakeOff: () -> Unit = {},
    onLand: () -> Unit = {},
    floor: PidaiDetent = PidaiDetent.BAR,
    content: @Composable () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    if (visible) BackHandler(onBack = { dismiss() })
    val dp = with(LocalDensity.current) { 1.dp.toPx() }
    LaunchedEffect(visible) {
        if (visible) {
            state.pull.snapTo(0f)
            if (still || state.open.value > 0f) {
                // 收到一半又点开：接着长回去，不重新跳一次
                launch { state.fly.animateTo(1f, tween(if (still) 0 else 160)) }
                onLand()
                state.open.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 420f))
                return@LaunchedEffect
            }
            onTakeOff()
            state.fly.animateTo(1f, tween(if (dock() == null) DROP_MS else HOP_MS, easing = LinearEasing))
            onLand()
            launch { state.sink(dp) }
            state.open.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 440f))
        } else {
            keyboard?.hide()
            // 从边上来的跳回边上；底栏那只就地站着，跟着卡片缩回底栏
            launch { if (dock() == null) state.fly.animateTo(0f, tween(BACK_MS, easing = LinearEasing)) }
            state.open.animateTo(0f, spring(dampingRatio = 1f, stiffness = 520f))
            if (dock() != null) state.fly.snapTo(0f)
        }
    }
    LaunchedEffect(state.whisper) {
        if (state.whisper == null) return@LaunchedEffect
        delay(WHISPER_MS)
        state.whisper = null
    }
    val collapsed by remember(state) { derivedStateOf { state.level.value < 0.04f } }
    SideEffect {
        state.agent.collapsed = collapsed
        state.agent.expand = { full ->
            val to = if (full) PidaiDetent.FULL else PidaiDetent.SHEET
            // 展开是要看内容，键盘先让开
            keyboard?.hide()
            if (state.target < to) scope.launch { state.moveTo(to) }
        }
    }
    LaunchedEffect(floor) { if (state.target < floor) state.moveTo(floor) }

    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    val status = WindowInsets.statusBars
    val gap = with(density) { 8.dp.toPx() }
    val side = with(density) { 12.dp.toPx() }
    val maxWidth = with(density) { 640.dp.toPx() }
    val minBar = with(density) { 52.dp.toPx() }
    val perch = with(density) { PERCH_BOX.toPx() }

    /** 卡片此刻的位置，[width]、[height] 是窗口大小。 */
    fun card(width: Float, height: Float): Rect {
        // 0 是悬浮的输入栏，1 是贴底的弹窗：四周的空隙随它收掉，弹窗的底色一直铺到导航条底下
        val k = state.level.value.coerceIn(0f, 1f)
        val keys = ime.getBottom(density).toFloat()
        val pill = nav.getBottom(density).toFloat()
        val floating = height - maxOf(keys, pill) - gap
        val bottom = lerp(floating, height - keys, k)
        val top = status.getTop(density) + gap
        state.inset = (pill - keys).coerceAtLeast(0f) * k
        state.heights = PidaiPanelHeights(
            composer = maxOf(state.agent.composerHeight.toFloat(), minBar).coerceAtMost((floating - top).coerceAtLeast(1f)),
            window = height,
            room = height - keys - top,
        )
        val h = state.heights.at(state.level.value)
        val w = lerp(minOf(width - 2 * side, maxWidth), width, k)
        val end = Rect((width - w) / 2, bottom - h, (width + w) / 2, bottom)
        state.settled = end
        val p = state.open.value
        // 砸出来的那一条从落脚的地方开始，比小岱略宽
        val spot = perch + 2 * gap
        val from = dock() ?: Rect(
            if (onLeft) end.left else end.right - spot, end.bottom - minBar,
            if (onLeft) end.left + spot else end.right, end.bottom,
        )
        state.from = from
        // 拽下来的那一截跟着收起一起消掉，不然收完那一帧会差出一截
        val pull = state.pull.value * p.coerceIn(0f, 1f) + state.dip.value
        val left = lerp(from.left, end.left, p)
        val right = lerp(from.right, end.right, p)
        // 键盘比卡片长得快时把卡片顶上去，不钻到键盘后面
        val base = minOf(lerp(from.bottom, end.bottom, p), end.bottom)
        return Rect(left, base - lerp(from.height, end.height, p), right, base).translate(0f, pull)
    }

    Box(Modifier.fillMaxSize()) {
        val dim = MiuixTheme.colorScheme.windowDimming
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(dim, alpha = state.open.value.coerceIn(0f, 1f)) }
                // 碰外面任何地方都收起，手指滑了一点也算
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        dismiss()
                    }
                }
                .semantics {
                    contentDescription = "收起小岱"
                    onClick { dismiss(); true }
                },
        )
        val paper by animateColorAsState(
            if (collapsed) MiuixTheme.colorScheme.surfaceContainer else MiuixTheme.colorScheme.surface, label = "pidaiPanelPaper",
        )
        // 成了弹窗就不再退回输入栏那一档：往下拽就是收起
        val currentFloor by rememberUpdatedState(
            if (state.agent.pinned || state.target > PidaiDetent.BAR) maxOf(floor, PidaiDetent.SHEET) else floor,
        )
        val drag = rememberDraggableState { delta ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val heights = state.heights
                val lowest = heights.at(currentFloor.ordinal.toFloat())
                val now = heights.at(state.level.value)
                // 到底了还往下拽：整张跟着手往下走；往回推先把这一截还掉
                val want = now - state.pull.value - delta
                if (want < lowest) {
                    state.level.snapTo(currentFloor.ordinal.toFloat())
                    state.pull.snapTo(lowest - want)
                } else {
                    state.pull.snapTo(0f)
                    state.level.snapTo(heights.levelAt(want))
                }
            }
        }
        val pulled: suspend CoroutineScope.(Float) -> Unit = { velocity ->
            val far = with(density) { (if (currentFloor == PidaiDetent.BAR) 24.dp else 96.dp).toPx() }
            if (state.pull.value > far || state.pull.value > 0f && velocity > 900f) {
                dismiss()
            } else {
                launch { state.pull.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)) }
                val to = state.heights.settle(state.level.value, velocity, currentFloor)
                if (to > PidaiDetent.BAR) keyboard?.hide()
                state.moveTo(to)
            }
        }
        /** 露出来几成。没有底栏可盖时早点淡掉，不在角落里留一小块。 */
        fun shade(): Float = (state.open.value / if (dock() == null) 0.4f else PANEL_COVERS_DOCK).coerceIn(0f, 1f)
        val rim = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.1f)
        /** 贴底以后下面两个角是直的。 */
        fun shape(): RoundedCornerShape {
            val low = 28.dp * (1f - state.level.value.coerceIn(0f, 1f))
            return RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomEnd = low, bottomStart = low)
        }
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val r = card(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                    val placeable = measurable.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), r.height.roundToInt().coerceAtLeast(0)))
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(r.left.roundToInt(), r.top.roundToInt()) }
                }
                // 刚从底栏长出来的那一小段叠着渐显，之后底栏就藏起来了（见 PidaiStageHost）
                .graphicsLayer {
                    alpha = shade()
                    // 不走离屏合成：那样投影会被图层边界切成方角
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .graphicsLayer {
                    shape = shape()
                    clip = true
                    // 半透明时投影会从底色里透出来，跟着淡
                    shadowElevation = 14.dp.toPx() * shade()
                }
                .background(paper)
                // 往上拖才展开，读屏软件拖不了，给它一个动作
                .semantics {
                    if (collapsed) customActions = listOf(CustomAccessibilityAction("展开对话") { state.agent.expand(false); true })
                }
                // 深色下卡片和页面都接近黑，靠这圈细边分开
                .drawWithContent {
                    drawContent()
                    drawOutline(shape().createOutline(size, layoutDirection, this), rim, style = Stroke(2.dp.toPx()))
                }
                // 卡片上没被里面吃掉的点按别漏到后面的遮罩上
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(orientation = Orientation.Vertical, state = drag, onDragStopped = pulled),
        ) {
            Box(
                Modifier
                    // 内容一直按长成后的大小排版，长的过程只是露出更多，不逐帧重排
                    .layout { measurable, constraints ->
                        val r = state.settled
                        val placeable = measurable.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), (r.height - state.inset).roundToInt().coerceAtLeast(0)))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place((constraints.maxWidth - placeable.width) / 2, constraints.maxHeight - state.inset.roundToInt() - placeable.height)
                        }
                    }
                    .graphicsLayer { alpha = ((state.open.value - 0.3f) / 0.6f).coerceIn(0f, 1f) }
                    // 系统栏和键盘由卡片整张让开了，里面不再让一次
                    .consumeWindowInsets(WindowInsets.systemBars.union(WindowInsets.ime).union(WindowInsets.displayCutout)),
            ) {
                CompositionLocalProvider(
                    LocalAgentPanel provides state.agent,
                    LocalContainerTopInset provides if (collapsed) 0.dp else HandleHeight,
                ) { content() }
            }
            if (!collapsed) {
                // 横条：整条顶边都能抓，往下拖收起、往上拖铺满，点一下在弹窗和铺满之间换
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(HandleHeight)
                        .draggable(orientation = Orientation.Vertical, state = drag, onDragStopped = pulled)
                        .clickable(interactionSource = null, indication = null, onClickLabel = "切换弹窗和铺满") {
                            keyboard?.hide()
                            scope.launch { state.moveTo(if (state.target == PidaiDetent.FULL) PidaiDetent.SHEET else PidaiDetent.FULL) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 40.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.4f)),
                    )
                }
            }
        }
        // 小岱站在卡片上沿靠右；往上没地方站了就隐去
        val room: () -> Float = { ((state.top - status.getTop(density)) / perch * 2f - 1f).coerceIn(0f, 1f) }
        Box(
            Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints())
                val r = card(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                state.top = r.top
                fun standOn(card: Rect) = Offset(if (onLeft) card.left + gap else card.right - gap - placeable.width, card.top - placeable.height)
                val home = figureOrigin()?.topLeft ?: standOn(state.from)
                // 踩住之后一直踩着卡片上沿走；在底栏上时和站位差的那一点路上补齐
                val off = if (dock() == null) Offset.Zero else home - standOn(state.from)
                val ground = standOn(r) + off * (1f - state.open.value)
                // 踩住之前：横向匀速、竖向越掉越快，叠一道小抛物线
                val t = state.fly.value
                val at = Offset(lerp(home.x, ground.x, t), lerp(home.y, ground.y, t * t) - HOP.toPx() * PidaiMotion.hopArc(t))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(at.x.roundToInt(), at.y.roundToInt()) }
            }
                // 翻到卡片后面时，卡片上沿以下的不画
                .drawWithContent {
                    if (state.tumble.value <= 0f) drawContent()
                    else clipRect(left = -size.width, top = -size.height * 2, right = size.width * 2, bottom = size.height) { this@drawWithContent.drawContent() }
                }
                .graphicsLayer { translationY = state.tumble.value * size.height * 1.3f },
        ) { figure(room) }
        PidaiSpeech(
            text = state.whisper.takeIf { state.open.value > 0.6f && visible },
            onLeft = onLeft,
            modifier = Modifier
                .graphicsLayer { alpha = room() }
                .layout { measurable, constraints ->
                    // 挨着它的头，不盖住它也不出卡片的边
                    val beside = perch + 2 * gap
                    val r = state.settled
                    val placeable = measurable.measure(Constraints(maxWidth = (r.width - beside - gap).roundToInt().coerceAtLeast(0)))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val x = if (onLeft) r.left + beside else r.right - beside - placeable.width
                        placeable.place(x.roundToInt(), (state.top - 2 * gap - placeable.height).roundToInt())
                    }
                },
        )
    }
}

/** 小岱说的话：贴着它冒出来的一个小气泡，尖角朝着它。不拦点按。 */
@Composable
private fun PidaiSpeech(text: String?, onLeft: Boolean, modifier: Modifier) {
    // 收起的那一段还得显示原来那句
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val corner = TransformOrigin(if (onLeft) 0f else 1f, 1f)
    val shape = RoundedCornerShape(16.dp, 16.dp, if (onLeft) 16.dp else 4.dp, if (onLeft) 4.dp else 16.dp)
    Box(modifier) {
        AnimatedVisibility(
            visible = text != null,
            enter = fadeIn(tween(140)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 500f), initialScale = 0.5f, transformOrigin = corner),
            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f, transformOrigin = corner),
        ) {
            Text(
                last,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .background(MiuixTheme.colorScheme.surfaceContainerHigh, shape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

/** 在底栏上蹦多高、蹦一下多久；从边上掉下来、跳回去各多久。 */
private val HOP = 26.dp
private const val HOP_MS = 170
private const val DROP_MS = 230
private const val BACK_MS = 320

/** 小岱说的话停多久。 */
private const val WHISPER_MS = 3_800L

/** 长出来多少之后卡片已经盖严了底栏，底栏可以藏起来。 */
internal const val PANEL_COVERS_DOCK = 0.12f

/** 卡片顶上把手那一截的高度：页面经 [LocalContainerTopInset] 让开它。 */
private val HandleHeight = 24.dp
