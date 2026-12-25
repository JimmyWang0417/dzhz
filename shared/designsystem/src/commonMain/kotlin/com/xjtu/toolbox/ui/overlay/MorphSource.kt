package com.xjtu.toolbox.ui.overlay

import androidx.compose.foundation.interaction.HoverInteraction
import com.xjtu.toolbox.ui.components.pressScaleSpec
import com.xjtu.toolbox.ui.components.PressTiming
import com.xjtu.toolbox.ui.input.LocalInputProfile
import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/*
 * 「元素长成对话框 / 弹层」的元素一端：一套来源 API、一种外观，[MorphDialog] 和 [MorphSheet] 共用。
 *
 * 元素用 [rememberMorphSource] 建一个来源，外层挂 [morphSource]（带点击、按压缩放与压暗）或 [morphAnchor]（只报位置、交外观，
 * 点击由元素自己的组件接），再用 [Publish] 交出轮廓（上下圆角、是否平滑圆角）、所在那块底的颜色、装饰，
 * 以及可选的「底 + 内容」两份组合层。交出去的是一份 [MorphAppearance]：
 * - 给了「底 + 内容」（课格、课程卡）：接手方按此刻的外框重排底（跟着长大）、按元素原尺寸画内容，元素自己也用这两份画自己；
 * - 没给（列表行、按钮、普通卡片）：元素每帧把自己这一层录下来（[MorphAppearance] 里的那份 GraphicsLayer），
 *   接手方在元素那一端画录下来的这一层，和元素逐像素一样（含按压态、涟漪）。
 * 所以挂了来源修饰符的元素**总能**交出外观，接手方总能在打开那一帧硬切藏起元素；
 * 锚点上没有 [MorphAppearance] 时（例如只挂了 elementAnchor），接手方不从元素长出来，改走普通的入场，不会盖在元素上淡入。
 *
 * 两头共享的那一行字（课名、消息标题、按钮文字 → 对话框 / 色块标题）用 [rememberMorphSharedText]：
 * 变形途中由接手方统一画，从元素里的位置和字号一路插值到标题，两份换手时透明度之和恒为 1。
 */

/**
 * 元素交出来的外观（[MorphDialog]、[MorphSheet] 都认它）。由 [MorphSource] 持有、[Publish] 更新，各字段都是状态。
 */
@Stable
class MorphAppearance internal constructor(
    /** 元素自己这一层的绘制（没给 [content] 时元素每帧录进来）。 */
    internal val layer: GraphicsLayer,
    /** 元素此刻相对原位的形变（按压缩放）：打开那一帧从元素此刻的样子起步。 */
    val transform: () -> ElementTransform,
    /** 元素此刻的按压压暗（整块盖一层的颜色，含透明度）；没有按压反馈或没按着时是透明。 */
    val highlight: () -> Color,
    /**
     * 元素此刻露在外面的那块区域（窗口坐标）：所在滚动区扣掉压在上面的玻璃顶栏 / 底栏，见 [MorphViewport]。
     * null = 整块都露着。接手方只接手这一块，压着的那截仍由元素自己画。
     */
    val viewport: () -> Rect?,
) : ElementAppearance {
    /**
     * 元素可见表面上沿 / 下沿两角的圆角，要和屏幕上真看到的轮廓一致（包括被所在卡片裁出来的圆角）：
     * 接手方在元素那一端按这个轮廓画元素、长出面板，差了的话交接那一帧角上会变一下。
     */
    var topCornerRadius by mutableStateOf(0.dp)
        internal set
    var bottomCornerRadius by mutableStateOf(0.dp)
        internal set

    /**
     * 元素的圆角是不是 miuix 的平滑圆角（G2，miuix Card 的 squircleSurface 就是）：
     * 是的话接手方从同一条曲线起步；自己 `clip(RoundedCornerShape)` 的元素是圆弧，传 false。
     */
    var smoothCorners by mutableStateOf(false)
        internal set

    /** 元素所在那块底的颜色（例如列表行所在卡片的颜色）；[Color.Unspecified] 时接手方的面板直接用自己的底色。 */
    var containerColor by mutableStateOf(Color.Unspecified)
        internal set

    /**
     * 元素的底（实色、描边、玻璃都行），铺满父级（`matchParentSize`）；接手方按此刻的外框重新排它，底跟着块一起长大，
     * 不要在里面自己裁圆角。null = 没有单独的底（底在 [content] 或录下来的那一层里）。
     */
    var background: (@Composable BoxScope.() -> Unit)? by mutableStateOf(null)
        internal set

    /** 底上面的内容（透明底），按元素自己的尺寸排版；null = 用元素录下来的那一层。 */
    var content: (@Composable BoxScope.() -> Unit)? by mutableStateOf(null)
        internal set

    /**
     * 压在元素上面、但不是元素自己画的那一层（课表网格的当前时间线、好友课虚线框），
     * 按元素自己的坐标（左上角为原点、不含按压缩放）画；接手方把它和元素的内容一起带走。null = 没有。
     */
    var decoration: (DrawScope.() -> Unit)? by mutableStateOf(null)
        internal set

    /** 没给组合层：元素每帧录下自己，接手方画录下来的那一层。 */
    val recordsLayer: Boolean get() = content == null

    /** 元素里登记的那一行共享字（录层模式用；组合模式时接手方在自己那份内容里登记）。 */
    internal var sharedText: MorphTextSlot? by mutableStateOf(null)

    /** 元素（按压缩放之内）的坐标：录下来的那一层、共享字的位置都在它的坐标里。 */
    internal var root: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
}

/**
 * 「刚点的是哪个元素」：元素在分发点击时把自己的锚点挂在这里，点击回调同步取走（见 [tapping]），回调一结束就清掉。
 * 这样列表、网格的点击回调签名不用改，接手方也不会拿到上一次别处留下的旧锚点。
 */
@Stable
class MorphSourceTracker {
    /** 正在分发点击的那个元素；不在点击回调里时为 null。 */
    var tapping: ElementAnchor? = null
        private set

    fun tap(anchor: ElementAnchor?, onClick: () -> Unit) {
        val previous = tapping
        tapping = anchor
        try {
            onClick()
        } finally {
            tapping = previous
        }
    }
}

/**
 * 页面提供它，里面没有自带锚点的来源（[rememberMorphSource] 不传 anchor）才报位置、交外观；
 * 不提供（例如宽屏点课不弹层）时这些元素照常画、什么都不交。
 */
val LocalMorphSourceTracker = staticCompositionLocalOf<MorphSourceTracker?> { null }

/**
 * 元素所在的可见区域：滚动容器的窗口矩形，扣掉压在它上面的玻璃顶栏、浮动底栏（见 [morphViewport]）。
 * 滚动容器挂 [morphViewport]、再用 [LocalMorphViewport] 提供给里面的元素，元素交外观时带上它。
 */
@Stable
class MorphViewport {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var topInset = 0f
    internal var bottomInset = 0f

    /** 此刻的可见区域（窗口坐标）；容器不在了时为 null。在布局 / 绘制阶段读。 */
    val boundsInWindow: Rect?
        get() {
            val layout = coordinates?.takeIf { it.isAttached } ?: return null
            val raw = Rect(layout.positionInWindow(), layout.size.toSize())
            val inner = Rect(raw.left, raw.top + topInset, raw.right, (raw.bottom - bottomInset).coerceAtLeast(raw.top + topInset))
            // 祖先的裁剪（翻页里只露出一半的那一页）也算上
            return inner.intersect(layout.boundsInWindow())
        }
}

val LocalMorphViewport = staticCompositionLocalOf<MorphViewport?> { null }

@Composable
fun rememberMorphViewport(): MorphViewport = remember { MorphViewport() }

/**
 * 挂在滚动容器上（`verticalScroll` / LazyColumn 的外层修饰符，排在滚动修饰符前面，量到的是视口而不是整段内容）：
 * [top] / [bottom] 是压在它上面的玻璃顶栏、浮动底栏占掉的高度（就是页面给滚动内容留的那两段留白）。
 */
fun Modifier.morphViewport(viewport: MorphViewport, top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier =
    layout { measurable, constraints ->
        viewport.topInset = top.toPx()
        viewport.bottomInset = bottom.toPx()
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }.onGloballyPositioned { viewport.coordinates = it }

/**
 * 一个能长成对话框 / 弹层的元素：锚点、按压反馈、可见区域、点击来源，以及它交出去的外观 [appearance]。
 * 用 [rememberMorphSource] 建。
 */
@Stable
class MorphSource internal constructor(
    /** 元素的锚点；没有时（页面没提供 [LocalMorphSourceTracker]、也没传锚点）元素照常画、什么都不交。 */
    val anchor: ElementAnchor?,
    internal val tracker: MorphSourceTracker?,
    val interactionSource: MutableInteractionSource,
    private val press: State<Float>,
    private val highlightTint: Color?,
    private val highlightLevel: State<Float>?,
    viewportHolder: MorphViewport?,
    layer: GraphicsLayer,
) {
    /** 此刻的按压缩放（绕元素中心）。 */
    val pressScale: Float get() = press.value

    /** 此刻的按压形变；交给 [MorphAppearance.transform]。 */
    val transform: () -> ElementTransform = {
        val s = press.value
        ElementTransform(scaleX = s, scaleY = s)
    }

    /** 此刻的按压压暗；交给 [MorphAppearance.highlight]。 */
    val highlight: () -> Color = {
        val tint = highlightTint
        val level = highlightLevel?.value ?: 0f
        if (tint == null || level <= 0f) Color.Transparent else tint.copy(alpha = tint.alpha * PressHighlightAlpha * level)
    }

    /** 这个元素交出去的外观（用 [Publish] 填轮廓、底色、组合层）。 */
    val appearance: MorphAppearance = MorphAppearance(layer, transform, highlight) { viewportHolder?.boundsInWindow }

    /** 点击由元素自己的组件接时（miuix Card 的 onClick）包一层：先把自己登记成「刚点的那个」。 */
    fun clickHandler(onClick: () -> Unit): () -> Unit = {
        val t = tracker
        if (t != null) t.tap(anchor, onClick) else onClick()
    }
}

/**
 * @param anchor 元素的锚点（例如 `rememberElementAnchor()`，调用方拿它去开 [MorphDialog]）；
 *   null 时只在页面提供了 [LocalMorphSourceTracker] 时自己建一个（点击时登记成「刚点的那个」，接手方从 tracker 取）。
 * @param pressedScale 按下时缩到多少（1 = 不缩）。
 * @param highlight 按下时整块盖一层这个颜色（缓缓压暗、松手慢慢退，和全局的按压反馈同一条节奏）；null = 不压暗。
 *   按压的缩放和压暗都由这里持有，所以能原样交给接手方（打开那一帧从元素此刻按着的样子起步）。
 *   只在用 [morphSource]（由它接点击）时起作用。
 */
@Composable
fun rememberMorphSource(
    anchor: ElementAnchor? = null,
    pressedScale: Float = 1f,
    highlight: Color? = null,
): MorphSource {
    val tracker = LocalMorphSourceTracker.current
    val viewport = LocalMorphViewport.current
    val interaction = remember { MutableInteractionSource() }
    val press: State<Float> = if (pressedScale == 1f) {
        remember { mutableFloatStateOf(1f) }
    } else {
        val pressed by interaction.collectIsPressedAsState()
        // 和 pressScale 一样的按压手感，只是值要交给接手方，所以自己持有
        animateFloatAsState(
            if (pressed) pressedScale else 1f,
            pressScaleSpec(pressed, LocalInputProfile.current.isPointer),
            label = "morphSourcePress",
        )
    }
    val level = if (highlight != null) rememberPressHighlight(interaction) else null
    val own = if (anchor == null && tracker != null) rememberElementAnchor() else null
    val resolved = anchor ?: own
    val layer = rememberGraphicsLayer()
    return remember(resolved, tracker, interaction, press, highlight, level, viewport, layer) {
        MorphSource(resolved, tracker, interaction, press, highlight, level, viewport, layer)
    }
}

/** 按压压暗的进度（0~1）：缓缓压下、松手慢慢退，轻点也至少压到一半再退（同全局的 SlowPressIndication）。 */
@Composable
private fun rememberPressHighlight(interaction: MutableInteractionSource): State<Float> {
    val level = remember(interaction) { Animatable(0f) }
    val pointer = LocalInputProfile.current.isPointer
    LaunchedEffect(interaction, pointer) {
        var active = 0
        var hovering = 0
        val inMs = if (pointer) PressTiming.POINTER_IN_MS else PressTiming.TOUCH_IN_MS
        val outMs = if (pointer) PressTiming.POINTER_OUT_MS else PressTiming.TOUCH_OUT_MS
        var running: Job? = null
        coroutineScope {
            interaction.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> active++
                    is PressInteraction.Release, is PressInteraction.Cancel -> active = (active - 1).coerceAtLeast(0)
                    is HoverInteraction.Enter -> if (pointer) hovering++ else return@collect
                    is HoverInteraction.Exit -> if (pointer) hovering = (hovering - 1).coerceAtLeast(0) else return@collect
                    else -> return@collect
                }
                val down = active > 0
                // 悬停时停在一半深，按下再加深；触屏档恒为 0
                val rest = if (hovering > 0) 0.5f else 0f
                val pressEvent = event is PressInteraction
                running?.cancel()
                running = launch {
                    if (down) {
                        level.animateTo(1f, tween(inMs, easing = LinearOutSlowInEasing))
                    } else {
                        if (pressEvent && level.value < 0.5f) level.animateTo(0.5f, tween(90))
                        level.animateTo(rest, tween(outMs, easing = FastOutSlowInEasing))
                    }
                }
            }
        }
    }
    return level.asState()
}

/**
 * 元素交出外观：轮廓、所在那块底的颜色、装饰，以及可选的「底 + 内容」两份组合层（元素自己也要用这两份画自己，
 * 接手方在元素那一端画出来才和元素逐像素一样）。不给 [content] 时接手方画元素录下来的那一层。没有锚点时什么都不交。
 *
 * @param cornerRadius 元素表面在屏幕上的圆角：按钮就是按钮的圆角；卡片里的列表行没有自己的圆角，
 *   但贴着卡片上 / 下沿的那一行要按卡片的圆角给（用 [topCornerRadius] / [bottomCornerRadius] 分开给），中间的行是 0。
 * @param containerColor 元素所在那块底的颜色（见 [MorphAppearance.containerColor]）。
 */
@Composable
fun MorphSource.Publish(
    cornerRadius: Dp = 0.dp,
    topCornerRadius: Dp = cornerRadius,
    bottomCornerRadius: Dp = cornerRadius,
    smoothCorners: Boolean = false,
    containerColor: Color = Color.Unspecified,
    decoration: (DrawScope.() -> Unit)? = null,
    background: (@Composable BoxScope.() -> Unit)? = null,
    content: (@Composable BoxScope.() -> Unit)? = null,
) {
    val a = appearance
    SideEffect {
        a.topCornerRadius = topCornerRadius
        a.bottomCornerRadius = bottomCornerRadius
        a.smoothCorners = smoothCorners
        a.containerColor = containerColor
        a.decoration = decoration
        a.background = background
        a.content = content
    }
    anchor?.PublishAppearance(a)
}

/**
 * 挂在元素最外层：报位置（被接手时藏起来）、交外观（没给组合层时每帧录下自己）、按压缩放与压暗、点击。
 * 点击时先把自己登记成「刚点的那个」，回调里打开弹层的一方从 [MorphSourceTracker.tapping] 取到它。
 */
fun Modifier.morphSource(
    source: MorphSource,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = this
    .morphSourceNode(source, pressFeedback = true)
    .appCombinedClickable(
        interactionSource = source.interactionSource,
        indication = null,
        onClickLabel = onClickLabel,
        role = role,
        onLongClick = onLongClick,
        onClick = source.clickHandler(onClick),
    )

/**
 * 只报位置、交外观，被接手时藏起来，不接点击：点击和按压反馈照元素自己的组件原来的样子（例如 miuix Card 的 onClick，
 * 用 [MorphSource.clickHandler] 包一层）。这样的元素没有交出可复刻的按压缩放 / 压暗——
 * 按压反馈要是看得见的就用 [morphSource]；元素自己的指示（涟漪、下沉）画在录下来的那一层里，也会被带走。
 */
fun Modifier.morphAnchor(source: MorphSource): Modifier = morphSourceNode(source, pressFeedback = false)

/**
 * 简写：用调用方自己的锚点（拿去开 [MorphDialog] / [MorphSheet] 的那个）建来源、交外观、挂上 [morphAnchor]。
 * 元素没有单独的组合层，接手方画它每帧录下来的那一层。
 */
@Composable
fun Modifier.morphSource(
    anchor: ElementAnchor,
    cornerRadius: Dp = 0.dp,
    containerColor: Color = Color.Unspecified,
    topCornerRadius: Dp = cornerRadius,
    bottomCornerRadius: Dp = cornerRadius,
    smoothCorners: Boolean = false,
): Modifier {
    val source = rememberMorphSource(anchor)
    source.Publish(
        topCornerRadius = topCornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        smoothCorners = smoothCorners,
        containerColor = containerColor,
    )
    return this.morphAnchor(source)
}

private fun Modifier.morphSourceNode(source: MorphSource, pressFeedback: Boolean): Modifier {
    val anchor = source.anchor ?: return if (!pressFeedback) this else this
        .graphicsLayer {
            val s = source.pressScale
            scaleX = s
            scaleY = s
        }
        .drawWithContent {
            drawContent()
            val tint = source.highlight()
            if (tint.alpha > 0f) drawRect(tint)
        }
    val appearance = source.appearance
    return this
        .elementAnchor(anchor)
        .elementAnchorSurface(anchor)
        .then(
            if (!pressFeedback) Modifier else Modifier.graphicsLayer {
                val s = source.pressScale
                scaleX = s
                scaleY = s
            },
        )
        // 按压缩放之内的坐标：录下来的那一层、共享字的位置都按它算（接手方另按 transform 加上按压缩放）
        .onGloballyPositioned {
            appearance.root = it
            appearance.sharedText?.root = it
        }
        .drawWithContent {
            // 只在真交出去了、又没有组合层时才录（时间轴里的待办卡这类只登记点击、不交外观的不白录）
            if (appearance.recordsLayer && anchor.appearance === appearance) {
                // 元素照常画自己；同一份绘制录下来，元素藏着的时候接手方也画得出它此刻的样子（含按压态、涟漪）
                val layer = appearance.layer
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            } else {
                drawContent()
            }
            if (pressFeedback) {
                val tint = source.highlight()
                if (tint.alpha > 0f) drawRect(tint)
            }
        }
}

/**
 * 两头共享的那一行字（课名、消息标题、按钮文字）：元素里那一份和接手方标题那一份各挂一个，
 * 把 [modifier] 和 [onTextLayout] 交给那个 Text。平时什么都不做；变形途中这一行由接手方统一画，
 * 从元素里的位置和字号一路插值到标题的位置和字号（整层缩放、不重新排版），全程看得见。
 */
@Stable
class MorphSharedText internal constructor(slot: MorphTextSlot?, hidden: (() -> Boolean)?) {
    val modifier: Modifier = when {
        slot == null -> Modifier
        hidden == null -> Modifier
            .onGloballyPositioned { slot.node = it }
            // 这一行由接手方统一画，这里不画
            .drawWithContent { }
        else -> Modifier
            .onGloballyPositioned { slot.node = it }
            // 被接手时不画（元素录下来的那一层里就没有它，接手方另画这一行）
            .drawWithContent { if (!hidden()) drawContent() }
    }
    val onTextLayout: (TextLayoutResult) -> Unit = if (slot == null) { _ -> } else { result -> slot.layout = result }
}

/**
 * 接手方组合的那份内容里的共享字（课格 / 卡片交出的「内容」组合层、色块标题）：只在接手方里登记，平时什么都不做。
 */
@Composable
fun rememberMorphSharedText(): MorphSharedText {
    val slot = LocalMorphTextSlot.current
    return remember(slot) { MorphSharedText(slot, null) }
}

/**
 * 元素自己画着的那一行共享字（列表行标题、按钮文字）：登记到 [anchor] 的 [MorphAppearance]（元素挂 [morphSource] / [morphAnchor]）。
 * 被接手时元素不画这一行（录下来的那一层里也没有），由接手方从这里飞到它的标题；交还那一帧元素同时画回来。
 * 在接手方组合的内容里（组合层模式）时和不带参数的那一版一样。
 *
 * @param alpha 元素画这一行时外面套着的透明度（例如整行变淡 0.5），接手方在元素那一端照这个透明度画。
 */
@Composable
fun rememberMorphSharedText(anchor: ElementAnchor?, alpha: Float = 1f): MorphSharedText {
    val overlay = LocalMorphTextSlot.current
    if (overlay != null || anchor == null) return remember(overlay) { MorphSharedText(overlay, null) }
    val slot = remember(anchor) { MorphTextSlot() }
    SideEffect { slot.alpha = alpha }
    val appearance = anchor.appearance as? MorphAppearance
    DisposableEffect(appearance, slot) {
        if (appearance != null) {
            appearance.sharedText = slot
            slot.root = appearance.root
        }
        onDispose { if (appearance?.sharedText === slot) appearance.sharedText = null }
    }
    return remember(anchor, slot) {
        MorphSharedText(slot) {
            val a = anchor.appearance as? MorphAppearance
            a != null && a.recordsLayer && anchor.hidden && anchor.hiddenRegionInWindow == null
        }
    }
}

/** 共享字一端的排版与位置。 */
@Stable
internal class MorphTextSlot {
    var layout: TextLayoutResult? by mutableStateOf(null)
    var node: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    var root: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    /** 元素那一端画这一行时套着的透明度。 */
    var alpha by mutableFloatStateOf(1f)

    /** 这一行字的墨迹范围（各行实际占到的左右、首行顶到末行底），在排版自己的坐标里；还没排好时为 null。 */
    fun inkLocal(): Rect? {
        val l = layout ?: return null
        if (l.lineCount == 0) return null
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        for (i in 0 until l.lineCount) {
            left = min(left, l.getLineLeft(i))
            right = max(right, l.getLineRight(i))
        }
        return Rect(left, l.getLineTop(0), right, l.getLineBottom(l.lineCount - 1))
    }

    /** 同一块墨迹在 [root] 的坐标里（加上这一行在 root 里的位置）；还没排好时为 null。 */
    fun inkInRoot(): Rect? {
        val ink = inkLocal() ?: return null
        val n = node?.takeIf { it.isAttached } ?: return null
        val r = root?.takeIf { it.isAttached } ?: return null
        return ink.translate(r.localPositionOf(n, Offset.Zero))
    }
}

internal val LocalMorphTextSlot = staticCompositionLocalOf<MorphTextSlot?> { null }

/**
 * 元素那一端的内容层，按元素原尺寸排（[modifier] 定尺寸）：有组合的内容就组合（共享字登记到 [slot]），
 * 否则画元素录下来的那一层（底也在里面）。
 */
@Composable
internal fun MorphFaceContent(appearance: MorphAppearance, slot: MorphTextSlot, modifier: Modifier) {
    val content = appearance.content
    if (content != null) {
        Box(modifier) { CompositionLocalProvider(LocalMorphTextSlot provides slot) { content() } }
    } else {
        Spacer(
            modifier.drawBehind {
                val layer = appearance.layer
                if (!layer.isReleased && layer.size.width > 0 && layer.size.height > 0) drawLayer(layer)
            },
        )
    }
}

/** 元素那一端的共享字此刻登记在哪：组合层模式是接手方自己那份内容里的 [overlaySlot]，录层模式是元素里登记的那一份。 */
internal fun MorphAppearance.faceText(overlaySlot: MorphTextSlot): MorphTextSlot? =
    if (content != null) overlaySlot else sharedText

/** 共享字的一端此刻的样子：排版、墨迹（排版自己的坐标）、墨迹中心此刻在屏幕上的位置、此刻的缩放、套着的透明度。 */
internal class SharedTextEnd(
    val layout: TextLayoutResult,
    val inkLocal: Rect,
    val center: Offset,
    val kx: Float,
    val ky: Float,
    val alpha: Float = 1f,
)

/**
 * 共享字从 [from]（元素那一份）到 [to]（标题那一份）：两份各自的排版不动，整层缩放、平移到同一个位置和字号上，
 * 按 [t] 从元素里的样子插值到标题的样子；两份按 [swap] 换手（一份淡出的同时另一份淡入，透明度之和恒为 1），
 * 任何一帧都有一行完整的字。只有一端时：只有标题那份按 [toAlone] 的透明度画，只有元素那份按 [fromAlone] 画
 * （接手方没有标题时跟着元素的其余部分一起淡出，不在落定那一帧突然消失）。
 */
internal fun DrawScope.drawSharedTextFlight(
    from: SharedTextEnd?,
    to: SharedTextEnd?,
    t: Float,
    swap: Float,
    toAlone: Float,
    fromAlone: Float = 1f,
) {
    if (from == null) {
        if (to != null) drawTextLayer(to.layout, to.inkLocal.center, to.center, to.kx, to.ky, toAlone * to.alpha)
        return
    }
    if (to == null) {
        drawTextLayer(from.layout, from.inkLocal.center, from.center, from.kx, from.ky, fromAlone * from.alpha)
        return
    }
    // 字号按两头各自此刻的大小插值，两份缩放到同一个字号、贴在同一个中心
    val fe = textSizeOf(from.layout)
    val fh = textSizeOf(to.layout)
    val ax = lerp(fe * from.kx, fh * to.kx, t)
    val ay = lerp(fe * from.ky, fh * to.ky, t)
    val center = Offset(lerp(from.center.x, to.center.x, t), lerp(from.center.y, to.center.y, t))
    // 元素那一份套着的透明度（整行变淡）随换手一起退到标题那一份的透明度
    if (swap < 1f) drawTextLayer(from.layout, from.inkLocal.center, center, ax / fe, ay / fe, (1f - swap) * from.alpha)
    if (swap > 0f) drawTextLayer(to.layout, to.inkLocal.center, center, ax / fh, ay / fh, swap * to.alpha)
}

/** 把排版好的一行字（墨迹中心 [inkCenter]，必须是排版自己的坐标，不是 root 坐标）缩放 [kx] × [ky]、中心贴到 [at]。 */
internal fun DrawScope.drawTextLayer(layout: TextLayoutResult, inkCenter: Offset, at: Offset, kx: Float, ky: Float, alpha: Float) {
    if (alpha <= 0f) return
    val origin = sharedTextOrigin(inkCenter, at, kx, ky)
    withTransform({
        translate(origin.x, origin.y)
        scale(kx, ky, pivot = Offset.Zero)
    }) {
        drawText(layout, alpha = alpha.coerceIn(0f, 1f))
    }
}

/**
 * 共享字整层的原点：排版缩放 [kx] × [ky] 以后，它自己坐标里的墨迹中心 [inkCenterLocal] 正好落在 [at]。
 * [inkCenterLocal] 必须是排版自己的坐标——拿 root 坐标里的中心来减，字会整体偏掉「这一行在 root 里的位置」。
 */
internal fun sharedTextOrigin(inkCenterLocal: Offset, at: Offset, kx: Float, ky: Float): Offset =
    Offset(at.x - inkCenterLocal.x * kx, at.y - inkCenterLocal.y * ky)

internal fun DrawScope.textSizeOf(layout: TextLayoutResult): Float {
    val size = layout.layoutInput.style.fontSize
    return if (size.isSpecified) size.toPx() else (layout.getLineBottom(0) - layout.getLineTop(0)).coerceAtLeast(1f)
}

/** 共享字两份换手（元素那份 → 标题那份）：两份透明度之和恒为 1。 */
internal fun sharedTitleSwap(progress: Float): Float = morphSmoothStep((progress - 0.1f) / 0.3f)

internal fun morphSmoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

// 按压压暗：和全局按压反馈（ui.components.SlowPressIndication）同一个深度，节奏见 PressTiming
private const val PressHighlightAlpha = 0.08f
