package com.xjtu.toolbox.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * 元素长成底部弹层（容器变换）：课格、列表卡片这类「一块带底色的圆角块」点开后，
 * 这一块自己长成弹层顶上的色块，弹层的白底从它四周铺开；收起时整张弹层缩回这一块。
 *
 * 和顶栏圆钮变菜单（coui/menu）同一套做法：
 * - 画在主窗口自己的根部覆盖层里（[OverlayLayer]），和元素同一个窗口、同一次绘制；
 * - 元素把自己的样子交出来（[MorphBlockAppearance]：底、内容、此刻的按压形变），
 *   覆盖层在元素那一端用**同一份**组合函数画它，起点和终点都和元素本身一样；
 * - 覆盖层替它画着的这段时间元素藏起来（[ElementAnchor.CoverWhile]），「藏」和「画」读同一份状态
 *   （[MorphSheetMotion.coversElement]），整段只有打开、收起落定两次硬切，不做交叉淡化、不等帧；
 * - 收起时如果还带着冲劲越过了元素，剩下的回弹交给元素自己演完（[ElementAnchor.rebound]）。
 *
 * 块里四层，自下而上：元素的底（按此刻的外框重排，跟着块一起长大）→ 弹层色块的底（不透明，随尺寸进度盖上来）
 * → 元素的内容（元素原尺寸，居中，很快淡去）→ 色块上的内容（终态尺寸，从块左上角按宽度缩放着长出来）。
 * 弹层白底和下面的正文另算一个外框，从元素长到终态，正文按宽度等比缩放、淡入。
 *
 * 退路：
 * - 这个窗口没有覆盖层宿主（桌面端、调用处在别的窗口里）：退回 MIUIX OverlayBottomSheet，色块直接排在内容上面；
 * - 有宿主但没有锚点 / 元素没交外观 / 打开那一刻元素不在屏上：同一个弹层从底边滑上来、滑下去；
 * - 收起那一刻元素已经不在了（翻页回收、被别的布局换掉）：变形当场换成滑出（完全展开时两者同一帧，看不出换手）。
 */

/**
 * 元素交出来的「一块带底的圆角块」外观（课格、列表卡片）。
 *
 * 元素自己也要用 [background] + [content] 这两份画自己，覆盖层在元素那一端画出来才和元素逐像素一样。
 */
@Stable
class MorphBlockAppearance(
    /** 元素自己的圆角（外框由接手方按它裁）。 */
    val cornerRadius: Dp,
    /**
     * 元素的底（实色、描边、玻璃都行），铺满父级（`matchParentSize`）。
     * 接手方按此刻的外框重新排它，底跟着块一起长大；不要在里面自己裁圆角。
     */
    val background: @Composable BoxScope.() -> Unit,
    /** 底上面的内容（透明底），按元素自己的尺寸排版；接手方把它居中贴在此刻的块里。 */
    val content: @Composable BoxScope.() -> Unit,
    /** 元素此刻相对原位的形变（按压缩放）：打开那一帧从元素此刻的样子起步。 */
    val transform: () -> ElementTransform = { ElementTransform.Identity },
) : ElementAppearance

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

/** 页面提供它，里面的元素才报位置、交外观；不提供（例如宽屏点课不弹层）时元素照常画、什么都不交。 */
val LocalMorphSourceTracker = staticCompositionLocalOf<MorphSourceTracker?> { null }

/** 一个能长成弹层的元素：锚点（页面提供了 [LocalMorphSourceTracker] 时才有）、按压缩放、点击来源。 */
@Stable
class MorphBlockSource internal constructor(
    val anchor: ElementAnchor?,
    internal val tracker: MorphSourceTracker?,
    val interactionSource: MutableInteractionSource,
    private val press: State<Float>,
) {
    /** 此刻的按压缩放（绕元素中心）。 */
    val pressScale: Float get() = press.value

    /** 交给 [MorphBlockAppearance.transform]。 */
    val transform: () -> ElementTransform = {
        val s = press.value
        ElementTransform(scaleX = s, scaleY = s)
    }
}

@Composable
fun rememberMorphBlockSource(pressedScale: Float = 0.96f): MorphBlockSource {
    val tracker = LocalMorphSourceTracker.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 和 pressScale 一样的按压手感，只是值要交给接手方，所以自己持有
    val press = animateFloatAsState(
        if (pressed) pressedScale else 1f,
        if (pressed) tween(200) else tween(360),
        label = "morphBlockPress",
    )
    val anchor = if (tracker != null) rememberElementAnchor() else null
    return remember(anchor, tracker, interaction, press) { MorphBlockSource(anchor, tracker, interaction, press) }
}

/**
 * 挂在元素最外层：报位置（被接手时整块藏起来）、按压缩放、点击。点击时先把自己登记成「刚点的那个」，
 * 回调里打开弹层的一方从 [MorphSourceTracker.tapping] 取到它。
 */
fun Modifier.morphBlockSource(
    source: MorphBlockSource,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val anchor = source.anchor
    return this
        .then(if (anchor != null) Modifier.elementAnchor(anchor) else Modifier)
        .graphicsLayer {
            val s = source.pressScale
            scaleX = s
            scaleY = s
        }
        .clickable(
            interactionSource = source.interactionSource,
            indication = null,
            onClickLabel = onClickLabel,
            role = role,
        ) {
            val tracker = source.tracker
            if (tracker != null) tracker.tap(anchor, onClick) else onClick()
        }
}

/** 元素交出自己的外观（没有锚点时什么都不做）。 */
@Composable
fun MorphBlockSource.PublishAppearance(appearance: MorphBlockAppearance) {
    anchor?.PublishAppearance(appearance)
}

object MorphSheetDefaults {
    /** 和 MIUIX 底部弹窗一致。 */
    val CornerRadius: Dp = 28.dp
    val MaxWidth: Dp = 640.dp
    /** 色块的圆角与它离弹层左右边的距离。 */
    val HeaderCornerRadius: Dp = 22.dp
    val HeaderInset: Dp = 16.dp
    /** 色块上面拖动条那一条的高度。 */
    val HandleAreaHeight: Dp = 22.dp
    /** 正文的留白（底部另加导航条 / 输入法）。左右和色块对齐。 */
    val ContentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)

    @Composable
    fun backgroundColor(): Color = MiuixTheme.colorScheme.background

    @Composable
    fun handleColor(): Color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.2f)

    @Composable
    fun scrimColor(): Color = MiuixTheme.colorScheme.windowDimming
}

/**
 * 从元素长出来的底部弹层：顶上一块色块（元素长成的那块），下面是可滚动的正文。
 *
 * 生命周期和 MIUIX 的 `show` 一样：[visible] 变 false 时演完收起（缩回元素 / 滑出）再调 [onDismissed]，
 * 调用方在那时把它移出组合。调用方直接把它移出组合则立刻消失（元素同时放回来），用在「点了正文里的跳转」这类场合。
 *
 * 拖色块 / 拖动条 / 在正文顶端往下拖：弹层跟手往下走，松手时拖得够远或甩得够快就收起（缩回元素），否则弹回。
 * 返回键、点遮罩都走 [onDismissRequest]。
 *
 * @param anchor 点出它的元素（见 [MorphBlockSource]）；为 null 或元素没交 [MorphBlockAppearance] 时从底边滑上来。
 * @param headerBackground 色块的底，铺满父级、**必须不透明**（收起到元素那一端前它盖着元素的底）。
 *   块在长大，底按此刻的大小重排（渐变、水印跟着走）。
 * @param header 色块上的内容（透明底），按色块终态的宽度排版，高度决定色块的高。
 */
@Composable
fun MorphSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    onDismissed: () -> Unit,
    anchor: ElementAnchor?,
    headerBackground: @Composable BoxScope.() -> Unit,
    header: @Composable BoxScope.() -> Unit,
    contentPadding: PaddingValues = MorphSheetDefaults.ContentPadding,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    val host = rememberOverlayHost()
    if (host == null) {
        FallbackSheet(visible, onDismissRequest, onDismissed, headerBackground, header, content)
        return
    }
    // 所在页面被切走（换了底栏页、被别的页盖住）：整个移出，不演收起——覆盖层在根部，页面走了它不会跟着走
    if (!LocalPageVisible.current.value) {
        LaunchedEffect(Unit) { currentOnDismissed() }
        return
    }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motion = remember { MorphSheetMotion() }
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    SideEffect {
        motion.scope = scope
        motion.requestDismiss = { currentOnDismissRequest() }
        motion.dismissDragPx = with(density) { DismissDrag.toPx() }
        motion.dismissVelocityPx = with(density) { DismissVelocity.toPx() }
    }
    val appearance = anchor?.appearance as? MorphBlockAppearance
    // 覆盖层替元素画着的这段时间元素藏起来；离开组合（收起演完、被直接移出）立即交还
    anchor?.CoverWhile { motion.coversElement }
    LaunchedEffect(visible) {
        if (visible) {
            motion.open(anchor) { motion.canMorph(anchor, host) }
        } else {
            motion.close(anchor, host)
            currentOnDismissed()
        }
    }
    DisposableEffect(anchor) {
        onDispose {
            // 回弹交给元素后、元素还没弹回原位时被移出组合：动画随协程取消停在半路，元素会一直歪着。
            // 这里另起一个不跟组合走的协程把它放回原位
            if (motion.rebounding && anchor != null) {
                CoroutineScope(Dispatchers.Unconfined).launch { anchor.cancelRebound() }
            }
        }
    }
    val scrimColor = MorphSheetDefaults.scrimColor()
    OverlayLayer(
        interactive = visible,
        scrim = { scrimColor.copy(alpha = scrimColor.alpha * motion.scrimFraction) },
        onOutsideTap = { currentOnDismissRequest() },
        onBack = { currentOnDismissRequest() },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // 打开前（还在量尺寸）不画；收起落定那一帧停画——和元素藏 / 显读同一份状态
                .graphicsLayer { alpha = if (motion.drawing) 1f else 0f },
        ) {
            MorphSheetLayer(motion, host, anchor, appearance, contentPadding, headerBackground, header, content)
        }
    }
}

/** 没有同窗口宿主时：MIUIX 底部弹窗，色块直接排在内容上面。 */
@Composable
private fun FallbackSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    onDismissed: () -> Unit,
    headerBackground: @Composable BoxScope.() -> Unit,
    header: @Composable BoxScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    LaunchedEffect(visible) { if (!visible) currentOnDismissed() }
    BackHandler(enabled = visible) { onDismissRequest() }
    OverlayBottomSheet(show = visible, onDismissRequest = onDismissRequest) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(MorphSheetDefaults.HeaderCornerRadius))) {
            Box(Modifier.matchParentSize(), content = headerBackground)
            Box(content = header)
        }
        Column(Modifier.padding(top = 14.dp), content = content)
        Spacer(Modifier.size(16.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable
private fun MorphSheetLayer(
    motion: MorphSheetMotion,
    host: OverlayHostState,
    anchor: ElementAnchor?,
    appearance: MorphBlockAppearance?,
    contentPadding: PaddingValues,
    headerBackground: @Composable BoxScope.() -> Unit,
    header: @Composable BoxScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val backgroundColor = MorphSheetDefaults.backgroundColor()
    val handleColor = MorphSheetDefaults.handleColor()
    val topInset = WindowInsets.statusBars
        .union(WindowInsets.captionBar)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
        .getTop(density)
    val sheetCorner = with(density) { MorphSheetDefaults.CornerRadius.toPx() }
    val headerCorner = with(density) { MorphSheetDefaults.HeaderCornerRadius.toPx() }
    val elementCorner = with(density) { (appearance?.cornerRadius ?: 0.dp).toPx() }
    val maxWidth = with(density) { MorphSheetDefaults.MaxWidth.roundToPx() }
    val inset = with(density) { MorphSheetDefaults.HeaderInset.roundToPx() }
    val handleHeight = with(density) { MorphSheetDefaults.HandleAreaHeight.roundToPx() }
    val scroll = rememberScrollState()
    val dragModifier = Modifier.pointerInput(motion) {
        val tracker = VelocityTracker()
        var travelled = 0f
        detectVerticalDragGestures(
            onDragStart = {
                travelled = 0f
                tracker.resetTracking()
            },
            onDragEnd = { motion.release(tracker.calculateVelocity().y) },
            onDragCancel = { motion.release(0f) },
        ) { change, dy ->
            change.consume()
            // 弹层跟着手走，手指在它自己坐标里几乎不动：速度按累计位移算
            travelled += dy
            tracker.addPosition(change.uptimeMillis, Offset(0f, travelled))
            motion.dragBy(dy)
        }
    }
    val connection = remember(motion) { motion.nestedScrollConnection() }
    Layout(
        contents = listOf(
            {
                Box(Modifier.then(dragModifier), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(handleColor))
                }
            },
            {
                Column(
                    Modifier
                        .nestedScroll(connection)
                        .verticalScroll(scroll)
                        .padding(contentPadding)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)),
                    content = content,
                )
            },
            { MorphSheetBlock(motion, appearance, headerBackground, dragModifier) },
            { Box(Modifier.then(dragModifier), content = header) },
        ),
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val f = motion.frame ?: return@drawBehind
                val alpha = sheetBackgroundAlpha(f.progress)
                if (alpha <= 0f) return@drawBehind
                drawPath(sheetPath(f.sheet, f.sheetTopRadius, f.sheetBottomRadius), backgroundColor.copy(alpha = backgroundColor.alpha * alpha))
            },
    ) { (handleM, bodyM, blockM, headerM), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val sheetWidth = min(width, maxWidth)
        val left = (width - sheetWidth) / 2
        val headerWidth = (sheetWidth - inset * 2).coerceAtLeast(0)
        val handleP = handleM.first().measure(Constraints.fixed(sheetWidth, handleHeight))
        val headerP = headerM.first().measure(Constraints(minWidth = headerWidth, maxWidth = headerWidth))
        val bodyMax = (height - topInset - handleHeight - headerP.height).coerceAtLeast(0)
        val bodyP = bodyM.first().measure(Constraints(minWidth = sheetWidth, maxWidth = sheetWidth, maxHeight = bodyMax))
        val sheetHeight = handleHeight + headerP.height + bodyP.height
        val sheetTop = height - sheetHeight
        val geometry = MorphSheetGeometry(
            sheet = Rect(left.toFloat(), sheetTop.toFloat(), (left + sheetWidth).toFloat(), height.toFloat()),
            header = Rect(
                (left + inset).toFloat(), (sheetTop + handleHeight).toFloat(),
                (left + inset + headerWidth).toFloat(), (sheetTop + handleHeight + headerP.height).toFloat(),
            ),
            host = Size(width.toFloat(), height.toFloat()),
        )
        if (motion.geometry != geometry) motion.geometry = geometry
        // 元素此刻在哪：活着就读它（滚动、按压都跟着），不在了用最后一次看到的位置
        val element = elementRectOf(anchor, host)?.also { motion.lastElement = it } ?: motion.lastElement
        val elementSize = element?.let { IntSize(it.width.roundToInt(), it.height.roundToInt()) } ?: IntSize.Zero
        if (motion.elementSize != elementSize) motion.elementSize = elementSize
        val f = motion.computeFrame(
            geometry, element, elementCorner,
            appearance?.transform?.invoke() ?: ElementTransform.Identity,
            sheetCorner, headerCorner,
        )
        motion.frame = f
        val blockP = blockM.first().measure(
            Constraints.fixed(f.boxWidth.roundToInt().coerceAtLeast(1), f.boxHeight.roundToInt().coerceAtLeast(1)),
        )
        layout(width, height) {
            // ── 弹层（拖动条 + 正文）：终态位置排好，按此刻外框的宽度等比缩放、贴住外框左上角，裁到外框里 ──
            val sheet = geometry.sheet
            val sheetScale = (f.sheet.width / sheet.width).coerceIn(0.001f, 1f)
            val bodyAlpha = bodyAlpha(f.progress)
            fun placeInSheet(placeable: androidx.compose.ui.layout.Placeable, x: Int, y: Int) {
                placeable.placeWithLayer(x, y) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = sheetScale
                    scaleY = sheetScale
                    translationX = f.sheet.left + (x - sheet.left) * sheetScale - x
                    translationY = f.sheet.top + (y - sheet.top) * sheetScale - y
                    alpha = bodyAlpha
                    // 只有变形途中外框比弹层小，要裁；停稳、滑动、尺寸冲过头时外框都包得住它
                    clip = f.progress < 1f
                    // 此刻的外框换算回这个孩子自己（缩放前）的坐标
                    shape = MorphSheetClipShape(
                        Rect(
                            sheet.left - x, sheet.top - y,
                            sheet.left - x + f.sheet.width / sheetScale, sheet.top - y + f.sheet.height / sheetScale,
                        ),
                        f.sheetTopRadius / sheetScale, f.sheetBottomRadius / sheetScale,
                    )
                }
            }
            placeInSheet(handleP, left, sheetTop)
            placeInSheet(bodyP, left, sheetTop + handleHeight + headerP.height)

            // ── 色块：按此刻的块重排（缩放前的尺寸），绕块中心缩放到此刻的样子 ──
            val block = f.block
            val bw = blockP.width.toFloat()
            val bh = blockP.height.toFloat()
            val bx = block.center.x - bw / 2f
            val by = block.center.y - bh / 2f
            val ix = floor(bx).toInt()
            val iy = floor(by).toInt()
            val sx = block.width / bw
            val sy = block.height / bh
            blockP.placeWithLayer(ix, iy) {
                translationX = bx - ix
                translationY = by - iy
                scaleX = sx
                scaleY = sy
                clip = true
                shape = RoundedCornerShape(f.blockRadius)
            }

            // ── 色块上的内容：终态宽度排版，在块里按宽度缩放、贴左上角，跟块一起缩放，裁到块里 ──
            val contentScale = (bw / headerP.width.coerceAtLeast(1)).coerceAtMost(1f)
            val hx = geometry.header.left.toInt()
            val hy = geometry.header.top.toInt()
            headerP.placeWithLayer(hx, hy) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = sx * contentScale
                scaleY = sy * contentScale
                translationX = block.center.x - sx * bw / 2f - hx
                translationY = block.center.y - sy * bh / 2f - hy
                alpha = headerContentAlpha(f.progress)
                clip = f.progress < 1f
                shape = MorphSheetClipShape(
                    Rect(0f, 0f, bw / contentScale, bh / contentScale),
                    f.blockRadius / contentScale, f.blockRadius / contentScale,
                )
            }
        }
    }
}

/** 色块：元素的底 → 色块的底 → 元素的内容。尺寸由外层按此刻的块定（缩放前）。 */
@Composable
private fun MorphSheetBlock(
    motion: MorphSheetMotion,
    appearance: MorphBlockAppearance?,
    headerBackground: @Composable BoxScope.() -> Unit,
    dragModifier: Modifier,
) {
    Box(Modifier.then(dragModifier)) {
        if (appearance != null) {
            // 元素的底：色块的底不透明、盖满以后就不用画了
            Box(
                Modifier.matchParentSize().graphicsLayer { alpha = if (motion.progress < HeaderFillEnd) 1f else 0f },
                content = appearance.background,
            )
        }
        Box(
            Modifier.matchParentSize().graphicsLayer { alpha = headerFillAlpha(motion.progress) },
            content = headerBackground,
        )
        if (appearance != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        // 元素的内容按元素原尺寸排、居中：起点那一帧块就是元素，内容和元素逐像素重合
                        val size = motion.elementSize
                        val placeable = measurable.measure(Constraints.fixed(max(size.width, 0), max(size.height, 0)))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2)
                        }
                    }
                    .graphicsLayer { alpha = elementContentAlpha(motion.progress) },
                content = appearance.content,
            )
        }
    }
}

internal enum class MorphSheetMode { Pending, Morph, Slide }

/** 终态几何（覆盖层坐标）。 */
internal data class MorphSheetGeometry(val sheet: Rect, val header: Rect, val host: Size)

/** 这一帧（覆盖层坐标）。 */
internal class MorphSheetFrame(
    /** 弹层白底此刻的外框与上下圆角。 */
    val sheet: Rect,
    val sheetTopRadius: Float,
    val sheetBottomRadius: Float,
    /** 色块此刻在屏幕上的外框（含缩放）。 */
    val block: Rect,
    /** 色块缩放前的排版尺寸：元素那一端（含越过）是元素原尺寸，靠它缩放出按压 / 越过的形变。 */
    val boxWidth: Float,
    val boxHeight: Float,
    /** 色块缩放前的圆角。 */
    val blockRadius: Float,
    /** 尺寸进度：0 = 元素，1 = 弹层；滑入滑出时恒为 1。各层的淡入淡出都按它算。 */
    val progress: Float,
)

/** 收起时交还元素的那一下：越过了元素就带上剩下的形变和速度交给元素回弹。 */
private class MorphSheetHandoff(val from: ElementTransform?, val velocity: Float)

@Stable
internal class MorphSheetMotion {
    val center = Animatable(0f)
    val size = Animatable(0f)
    val slide = Animatable(0f)

    /** 手指往下拖的距离（像素，≥ 0）。变形时加在终态上：进度收到 0 时它的影响自然归零。 */
    var drag by mutableFloatStateOf(0f)
    var mode by mutableStateOf(MorphSheetMode.Pending)

    /** 覆盖层正替元素画着它：元素藏起来读它，覆盖层画不画也读它（见 [drawing]）。 */
    var coversElement by mutableStateOf(false)
    var drawing by mutableStateOf(false)
    var geometry by mutableStateOf<MorphSheetGeometry?>(null)
    var frame by mutableStateOf<MorphSheetFrame?>(null, neverEqualPolicy())
    var elementSize by mutableStateOf(IntSize.Zero)
    var lastElement: Rect? = null

    var scope: CoroutineScope? = null
    var requestDismiss: () -> Unit = {}
    var dismissDragPx = 0f
    var dismissVelocityPx = 0f
    private var settleJob: Job? = null
    private var releaseVelocity = 0f
    private var dismissing = false
    var rebounding = false
        private set

    val progress: Float get() = if (mode == MorphSheetMode.Morph) size.value else 1f

    val scrimFraction: Float
        get() {
            if (!drawing) return 0f
            val shown = when (mode) {
                MorphSheetMode.Morph -> size.value
                MorphSheetMode.Slide -> slide.value
                MorphSheetMode.Pending -> 0f
            }.coerceIn(0f, 1f)
            val sheetHeight = geometry?.sheet?.height ?: return shown
            return shown * (1f - (drag / sheetHeight.coerceAtLeast(1f)).coerceIn(0f, 1f))
        }

    fun canMorph(anchor: ElementAnchor?, host: OverlayHostState): Boolean {
        if (anchor?.appearance !is MorphBlockAppearance) return false
        val element = elementRectOf(anchor, host) ?: return false
        val g = geometry ?: return false
        // 元素得在屏上看得见一截，不然从屏外长出来不如直接滑上来
        return element.overlaps(Rect(Offset.Zero, g.host))
    }

    suspend fun open(anchor: ElementAnchor?, canMorph: () -> Boolean) {
        dismissing = false
        anchor?.cancelRebound()
        rebounding = false
        snapshotFlow { geometry != null }.first { it }
        if (mode == MorphSheetMode.Pending) mode = if (canMorph()) MorphSheetMode.Morph else MorphSheetMode.Slide
        if (mode == MorphSheetMode.Morph) {
            // 硬切：这一帧起覆盖层在元素那一端画元素（同一份底和内容、同样的按压形变），元素同一帧藏起来
            coversElement = true
            drawing = true
            coroutineScope {
                launch { center.animateTo(1f, OpenCenterSpring) }
                launch { size.animateTo(1f, OpenSizeSpring) }
            }
        } else {
            drawing = true
            slide.animateTo(1f, SlideOpenSpring)
        }
    }

    suspend fun close(anchor: ElementAnchor?, host: OverlayHostState) {
        dismissing = true
        settleJob?.cancel()
        val velocity = releaseVelocity
        releaseVelocity = 0f
        if (mode == MorphSheetMode.Morph) {
            val element = elementRectOf(anchor, host)
            val g = geometry
            val gone = element == null || g == null || !element.overlaps(Rect(Offset.Zero, g.host))
            if (gone && abs(size.value - 1f) < 0.02f && abs(center.value - 1f) < 0.02f) {
                // 元素不在了（翻页回收、滚出屏）而弹层是展开的：当场换成滑出。展开时两种画法是同一帧，看不出换手
                center.snapTo(1f)
                size.snapTo(1f)
                slide.snapTo(1f)
                mode = MorphSheetMode.Slide
                coversElement = false
            }
        }
        when (mode) {
            MorphSheetMode.Pending -> Unit
            MorphSheetMode.Slide -> {
                val distance = geometry?.sheet?.height?.coerceAtLeast(1f) ?: 1f
                slide.animateTo(0f, SlideCloseSpring, initialVelocity = -velocity.coerceAtLeast(0f) / distance)
                finish()
            }
            MorphSheetMode.Morph -> {
                val handoff = collapse(anchor, host, velocity)
                // 硬切：此刻覆盖层在元素那一端画的就是元素本身，同一帧里覆盖层停画、元素回来
                finish()
                val from = handoff.from
                if (from != null && anchor != null) {
                    rebounding = true
                    try {
                        anchor.rebound(from, handoff.velocity, CloseSpring)
                    } finally {
                        rebounding = false
                    }
                }
            }
        }
    }

    private suspend fun collapse(anchor: ElementAnchor?, host: OverlayHostState, velocity: Float): MorphSheetHandoff {
        // 往下甩着松手：这股劲交给收起（进度每秒的变化量），甩得越快收得越快
        val travel = handoffTravel(anchor, host).coerceAtLeast(1f)
        val start = if (velocity > 0f) -(velocity / travel).coerceAtMost(MaxReleaseProgressVelocity) else 0f
        var result: MorphSheetHandoff? = null
        coroutineScope {
            val springs = listOf(
                launch { size.animateTo(0f, CloseSpring, initialVelocity = start) },
                launch { center.animateTo(0f, CloseSpring, initialVelocity = start) },
            )
            result = snapshotFlow { handoffCheck(anchor, host) }.first { it != null }
            springs.forEach { it.cancel() }
        }
        return result ?: MorphSheetHandoff(null, 0f)
    }

    private fun handoffTravel(anchor: ElementAnchor?, host: OverlayHostState): Float {
        val g = geometry ?: return 1f
        val e = elementRectOf(anchor, host) ?: lastElement ?: return 1f
        return (g.header.translate(0f, drag).center - e.center).getDistance()
    }

    /**
     * 什么时候交还元素：
     * - 越过了元素（进度到了 0 以下）：带着此刻相对元素的形变和速度交给元素回弹；
     * - 没越过、已经和元素重合到 [HandoffPx] 以内且几乎停了：直接交还。
     */
    private fun handoffCheck(anchor: ElementAnchor?, host: OverlayHostState): MorphSheetHandoff? {
        val g = geometry ?: return MorphSheetHandoff(null, 0f)
        val live = elementRectOf(anchor, host)
        val e = live ?: lastElement ?: return MorphSheetHandoff(null, 0f)
        val target = g.header.translate(0f, drag)
        val cp = center.value
        val sp = size.value
        if (cp < 0f || sp < 0f) {
            if (live == null || e.width <= 0f || e.height <= 0f) return MorphSheetHandoff(null, 0f)
            // 元素那一端画的是色块（外框 = 元素按进度往终态色块插值），交给元素的形变照它算
            val from = ElementTransform(
                translation = (target.center - e.center) * cp,
                scaleX = lerp(e.width, target.width, sp) / e.width,
                scaleY = lerp(e.height, target.height, sp) / e.height,
            )
            // 回弹的进度 r：形变 = from × r。按越过得多的那个通道换算速度
            val (ref, v) = if (abs(sp) >= abs(cp)) sp to size.velocity else cp to center.velocity
            val r = if (abs(ref) < 1e-4f) 0f else v / ref
            return MorphSheetHandoff(from, r)
        }
        val travel = (target.center - e.center).getDistance()
        val grow = max(abs(target.width - e.width), abs(target.height - e.height))
        val near = cp * travel <= HandoffPx && sp * grow <= HandoffPx
        val still = abs(size.velocity) * grow <= HandoffSpeedPx && abs(center.velocity) * travel <= HandoffSpeedPx
        return if (near && still) MorphSheetHandoff(null, 0f) else null
    }

    private suspend fun finish() {
        coversElement = false
        drawing = false
        mode = MorphSheetMode.Pending
        drag = 0f
        center.snapTo(0f)
        size.snapTo(0f)
        slide.snapTo(0f)
    }

    fun dragBy(dy: Float) {
        if (dismissing || mode == MorphSheetMode.Pending) return
        settleJob?.cancel()
        drag = (drag + dy).coerceAtLeast(0f)
    }

    fun release(velocity: Float) {
        if (dismissing || mode == MorphSheetMode.Pending) return
        val g = geometry ?: return
        val threshold = min(g.sheet.height * 0.25f, dismissDragPx)
        if (velocity > dismissVelocityPx || (drag > threshold && velocity > -dismissVelocityPx / 2f)) {
            releaseVelocity = velocity
            requestDismiss()
        } else if (drag > 0f) {
            settleJob?.cancel()
            settleJob = scope?.launch {
                animate(drag, 0f, velocity, SettleSpring) { value, _ -> drag = value }
            }
        }
    }

    /** 正文的嵌套滚动：滚到顶还往下拖就拖弹层；弹层拖下来时往上滑先把弹层推回去。 */
    fun nestedScrollConnection(): NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y < 0f && drag > 0f) {
                val consumed = max(available.y, -drag)
                dragBy(consumed)
                return Offset(0f, consumed)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0f && source == NestedScrollSource.UserInput && !dismissing) {
                dragBy(available.y)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (drag > 0f) {
                release(available.y)
                return available
            }
            return Velocity.Zero
        }
    }

    fun computeFrame(
        g: MorphSheetGeometry,
        element: Rect?,
        elementCorner: Float,
        anchorTransform: ElementTransform,
        sheetCorner: Float,
        headerCorner: Float,
    ): MorphSheetFrame {
        val d = drag
        val sheetTarget = g.sheet.translate(0f, d)
        val headerTarget = g.header.translate(0f, d)
        if (mode != MorphSheetMode.Morph || element == null || element.width <= 0f || element.height <= 0f) {
            val offset = if (mode == MorphSheetMode.Slide) (1f - slide.value) * g.sheet.height else 0f
            val block = headerTarget.translate(0f, offset)
            return MorphSheetFrame(
                sheet = sheetTarget.translate(0f, offset),
                sheetTopRadius = sheetCorner,
                sheetBottomRadius = 0f,
                block = block,
                boxWidth = block.width,
                boxHeight = block.height,
                blockRadius = headerCorner,
                progress = 1f,
            )
        }
        val cp = center.value
        val sp = size.value
        // 元素交出来的形变（按压）只在元素那一端起作用，块长开时按尺寸进度减到零
        val weight = (1f - sp).coerceIn(0f, 1f)
        val ax = 1f + (anchorTransform.scaleX - 1f) * weight
        val ay = 1f + (anchorTransform.scaleY - 1f) * weight
        val tx = anchorTransform.translation.x * weight
        val ty = anchorTransform.translation.y * weight
        fun morph(target: Rect): Rect {
            val cx = lerp(element.center.x, target.center.x, cp) + tx
            val cy = lerp(element.center.y, target.center.y, cp) + ty
            val w = (lerp(element.width, target.width, sp) * ax).coerceAtLeast(1f)
            val h = (lerp(element.height, target.height, sp) * ay).coerceAtLeast(1f)
            return Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        }
        val sheet = morph(sheetTarget)
        val block = morph(headerTarget)
        val clamped = sp.coerceIn(0f, 1f)
        // 色块排版尺寸：越过元素时（进度 < 0）保持元素原尺寸、靠缩放缩小，和元素回弹时的样子一致；
        // 否则按此刻的块（去掉按压缩放）重排，底跟着块长大
        val boxWidth = if (sp <= 0f) element.width else block.width / ax
        val boxHeight = if (sp <= 0f) element.height else block.height / ay
        return MorphSheetFrame(
            sheet = sheet,
            sheetTopRadius = lerp(elementCorner, sheetCorner, clamped),
            sheetBottomRadius = lerp(elementCorner, 0f, clamped),
            block = block,
            boxWidth = boxWidth,
            boxHeight = boxHeight,
            blockRadius = lerp(elementCorner, headerCorner, clamped),
            progress = sp,
        )
    }
}

private fun elementRectOf(anchor: ElementAnchor?, host: OverlayHostState): Rect? {
    val rect = anchor?.surfaceBoundsInWindow ?: anchor?.boundsInWindow ?: return null
    return rect.translate(-host.originInWindow)
}

/** 圆角矩形（上下圆角可以不同），[rect] 可以超出自己的边界（裁剪用）。 */
private class MorphSheetClipShape(
    private val rect: Rect,
    private val topRadius: Float,
    private val bottomRadius: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(sheetPath(rect, topRadius, bottomRadius))
}

private fun sheetPath(rect: Rect, topRadius: Float, bottomRadius: Float): Path {
    val limit = min(rect.width, rect.height) / 2f
    val top = CornerRadius(topRadius.coerceIn(0f, limit))
    val bottom = CornerRadius(bottomRadius.coerceIn(0f, limit))
    return Path().apply {
        addRoundRect(RoundRect(rect, topLeft = top, topRight = top, bottomRight = bottom, bottomLeft = bottom))
    }
}

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

// ── 各层的淡入淡出，都按尺寸进度算：收起时原路倒放 ──

/** 白底：一开始就铺上（元素的底大多半透明，白底在它下面很快铺满）。 */
private fun sheetBackgroundAlpha(progress: Float): Float = smoothStep(progress / 0.04f)

/** 色块的底盖满元素的底的进度。 */
private const val HeaderFillEnd = 0.28f

private fun headerFillAlpha(progress: Float): Float = smoothStep(progress / HeaderFillEnd)

private fun elementContentAlpha(progress: Float): Float = 1f - smoothStep(progress / 0.2f)

private fun headerContentAlpha(progress: Float): Float = smoothStep((progress - 0.3f) / 0.4f)

private fun bodyAlpha(progress: Float): Float = smoothStep((progress - 0.35f) / 0.4f)

private fun responseSpring(damping: Float, response: Float, threshold: Float = 0.001f): SpringSpec<Float> {
    val omega = (2.0 * PI / response).toFloat()
    return spring(dampingRatio = damping, stiffness = omega * omega, visibilityThreshold = threshold)
}

// 展开：中心先到位、尺寸随后舒展（同顶栏圆钮变菜单的双弹簧），尺寸带一点点余量
private val OpenCenterSpring = responseSpring(damping = 0.9f, response = 0.34f)
private val OpenSizeSpring = responseSpring(damping = 0.86f, response = 0.42f)

// 收起：中心和尺寸同一根弹簧（不然块收好了还在滑），略欠阻尼——最后轻轻越过元素一点，
// 剩下的回弹交给元素自己（同一根弹簧），落进去而不是贴上去
private val CloseSpring = responseSpring(damping = 0.86f, response = 0.32f)
private val SlideOpenSpring = responseSpring(damping = 1f, response = 0.36f)
private val SlideCloseSpring = responseSpring(damping = 1f, response = 0.28f)
private val SettleSpring = responseSpring(damping = 0.9f, response = 0.3f, threshold = 0.5f)

/** 交还元素时块和元素最多差这么多像素。 */
private const val HandoffPx = 0.75f

/** 不越过直接交还时，块最多还在以这个速度（像素 / 秒）动。 */
private const val HandoffSpeedPx = 60f

/** 松手甩出的速度换成收起进度速度的上限（每秒）。 */
private const val MaxReleaseProgressVelocity = 2f

private val DismissDrag = 160.dp
private val DismissVelocity = 900.dp
