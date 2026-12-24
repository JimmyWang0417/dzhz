package com.xjtu.toolbox.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.layout.BottomSheetDefaults
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet as MiuixOverlayBottomSheet
import top.yukonga.miuix.kmp.squircle.SquircleDefaults
import top.yukonga.miuix.kmp.squircle.addSquircleRect
import top.yukonga.miuix.kmp.squircle.isSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/*
 * 元素长成底部弹层（容器变换）：课格、列表卡片、按钮这类元素点开后，自己长成弹层——
 * 有色块（[MorphSheet] 的 header）时元素长成弹层顶上的色块，弹层的白底从它四周铺开；
 * 没有色块时元素直接长成整张弹层。收起时整张弹层缩回元素。
 *
 * 和顶栏圆钮变菜单（coui/menu）、同窗口对话框（[MorphDialog]）同一套做法：
 * - 画在主窗口自己的根部覆盖层里（[OverlayLayer]），和元素同一个窗口、同一次绘制；
 * - 元素把自己此刻的样子整份交出来（[MorphAppearance]，见 MorphSource.kt：底、内容或录下来的那一层、
 *   按压的缩放与压暗、圆角的曲线、压在它身上的网格装饰），覆盖层在元素那一端用**同一份**东西画它，起点和终点都和元素本身一样；
 * - 覆盖层替它画着的这段时间元素藏起来（[ElementAnchor.CoverWhile]），「藏」和「画」读同一份状态
 *   （[MorphSheetMotion.coversElement]），整段只有打开、收起落定两次硬切，不做交叉淡化、不等帧；
 * - 元素有一截压在玻璃顶栏 / 底栏下面时，覆盖层只接手露在外面的那一截（[MorphAppearance.viewport]）：
 *   元素只藏这一截、压着的那截照常由元素自己画（顶栏照常把它糊开），覆盖层的裁剪框随块长大按几何放开，
 *   元素藏的那一块和裁剪框是同一个框（[morphSheetClip]），每个像素在任一帧只有一方在画；
 * - 课名 / 标题是两头共享的那一行字（[rememberMorphSharedText]）：从元素里的位置和字号一路插值到色块标题（或弹层标题），
 *   全程看得见；其余的字元素那头很快淡去、色块 / 正文那头随后淡入，两头有重叠，中间不空；
 * - 跟手返回：返回手势拖动时弹层沿同一条路往元素那边缩回去一截（或往下滑一截），取消弹回、确认接着手势的速度收完；
 * - 收起时如果还带着冲劲越过了元素，剩下的回弹交给元素自己演完（[ElementAnchor.rebound]）。
 *
 * 块里几层，自下而上：元素的底（按此刻的外框重排，跟着块一起长大）→ 色块的底（不透明，随尺寸进度盖上来）
 * → 元素的内容（元素原尺寸，居中，很快淡去；按压压暗、网格装饰跟着它；元素没给组合层时这一层是它录下来的绘制）
 * → 色块上的内容（终态尺寸，从块左上角按宽度缩放着长出来）→ 共享的那一行字。
 * 弹层白底和下面的正文另算一个外框，从元素长到终态，正文按宽度等比缩放、淡入。
 *
 * 退路：
 * - 这个窗口没有覆盖层宿主（桌面端、调用处在别的窗口里）：退回 MIUIX OverlayBottomSheet，色块直接排在内容上面；
 * - 有宿主但没有锚点 / 锚点上没有 [MorphAppearance] / 打开那一刻元素没有露在外面：同一个弹层从底边滑上来、滑下去；
 * - 收起那一刻元素已经不在了（翻页回收、被别的布局换掉）：变形当场换成滑出（完全展开时两者同一帧，看不出换手）。
 */

object MorphSheetDefaults {
    /** 和 MIUIX 底部弹窗一致。 */
    val CornerRadius: Dp = 28.dp
    val MaxWidth: Dp = 640.dp
    /** 色块的圆角与它离弹层左右边的距离（和正文左右留白对齐）。 */
    val HeaderCornerRadius: Dp = 22.dp
    val HeaderInset: Dp = 24.dp
    /** 色块上面拖动条那一条的高度。 */
    val HandleAreaHeight: Dp = 22.dp
    /** 正文的留白（底部另加导航条 / 输入法）。左右和色块对齐。 */
    val ContentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 16.dp)

    /** 带色块（课程详情）时弹层的底色。 */
    @Composable
    fun backgroundColor(): Color = MiuixTheme.colorScheme.background

    @Composable
    fun handleColor(): Color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.2f)

    @Composable
    fun scrimColor(): Color = MiuixTheme.colorScheme.windowDimming
}

/**
 * 从元素长出来的底部弹层：顶上可以有一块色块（元素长成的那块），下面是可滚动的正文；没有色块时元素长成整张弹层。
 *
 * 生命周期和 MIUIX 的 `show` 一样：[visible] 变 false 时演完收起（缩回元素 / 滑出）再调 [onDismissed]，
 * 调用方在那时把它移出组合。调用方直接把它移出组合则立刻消失（元素同时放回来），用在「点了正文里的跳转」这类场合。
 * 收起途中（[visible] 为 false）不收触摸：同一页上可以同时有一张在收、一张在开，各自对着自己的元素。
 *
 * 拖色块 / 拖动条 / 标题 / 在正文顶端往下拖：弹层跟手往下走，松手时拖得够远或甩得够快就收起（缩回元素），否则弹回。
 * 返回键（含跟手返回）、点遮罩都走 [onDismissRequest]。正文自己会滚动，内容里不要再套 verticalScroll。
 *
 * @param anchor 点出它的元素（见 [rememberMorphSource]）；为 null 或元素没交 [MorphAppearance] 时从底边滑上来。
 * @param headerBackground 色块的底，铺满父级、**必须不透明**（收起到元素那一端前它盖着元素的底）。
 *   块在长大，底按此刻的大小重排（渐变、水印跟着走）。null 且 [header] 也为 null 时没有色块。
 * @param header 色块上的内容（透明底），按色块终态的宽度排版，高度决定色块的高。
 *   标题那一行挂 [rememberMorphSharedText]，和元素里的课名接成同一行字。
 * @param title 弹层标题（和 MIUIX 底部弹窗一样居中，排在拖动条下面）；元素里挂了共享字的那一行飞成它。
 * @param allowDismiss 为 false 时不能拖下、点外部、按返回关掉（必须答完的调查），只能由调用方改 [visible]。
 * @param backgroundColor 弹层底色：有色块时默认 [MorphSheetDefaults.backgroundColor]，没有时和 MIUIX 底部弹窗一样。
 * @param fallbackToWindow 这个窗口没有同窗口宿主（桌面端）时退回哪种弹窗：false = OverlayBottomSheet
 *   （要在 miuix Scaffold 里才画得出来，页面里用）；true = 自带窗口的 WindowBottomSheet（挂在壳上、没有 Scaffold 的用）。
 */
@Composable
fun MorphSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    onDismissed: () -> Unit,
    anchor: ElementAnchor?,
    headerBackground: (@Composable BoxScope.() -> Unit)? = null,
    header: (@Composable BoxScope.() -> Unit)? = null,
    title: String? = null,
    allowDismiss: Boolean = true,
    backgroundColor: Color = if (header == null && headerBackground == null) {
        BottomSheetDefaults.backgroundColor()
    } else {
        MorphSheetDefaults.backgroundColor()
    },
    contentPadding: PaddingValues = MorphSheetDefaults.ContentPadding,
    fallbackToWindow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    val host = rememberOverlayHost()
    if (host == null) {
        // 没有同窗口宿主时也还是一条底部抽屉；和宿主路径一样登记，剪贴板提醒照样让路。
        // fallbackToWindow 时退回的是自带独立窗口的 WindowBottomSheet，按「另开窗口」登记
        TrackOpenDrawer(visible, separateWindow = fallbackToWindow)
        FallbackSheet(
            visible, onDismissRequest, onDismissed, title, allowDismiss, backgroundColor, fallbackToWindow,
            headerBackground, header, content,
        )
        return
    }
    // 所在页面被切走（换了底栏页、被别的页盖住）：整个移出，不演收起——覆盖层在根部，页面走了它不会跟着走
    if (!LocalPageVisible.current.value) {
        LaunchedEffect(Unit) { currentOnDismissed() }
        return
    }
    // 抽屉开着时剪贴板校园链接改走底部消息条（小岱气泡会被抽屉盖住），见 `OpenDrawers`
    TrackOpenDrawer(visible)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motion = remember { MorphSheetMotion() }
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    SideEffect {
        motion.scope = scope
        motion.requestDismiss = { currentOnDismissRequest() }
        motion.dismissDragPx = with(density) { DismissDrag.toPx() }
        motion.dismissVelocityPx = with(density) { DismissVelocity.toPx() }
        motion.allowDismiss = allowDismiss
    }
    val appearance = anchor?.appearance as? MorphAppearance
    // 覆盖层替元素画着的这段时间元素藏起来：元素压在顶栏 / 底栏下面的那截不藏，只藏覆盖层此刻画着的那一块
    // （和覆盖层的裁剪框同一个框）。离开组合（收起演完、被直接移出）立即交还
    anchor?.CoverWhile(
        active = { motion.coversElement },
        region = { motion.clip?.translate(host.originInWindow) },
    )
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
    val backGesture = remember(motion) { motion.backGesture() }
    OverlayLayer(
        interactive = visible,
        scrim = { scrimColor.copy(alpha = scrimColor.alpha * motion.scrimFraction) },
        // 不许关时点外部也吃掉（不落到页面上），返回键也拦住
        onOutsideTap = if (allowDismiss) ({ currentOnDismissRequest() }) else ({ }),
        onBack = if (allowDismiss) ({ currentOnDismissRequest() }) else ({ }),
        backGesture = backGesture.takeIf { allowDismiss },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // 打开前（还在量尺寸）不画；收起落定那一帧停画——和元素藏 / 显读同一份状态。
                // 元素有一截压在顶栏 / 底栏下面时只画露在外面的那一块（见 morphSheetClip）
                .graphicsLayer {
                    alpha = if (motion.drawing) 1f else 0f
                    val c = motion.clip
                    if (c != null) {
                        clip = true
                        shape = RectClipShape(c)
                    }
                },
        ) {
            MorphSheetLayer(
                motion, host, anchor, appearance, visible, title, backgroundColor, contentPadding, headerBackground, header, content,
            )
        }
    }
}

/** 没有同窗口宿主时：MIUIX 底部弹窗（页面里的 / 自带窗口的），色块直接排在内容上面，内容自己滚动。 */
@Composable
private fun FallbackSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    onDismissed: () -> Unit,
    title: String?,
    allowDismiss: Boolean,
    backgroundColor: Color,
    inWindow: Boolean,
    headerBackground: (@Composable BoxScope.() -> Unit)?,
    header: (@Composable BoxScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    LaunchedEffect(visible) { if (!visible) currentOnDismissed() }
    BackHandler(enabled = visible) { if (allowDismiss) onDismissRequest() }
    val smooth = if (isSquircleEnabled()) 1f else 0f
    val radius = with(LocalDensity.current) { MorphSheetDefaults.HeaderCornerRadius.toPx() }
    val body: @Composable () -> Unit = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (header != null || headerBackground != null) {
                Box(Modifier.fillMaxWidth().clip(MorphCornerShape(radius, radius, smooth))) {
                    if (headerBackground != null) Box(Modifier.matchParentSize(), content = headerBackground)
                    if (header != null) Box(content = header)
                }
            }
            Column(Modifier.padding(top = 14.dp), content = content)
            Spacer(Modifier.size(16.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
    if (inWindow) {
        WindowBottomSheet(
            show = visible,
            title = title,
            backgroundColor = backgroundColor,
            onDismissRequest = { if (allowDismiss) onDismissRequest() },
            allowDismiss = allowDismiss,
            content = body,
        )
    } else {
        MiuixOverlayBottomSheet(
            show = visible,
            title = title,
            backgroundColor = backgroundColor,
            onDismissRequest = { if (allowDismiss) onDismissRequest() },
            allowDismiss = allowDismiss,
            content = body,
        )
    }
}

@Composable
private fun MorphSheetLayer(
    motion: MorphSheetMotion,
    host: OverlayHostState,
    anchor: ElementAnchor?,
    appearance: MorphAppearance?,
    visible: Boolean,
    title: String?,
    backgroundColor: Color,
    contentPadding: PaddingValues,
    headerBackground: (@Composable BoxScope.() -> Unit)?,
    header: (@Composable BoxScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val hasHeader = header != null || headerBackground != null
    val handleColor = MorphSheetDefaults.handleColor()
    val titleColor = MiuixTheme.colorScheme.onSurface
    val topInset = WindowInsets.statusBars
        .union(WindowInsets.captionBar)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
        .getTop(density)
    val squircle = isSquircleEnabled()
    val sheetCorner = with(density) { MorphSheetDefaults.CornerRadius.toPx() }
    // 没有色块时元素长成整张弹层：「色块」就是弹层本身（上圆角、下直角）
    val headerCorner = if (hasHeader) with(density) { MorphSheetDefaults.HeaderCornerRadius.toPx() } else sheetCorner
    val headerBottomCorner = if (hasHeader) headerCorner else 0f
    val elementTop = with(density) { (appearance?.topCornerRadius ?: 0.dp).toPx() }
    val elementBottom = with(density) { (appearance?.bottomCornerRadius ?: 0.dp).toPx() }
    val elementSmooth = if (appearance?.smoothCorners == true) 1f else 0f
    val maxWidth = with(density) { MorphSheetDefaults.MaxWidth.roundToPx() }
    val inset = with(density) { MorphSheetDefaults.HeaderInset.roundToPx() }
    val handleHeight = with(density) { MorphSheetDefaults.HandleAreaHeight.roundToPx() }
    val overlayElementTitle = remember { MorphTextSlot() }
    val headerTitle = remember { MorphTextSlot() }
    val sheetTitle = remember { MorphTextSlot() }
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
            if (!motion.allowDismiss) return@detectVerticalDragGestures
            change.consume()
            // 弹层跟着手走，手指在它自己坐标里几乎不动：速度按累计位移算
            travelled += dy
            tracker.addPosition(change.uptimeMillis, Offset(0f, travelled))
            motion.dragBy(dy)
        }
    }
    val connection = remember(motion) { motion.nestedScrollConnection() }
    val pane = title ?: "弹层"
    val blockBackground: @Composable BoxScope.() -> Unit = headerBackground
        ?: { Box(Modifier.matchParentSize().background(backgroundColor)) }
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
                        .semantics { paneTitle = pane }
                        .overlayInitialFocus(visible)
                        .nestedScroll(connection)
                        .verticalScroll(scroll)
                        .padding(contentPadding)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)),
                    content = content,
                )
            },
            { MorphSheetBlock(motion, appearance, blockBackground, dragModifier, overlayElementTitle) },
            {
                if (header != null) {
                    Box(Modifier.then(dragModifier).onGloballyPositioned { headerTitle.root = it }) {
                        CompositionLocalProvider(LocalMorphTextSlot provides headerTitle) { header() }
                    }
                }
            },
            {
                if (title != null) {
                    // 弹层标题（和 MIUIX 底部弹窗一样）：这一行由下面的共享字统一画（元素里的那一行飞过来）
                    Box(
                        Modifier
                            .then(dragModifier)
                            .onGloballyPositioned { sheetTitle.root = it }
                            .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        CompositionLocalProvider(LocalMorphTextSlot provides sheetTitle) {
                            val shared = rememberMorphSharedText()
                            Text(
                                text = title,
                                modifier = Modifier.fillMaxWidth().then(shared.modifier),
                                color = titleColor,
                                fontSize = MiuixTheme.textStyles.title4.fontSize,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                onTextLayout = shared.onTextLayout,
                            )
                        }
                    }
                }
            },
        ),
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val f = motion.frame ?: return@drawBehind
                val alpha = sheetBackgroundAlpha(f.progress)
                if (alpha <= 0f) return@drawBehind
                val smooth = if (squircle) f.smoothness else 0f
                drawPath(
                    morphCornerPath(f.sheet, f.sheetTopRadius, f.sheetBottomRadius, smooth),
                    backgroundColor.copy(alpha = backgroundColor.alpha * alpha),
                )
            }
            .drawWithContent {
                drawContent()
                val f = motion.frame ?: return@drawWithContent
                val p = motion.placement ?: return@drawWithContent
                val elementTitle = appearance?.faceText(overlayElementTitle)
                drawSharedTitle(f, p, if (squircle) f.smoothness else 0f, elementTitle, if (hasHeader) headerTitle else sheetTitle, hasHeader)
            },
    ) { (handleM, bodyM, blockM, headerM, titleM), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val sheetWidth = min(width, maxWidth)
        val left = (width - sheetWidth) / 2
        val headerWidth = if (hasHeader) (sheetWidth - inset * 2).coerceAtLeast(0) else sheetWidth
        val handleP = handleM.first().measure(Constraints.fixed(sheetWidth, handleHeight))
        val headerP = headerM.firstOrNull()?.measure(Constraints(minWidth = headerWidth, maxWidth = headerWidth))
        val headerHeight = headerP?.height ?: 0
        val titleP = titleM.firstOrNull()?.measure(Constraints(minWidth = sheetWidth, maxWidth = sheetWidth))
        val titleHeight = titleP?.height ?: 0
        val bodyMax = (height - topInset - handleHeight - headerHeight - titleHeight).coerceAtLeast(0)
        val bodyP = bodyM.first().measure(Constraints(minWidth = sheetWidth, maxWidth = sheetWidth, maxHeight = bodyMax))
        val sheetHeight = handleHeight + headerHeight + titleHeight + bodyP.height
        val sheetTop = height - sheetHeight
        val sheetRect = Rect(left.toFloat(), sheetTop.toFloat(), (left + sheetWidth).toFloat(), height.toFloat())
        val geometry = MorphSheetGeometry(
            sheet = sheetRect,
            header = if (hasHeader) {
                Rect(
                    (left + inset).toFloat(), (sheetTop + handleHeight).toFloat(),
                    (left + inset + headerWidth).toFloat(), (sheetTop + handleHeight + headerHeight).toFloat(),
                )
            } else {
                sheetRect
            },
            host = Size(width.toFloat(), height.toFloat()),
        )
        if (motion.geometry != geometry) motion.geometry = geometry
        // 元素此刻在哪：活着就读它（滚动、按压都跟着），不在了用最后一次看到的位置
        val element = elementRectOf(anchor, host)?.also { motion.lastElement = it } ?: motion.lastElement
        val elementSize = element?.let { IntSize(it.width.roundToInt(), it.height.roundToInt()) } ?: IntSize.Zero
        if (motion.elementSize != elementSize) motion.elementSize = elementSize
        val f = motion.computeFrame(
            geometry, element, elementTop,
            appearance?.transform?.invoke() ?: ElementTransform.Identity,
            sheetCorner, headerCorner, elementSmooth,
            elementBottomCorner = elementBottom,
            headerBottomCorner = headerBottomCorner,
        )
        motion.frame = f
        // 元素露在外面的那块（覆盖层坐标）：只在变形时裁，滑入滑出整张都画
        val viewport = viewportOf(appearance, host)?.also { motion.lastViewport = it } ?: motion.lastViewport
        val visibleClip = if (motion.mode == MorphSheetMode.Morph && element != null && viewport != null) {
            morphSheetClip(viewport, element, f)
        } else null
        if (motion.clip != visibleClip) motion.clip = visibleClip
        val blockP = blockM.first().measure(
            Constraints.fixed(f.boxWidth.roundToInt().coerceAtLeast(1), f.boxHeight.roundToInt().coerceAtLeast(1)),
        )
        val bw = blockP.width.toFloat()
        val bh = blockP.height.toFloat()
        val contentScale = (bw / (headerP?.width ?: headerWidth).coerceAtLeast(1)).coerceAtMost(1f)
        val titleTop = sheetTop + handleHeight + headerHeight
        motion.placement = MorphSheetPlacement(
            boxWidth = bw,
            boxHeight = bh,
            elementOrigin = Offset(
                ((blockP.width - elementSize.width) / 2).toFloat(),
                ((blockP.height - elementSize.height) / 2).toFloat(),
            ),
            headerScale = contentScale,
            titleOrigin = Offset(left.toFloat(), titleTop.toFloat()),
            sheet = sheetRect,
        )
        layout(width, height) {
            val sheet = geometry.sheet
            val sheetScale = (f.sheet.width / sheet.width).coerceIn(0.001f, 1f)
            val bodyAlpha = if (hasHeader) bodyAlpha(f.progress) else plainBodyAlpha(f.progress)
            val smooth = if (squircle) f.smoothness else 0f
            val block = f.block
            val bx = block.center.x - bw / 2f
            val by = block.center.y - bh / 2f
            val sx = block.width / bw
            val sy = block.height / bh
            fun placeBlock() {
                // ── 色块：按此刻的块重排（缩放前的尺寸），绕块中心缩放到此刻的样子 ──
                val ix = floor(bx).toInt()
                val iy = floor(by).toInt()
                blockP.placeWithLayer(ix, iy) {
                    translationX = bx - ix
                    translationY = by - iy
                    scaleX = sx
                    scaleY = sy
                    clip = true
                    shape = MorphCornerShape(f.blockRadius, f.blockBottomRadius, smooth)
                }
            }
            // 没有色块时「色块」就是整张弹层的底：先排它，正文盖在上面
            if (!hasHeader) placeBlock()

            // ── 弹层（拖动条 + 标题 + 正文）：终态位置排好，按此刻外框的宽度等比缩放、贴住外框左上角，裁到外框里 ──
            fun placeInSheet(placeable: androidx.compose.ui.layout.Placeable, x: Int, y: Int, alpha: Float) {
                placeable.placeWithLayer(x, y) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = sheetScale
                    scaleY = sheetScale
                    translationX = f.sheet.left + (x - sheet.left) * sheetScale - x
                    translationY = f.sheet.top + (y - sheet.top) * sheetScale - y
                    this.alpha = alpha
                    // 只有变形途中外框比弹层小，要裁；停稳、滑动、尺寸冲过头时外框都包得住它
                    clip = f.progress < 1f
                    // 此刻的外框换算回这个孩子自己（缩放前）的坐标
                    shape = MorphSheetClipShape(
                        Rect(
                            sheet.left - x, sheet.top - y,
                            sheet.left - x + f.sheet.width / sheetScale, sheet.top - y + f.sheet.height / sheetScale,
                        ),
                        f.sheetTopRadius / sheetScale, f.sheetBottomRadius / sheetScale, smooth,
                    )
                }
            }
            placeInSheet(handleP, left, sheetTop, bodyAlpha)
            // 标题由共享字统一画，这里只排位置（它自己不画）
            titleP?.let { placeInSheet(it, left, titleTop, 1f) }
            placeInSheet(bodyP, left, titleTop + titleHeight, bodyAlpha)

            if (hasHeader) placeBlock()

            // ── 色块上的内容：终态宽度排版，在块里按宽度缩放、贴左上角，跟块一起缩放，裁到块里 ──
            if (headerP != null) {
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
                        f.blockRadius / contentScale, f.blockBottomRadius / contentScale, smooth,
                    )
                }
            }
        }
    }
}

/**
 * 色块：元素的底 → 色块的底 → 元素的内容（含按压压暗、网格装饰；元素没给组合层时是它录下来的那一层）。
 * 尺寸由外层按此刻的块定（缩放前）。
 */
@Composable
private fun MorphSheetBlock(
    motion: MorphSheetMotion,
    appearance: MorphAppearance?,
    headerBackground: @Composable BoxScope.() -> Unit,
    dragModifier: Modifier,
    elementTitle: MorphTextSlot,
) {
    Box(Modifier.then(dragModifier)) {
        val elementBackground = appearance?.background
        if (elementBackground != null) {
            // 元素的底：色块的底不透明、盖满以后就不用画了
            Box(
                Modifier.matchParentSize().graphicsLayer { alpha = if (motion.progress < HeaderFillEnd) 1f else 0f },
                content = elementBackground,
            )
        }
        Box(
            Modifier.matchParentSize().graphicsLayer { alpha = headerFillAlpha(motion.progress) },
            content = headerBackground,
        )
        if (appearance != null) {
            MorphFaceContent(
                appearance,
                elementTitle,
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
                    .onGloballyPositioned { elementTitle.root = it }
                    .graphicsLayer { alpha = elementContentAlpha(motion.progress) }
                    .drawWithContent {
                        drawContent()
                        // 按压压暗：元素自己画在按压缩放里面，这里也一样（跟着块的缩放）
                        val tint = appearance.highlight()
                        if (tint.alpha > 0f) drawRect(tint)
                        // 网格装饰不在元素的缩放里：按块此刻的缩放反过来缩回去，绕元素中心；只要压在元素身上的那一截
                        val decoration = appearance.decoration ?: return@drawWithContent
                        val f = motion.frame ?: return@drawWithContent
                        val p = motion.placement ?: return@drawWithContent
                        val kx = f.block.width / p.boxWidth
                        val ky = f.block.height / p.boxHeight
                        if (kx <= 0f || ky <= 0f) return@drawWithContent
                        withTransform({ scale(1f / kx, 1f / ky, pivot = center) }) { clipRect { decoration() } }
                    },
            )
        }
    }
}

/**
 * 共享的那一行字：元素那一份和标题那一份（色块标题，或没有色块时的弹层标题）各自的排版不动，
 * 整层缩放、平移到同一个位置和字号上，从元素里的样子一路插值到标题的样子；两份在中途换手
 * （一份淡出的同时另一份淡入，透明度之和恒为 1），所以任何一帧都有一行完整的字。
 * 元素没交共享字时标题跟着色块上 / 正文里的其他内容一起淡入。
 */
private fun DrawScope.drawSharedTitle(
    f: MorphSheetFrame,
    p: MorphSheetPlacement,
    smooth: Float,
    elementTitle: MorphTextSlot?,
    targetTitle: MorphTextSlot,
    inHeader: Boolean,
) {
    val block = f.block
    val sx = block.width / p.boxWidth
    val sy = block.height / p.boxHeight
    // 元素内容居中贴在块里（缩放前的块坐标），跟块一起绕块中心缩放
    val from = elementTitle?.let { slot ->
        val layout = slot.layout ?: return@let null
        val local = slot.inkLocal() ?: return@let null
        val ink = slot.inkInRoot() ?: return@let null
        val at = p.elementOrigin + ink.center
        SharedTextEnd(
            layout, local,
            Offset(block.center.x + (at.x - p.boxWidth / 2f) * sx, block.center.y + (at.y - p.boxHeight / 2f) * sy),
            sx, sy, slot.alpha,
        )
    }
    val targetLayout = targetTitle.layout
    val targetLocal = targetTitle.inkLocal()
    val targetInk = targetTitle.inkInRoot()
    val to = if (targetLayout == null || targetLocal == null || targetInk == null) null else if (inHeader) {
        // 色块内容（标题）挂在块的左上角，按 sx·contentScale 缩放
        val blockTopLeft = Offset(block.center.x - sx * p.boxWidth / 2f, block.center.y - sy * p.boxHeight / 2f)
        val hsx = sx * p.headerScale
        val hsy = sy * p.headerScale
        SharedTextEnd(
            targetLayout, targetLocal,
            Offset(blockTopLeft.x + targetInk.center.x * hsx, blockTopLeft.y + targetInk.center.y * hsy), hsx, hsy,
        )
    } else {
        // 弹层标题跟着弹层外框：终态位置按此刻外框的宽度等比缩放、贴住外框左上角（和 placeInSheet 同一个换算）
        val g = p.sheet
        val k = (f.sheet.width / g.width).coerceIn(0.001f, 1f)
        val at = p.titleOrigin + targetInk.center
        SharedTextEnd(
            targetLayout, targetLocal,
            Offset(f.sheet.left + (at.x - g.left) * k, f.sheet.top + (at.y - g.top) * k), k, k,
        )
    }
    if (from == null && to == null) return
    val clipShape = if (inHeader) {
        morphCornerPath(block, f.blockRadius * min(sx, sy), f.blockBottomRadius * min(sx, sy), smooth)
    } else {
        morphCornerPath(f.sheet, f.sheetTopRadius, f.sheetBottomRadius, smooth)
    }
    val toAlone = if (inHeader) headerContentAlpha(f.progress) else plainBodyAlpha(f.progress)
    clipPath(clipShape) {
        drawSharedTextFlight(from, to, f.progress.coerceIn(0f, 1f), sharedTitleSwap(f.progress), toAlone)
    }
}

internal enum class MorphSheetMode { Pending, Morph, Slide }

/** 终态几何（覆盖层坐标）。没有色块时 [header] 就是 [sheet]。 */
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
    /** 色块缩放前的上圆角。 */
    val blockRadius: Float,
    /** 尺寸进度：0 = 元素，1 = 弹层；滑入滑出时恒为 1。各层的淡入淡出都按它算。 */
    val progress: Float,
    /** 圆角曲线：0 = 圆弧（元素自己是圆弧时的起点），1 = miuix 平滑圆角（终态）。 */
    val smoothness: Float = 1f,
    /** 色块缩放前的下圆角（有色块时和上圆角一样；没有色块时从元素的下圆角收成弹层的直角）。 */
    val blockBottomRadius: Float = blockRadius,
)

/** 这一帧块里的排版（布局阶段定下，绘制共享字、网格装饰时用）。 */
internal class MorphSheetPlacement(
    /** 色块缩放前的排版尺寸（取整后）。 */
    val boxWidth: Float,
    val boxHeight: Float,
    /** 元素内容在块里（缩放前）的左上角。 */
    val elementOrigin: Offset,
    /** 色块内容（终态宽度排版）缩到此刻块宽的比例。 */
    val headerScale: Float,
    /** 弹层标题那一行（终态、未拖动）的左上角。 */
    val titleOrigin: Offset = Offset.Zero,
    /** 弹层终态（未拖动、未滑动）的外框：弹层里的东西按它排好、再缩放平移到此刻的外框。 */
    val sheet: Rect = Rect.Zero,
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

    /**
     * 跟手返回拖到哪了（0..1）：此刻的进度 = 动画值 × (1 − [PredictiveBackReach] × back)，
     * 弹层沿同一条路往元素那边缩回去一截（滑入的往下滑一截）。确认时并进动画值，取消时弹回 0。
     */
    var back by mutableFloatStateOf(0f)
    var mode by mutableStateOf(MorphSheetMode.Pending)

    /** 覆盖层正替元素画着它：元素藏起来读它，覆盖层画不画也读它（见 [drawing]）。 */
    var coversElement by mutableStateOf(false)
    var drawing by mutableStateOf(false)
    var geometry by mutableStateOf<MorphSheetGeometry?>(null)
    var frame by mutableStateOf<MorphSheetFrame?>(null, neverEqualPolicy())
    var placement by mutableStateOf<MorphSheetPlacement?>(null, neverEqualPolicy())
    var elementSize by mutableStateOf(IntSize.Zero)

    /**
     * 覆盖层此刻只画这一块（覆盖层坐标），元素也只藏这一块；null = 不裁（整块都由覆盖层画，元素整块藏着）。
     * 见 [morphSheetClip]。
     */
    var clip by mutableStateOf<Rect?>(null)
    var lastElement: Rect? = null
    var lastViewport: Rect? = null

    var scope: CoroutineScope? = null
    var requestDismiss: () -> Unit = {}
    var dismissDragPx = 0f
    var dismissVelocityPx = 0f
    var allowDismiss = true
    private var settleJob: Job? = null
    private var backJob: Job? = null
    private var releaseVelocity = 0f

    /** 跟手返回确认时的进度速度（每秒，≤ 0）：收起接着它走。 */
    private var backVelocity = 0f
    private var dismissing = false
    var rebounding = false
        private set

    private val backFactor: Float get() = 1f - PredictiveBackReach * back.coerceIn(0f, 1f)

    /** 此刻的中心 / 尺寸 / 滑入进度（含跟手返回）。 */
    val centerProgress: Float get() = center.value * backFactor
    val sizeProgress: Float get() = size.value * backFactor
    val slideProgress: Float get() = slide.value * backFactor

    val progress: Float get() = if (mode == MorphSheetMode.Morph) sizeProgress else 1f

    val scrimFraction: Float
        get() {
            if (!drawing) return 0f
            val shown = when (mode) {
                MorphSheetMode.Morph -> sizeProgress
                MorphSheetMode.Slide -> slideProgress
                MorphSheetMode.Pending -> 0f
            }.coerceIn(0f, 1f)
            val sheetHeight = geometry?.sheet?.height ?: return shown
            return shown * (1f - (drag / sheetHeight.coerceAtLeast(1f)).coerceIn(0f, 1f))
        }

    /** 元素此刻露在外面的那一截（覆盖层坐标）；整块都压着 / 不在了时为 null。 */
    private fun visiblePart(anchor: ElementAnchor?, host: OverlayHostState): Rect? {
        val element = elementRectOf(anchor, host) ?: return null
        val g = geometry ?: return null
        val area = viewportOf(anchor?.appearance as? MorphAppearance, host) ?: Rect(Offset.Zero, g.host)
        return element.takeIf { it.overlaps(area) }?.intersect(area)?.takeIf { it.width > 0f && it.height > 0f }
    }

    fun canMorph(anchor: ElementAnchor?, host: OverlayHostState): Boolean {
        // 锚点上没有能逐像素接手的外观：不从元素长出来（不盖在元素上淡入），直接滑上来
        if (anchor?.appearance !is MorphAppearance) return false
        // 元素得露出一截，不然从顶栏底下 / 屏外长出来不如直接滑上来
        return visiblePart(anchor, host) != null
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
        backJob?.cancel()
        val velocity = releaseVelocity
        releaseVelocity = 0f
        val fromBack = backVelocity
        backVelocity = 0f
        // 跟手返回拖到一半确认的：把手势的那一截并进动画值，从此刻的样子接着收
        if (back != 0f) {
            val k = backFactor
            center.snapTo(center.value * k)
            size.snapTo(size.value * k)
            slide.snapTo(slide.value * k)
            back = 0f
        }
        if (mode == MorphSheetMode.Morph) {
            val gone = visiblePart(anchor, host) == null
            if (gone && abs(size.value - 1f) < 0.02f && abs(center.value - 1f) < 0.02f) {
                // 元素不在了（翻页回收、滚出屏、滚到顶栏底下）而弹层是展开的：当场换成滑出。展开时两种画法是同一帧，看不出换手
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
                val start = if (fromBack < 0f) fromBack else -velocity.coerceAtLeast(0f) / distance
                slide.animateTo(0f, SlideCloseSpring, initialVelocity = start)
                finish()
            }
            MorphSheetMode.Morph -> {
                val handoff = collapse(anchor, host, velocity, fromBack)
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

    private suspend fun collapse(anchor: ElementAnchor?, host: OverlayHostState, velocity: Float, fromBack: Float): MorphSheetHandoff {
        // 往下甩着松手：这股劲交给收起（进度每秒的变化量），甩得越快收得越快；跟手返回确认的接着手势的速度
        val travel = handoffTravel(anchor, host).coerceAtLeast(1f)
        val start = when {
            fromBack < 0f -> fromBack.coerceAtLeast(-MaxReleaseProgressVelocity)
            velocity > 0f -> -(velocity / travel).coerceAtMost(MaxReleaseProgressVelocity)
            else -> 0f
        }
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
        back = 0f
        center.snapTo(0f)
        size.snapTo(0f)
        slide.snapTo(0f)
    }

    fun dragBy(dy: Float) {
        if (dismissing || !allowDismiss || mode == MorphSheetMode.Pending) return
        settleJob?.cancel()
        drag = (drag + dy).coerceAtLeast(0f)
    }

    fun release(velocity: Float) {
        if (dismissing || !allowDismiss || mode == MorphSheetMode.Pending) return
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

    /** 跟手返回：拖动时沿收起的路走一截，取消弹回，确认后由 [close] 接着手势的速度收完。 */
    fun backGesture(): OverlayBackGesture = object : OverlayBackGesture {
        override fun onStarted() {
            backJob?.cancel()
        }

        override fun onProgress(progress: Float) {
            if (dismissing || mode == MorphSheetMode.Pending) return
            backJob?.cancel()
            back = progress
        }

        override fun onCancelled() {
            if (dismissing || back == 0f) return
            backJob?.cancel()
            backJob = scope?.launch {
                animate(back, 0f, 0f, BackCancelSpring) { value, _ -> back = value }
            }
        }

        override fun onCommitted(velocity: Float) {
            if (dismissing) return
            // back 每秒涨 velocity，动画值方向上就是 −Reach × velocity（按此刻的位置折算）
            val base = if (mode == MorphSheetMode.Slide) slide.value else size.value
            backVelocity = -PredictiveBackReach * velocity * base
            // 调用方没有接着收起（onDismissRequest 没把 visible 改掉）时弹回去，不停在半路
            val s = scope ?: return
            backJob?.cancel()
            backJob = s.launch {
                withFrameNanos { }
                withFrameNanos { }
                if (!dismissing && back != 0f) {
                    backVelocity = 0f
                    animate(back, 0f, 0f, BackCancelSpring) { value, _ -> back = value }
                }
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
            if (available.y > 0f && source == NestedScrollSource.UserInput && !dismissing && allowDismiss) {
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
        elementSmooth: Float = 0f,
        elementBottomCorner: Float = elementCorner,
        headerBottomCorner: Float = headerCorner,
    ): MorphSheetFrame {
        val d = drag
        val sheetTarget = g.sheet.translate(0f, d)
        val headerTarget = g.header.translate(0f, d)
        if (mode != MorphSheetMode.Morph || element == null || element.width <= 0f || element.height <= 0f) {
            val offset = if (mode == MorphSheetMode.Slide) (1f - slideProgress) * g.sheet.height else 0f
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
                smoothness = 1f,
                blockBottomRadius = headerBottomCorner,
            )
        }
        val cp = centerProgress
        val sp = sizeProgress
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
            sheetBottomRadius = lerp(elementBottomCorner, 0f, clamped),
            block = block,
            boxWidth = boxWidth,
            boxHeight = boxHeight,
            blockRadius = lerp(elementCorner, headerCorner, clamped),
            progress = sp,
            smoothness = lerp(elementSmooth.coerceIn(0f, 1f), 1f, clamped),
            blockBottomRadius = lerp(elementBottomCorner, headerBottomCorner, clamped),
        )
    }
}

/**
 * 变形途中覆盖层只画哪一块（覆盖层坐标），元素也只藏这一块（见 [ElementAnchor.CoverWhile] 带 region 的那一版）；
 * null = 不裁。
 *
 * 打开那一帧就是元素露在外面的那一块（[viewport]：滚动区扣掉玻璃顶栏、底栏）：压着的那截仍由元素自己画、顶栏照常把它糊开，
 * 覆盖层画露着的那截，合起来和交接前逐像素一样。随着尺寸进度，框的每条边从 [viewport] 的边按比例推到
 * 「把元素、此刻的色块和弹层都包住」的地方（几何上放开，不按时间淡）：到 [ClipReleaseEnd] 时框已经包住所有东西，
 * 不再裁；元素压着的那截也在框扫过它的同时交给覆盖层，整段没有一帧两份都画或都不画。收起时原路倒回来。
 */
internal fun morphSheetClip(viewport: Rect, element: Rect, f: MorphSheetFrame): Rect? {
    val release = morphSmoothStep(f.progress / ClipReleaseEnd)
    if (release >= 1f) return null
    if (release <= 0f) return viewport
    // 要包住的东西：元素自己（压着的那截最后也要交给覆盖层）、此刻的色块和弹层白底；多留 1 像素抗锯齿的边
    val left = min(min(element.left, f.block.left), f.sheet.left) - 1f
    val top = min(min(element.top, f.block.top), f.sheet.top) - 1f
    val right = max(max(element.right, f.block.right), f.sheet.right) + 1f
    val bottom = max(max(element.bottom, f.block.bottom), f.sheet.bottom) + 1f
    val outer = Rect(min(viewport.left, left), min(viewport.top, top), max(viewport.right, right), max(viewport.bottom, bottom))
    return Rect(
        lerp(viewport.left, outer.left, release),
        lerp(viewport.top, outer.top, release),
        lerp(viewport.right, outer.right, release),
        lerp(viewport.bottom, outer.bottom, release),
    )
}

private fun elementRectOf(anchor: ElementAnchor?, host: OverlayHostState): Rect? {
    val rect = anchor?.surfaceBoundsInWindow ?: anchor?.boundsInWindow ?: return null
    return rect.translate(-host.originInWindow)
}

private fun viewportOf(appearance: MorphAppearance?, host: OverlayHostState): Rect? =
    appearance?.viewport?.invoke()?.translate(-host.originInWindow)

/** 覆盖层整层的裁剪框（覆盖层坐标，图层就铺满覆盖层）。 */
private class RectClipShape(private val rect: Rect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(rect)
}

/** 圆角矩形（上下圆角可以不同），[rect] 可以超出自己的边界（裁剪用）。 */
internal class MorphSheetClipShape(
    private val rect: Rect,
    private val topRadius: Float,
    private val bottomRadius: Float,
    private val smooth: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(morphCornerPath(rect, topRadius, bottomRadius, smooth))
}

/** 铺满自己的圆角矩形，曲线见 [morphCornerPath]。 */
internal class MorphCornerShape(
    private val topRadius: Float,
    private val bottomRadius: Float,
    private val smooth: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(morphCornerPath(Rect(Offset.Zero, size), topRadius, bottomRadius, smooth))
}

/**
 * 圆角矩形的路径。[smooth] = 0 是圆弧（和 `RoundedCornerShape` 同一个形状，元素自己用圆弧时的起点），
 * 1 是 miuix 的平滑圆角（`addSquircleRect`，和 squircleSurface / MIUIX 弹窗同一条曲线），中间按比例过渡：
 * 角的长度从 r 到 r × [SquircleDefaults.Extension]，贝塞尔控制柄从圆弧的比例到 squircle 的比例。
 */
internal fun morphCornerPath(rect: Rect, topRadius: Float, bottomRadius: Float, smooth: Float): Path {
    val path = Path()
    val w = rect.width
    val h = rect.height
    if (w <= 0f || h <= 0f) return path
    val s = smooth.coerceIn(0f, 1f)
    val halfMin = min(w, h) / 2f
    if (s <= 0f) {
        val top = CornerRadius(topRadius.coerceIn(0f, halfMin))
        val bottom = CornerRadius(bottomRadius.coerceIn(0f, halfMin))
        path.addRoundRect(RoundRect(rect, topLeft = top, topRight = top, bottomRight = bottom, bottomLeft = bottom))
        return path
    }
    if (s >= 1f) {
        val top = topRadius.coerceAtLeast(0f)
        val bottom = bottomRadius.coerceAtLeast(0f)
        path.addSquircleRect(w, h, top, top, bottom, bottom, SquircleDefaults.Extension, true)
        path.translate(rect.topLeft)
        return path
    }
    val ext = lerp(1f, SquircleDefaults.Extension, s)
    val t = (topRadius * ext).coerceIn(0f, halfMin)
    val b = (bottomRadius * ext).coerceIn(0f, halfMin)
    // 控制柄：圆弧是 (1 − 0.5523) × 角长；squircle 照 miuix addSquircleTilesRect 的算法（角越大越鼓一点）
    val threshold = halfMin * (PI.toFloat() / 4f)
    val range = halfMin - threshold
    val invRange = if (range > 0f) 1f / range else 0f
    fun handle(tile: Float): Float {
        val squircle = if (tile <= threshold) {
            tile * SquircleHandle
        } else {
            val weight = if (invRange <= 0f) 1f else ((tile - threshold) * invRange).coerceIn(0f, 1f)
            tile * (SquircleHandle + weight * SquircleHandleGrow)
        }
        return lerp(tile * (1f - CircleControl), squircle, s)
    }
    val x0 = rect.left
    val y0 = rect.top
    path.moveTo(x0 + t, y0)
    path.lineTo(x0 + w - t, y0)
    if (t > 0f) {
        val k = handle(t)
        path.cubicTo(x0 + w - k, y0, x0 + w, y0 + k, x0 + w, y0 + t)
    }
    path.lineTo(x0 + w, y0 + h - b)
    if (b > 0f) {
        val k = handle(b)
        path.cubicTo(x0 + w, y0 + h - k, x0 + w - k, y0 + h, x0 + w - b, y0 + h)
    }
    path.lineTo(x0 + b, y0 + h)
    if (b > 0f) {
        val k = handle(b)
        path.cubicTo(x0 + k, y0 + h, x0, y0 + h - k, x0, y0 + h - b)
    }
    path.lineTo(x0, y0 + t)
    if (t > 0f) {
        val k = handle(t)
        path.cubicTo(x0, y0 + k, x0 + k, y0, x0 + t, y0)
    }
    path.close()
    return path
}

// ── 各层的淡入淡出，都按尺寸进度算：收起时原路倒放 ──

/** 白底：一开始就铺上（元素的底大多半透明，白底在它下面很快铺满）。 */
private fun sheetBackgroundAlpha(progress: Float): Float = morphSmoothStep(progress / 0.04f)

/** 色块的底盖满元素的底的进度。 */
private const val HeaderFillEnd = 0.28f

private fun headerFillAlpha(progress: Float): Float = morphSmoothStep(progress / HeaderFillEnd)

/** 元素内容里除共享字以外的东西（地点、时间）：很快淡去。共享字不跟着淡。 */
private fun elementContentAlpha(progress: Float): Float = 1f - morphSmoothStep(progress / 0.2f)

/** 色块上除标题以外的内容（图标、学分）：元素的字快淡完时接着淡入，两头有一段重叠，中间不空一下。 */
private fun headerContentAlpha(progress: Float): Float = morphSmoothStep((progress - 0.12f) / 0.4f)

/** 有色块时的正文：色块先长出来，正文随后。 */
private fun bodyAlpha(progress: Float): Float = morphSmoothStep((progress - 0.35f) / 0.4f)

/** 没有色块时的正文（含拖动条）：元素就是整张弹层，元素的内容一淡正文就接上，两头重叠。 */
private fun plainBodyAlpha(progress: Float): Float = morphSmoothStep((progress - 0.12f) / 0.4f)

/** 裁剪框（元素露在外面的那块）放开到包住所有东西用掉的尺寸进度。 */
private const val ClipReleaseEnd = 0.25f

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
private val BackCancelSpring = responseSpring(damping = 1f, response = 0.3f)

/** 跟手返回拖到底时沿收起的路走掉多少（剩下的交给松手后的收起）。 */
internal const val PredictiveBackReach = 0.4f

/** 交还元素时块和元素最多差这么多像素。 */
private const val HandoffPx = 0.75f

/** 不越过直接交还时，块最多还在以这个速度（像素 / 秒）动。 */
private const val HandoffSpeedPx = 60f

/** 松手甩出的速度换成收起进度速度的上限（每秒）。 */
private const val MaxReleaseProgressVelocity = 2f

private val DismissDrag = 160.dp
private val DismissVelocity = 900.dp

// miuix-squircle（addSquircleTilesRect）的控制柄比例；圆弧的三次贝塞尔近似常数
private const val SquircleHandle = 0.357f
private const val SquircleHandleGrow = 0.09071523f
private const val CircleControl = 0.5522848f
