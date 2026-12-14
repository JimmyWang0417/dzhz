package com.xjtu.toolbox.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.captionBarPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.squircle.SquircleDefaults
import top.yukonga.miuix.kmp.squircle.addSquircleRect
import top.yukonga.miuix.kmp.squircle.isSquircleEnabled
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.getRoundedCorner
import top.yukonga.miuix.kmp.window.WindowDialog

/*
 * 同窗口的对话框：和 MIUIX WindowDialog 一样的外观（标题、副标题、内容、圆角、遮罩、边距、插图避让），
 * 但画在主窗口自己的根部覆盖层里（[OverlayLayer]），不再另开一个系统窗口。
 *
 * 为什么不用 WindowDialog：它是另一个窗口，和 App 不在同一帧上屏，也没法和页面里的元素交接——
 * 按钮 / 卡片「变成」对话框时，两边各在各的窗口里提交帧，交接那一下总有一两帧两份叠着或一份都没有。
 *
 * 两种动效：
 * - 给了 [ElementAnchor]（点出它的那个按钮 / 卡片 / 列表行），对话框从元素那里长出来、收起时缩回元素
 *   （容器变形）。元素用 [morphSource] 交出自己这一层的绘制，覆盖层在元素那一端照着画，
 *   和元素逐像素一样；覆盖层替它画着的这段时间元素藏起来（[CoverWhile]），
 *   「元素藏」和「覆盖层画」读同一份状态，同一帧切换——整段只有打开、收起落定两次硬切，没有交叉淡化。
 * - 没给锚点（或打开那一刻元素不在屏上），照 MIUIX DialogContentLayout 的默认动效：
 *   手机从底边滑上来、平板缩放淡入，遮罩同步，参数照抄 miuix 0.9.5（那份布局是 miuix 的内部函数，调不到）。
 *
 * 布局照抄 DialogContentLayout：手机贴底（离底 12dp + 导航条 / 输入法），平板居中、最高 2/3 屏；
 * 宽最多 420dp；圆角手机按屏幕圆角减边距（32..48dp）、平板 32dp；标题 title4 中粗居中，副标题 body1 居中。
 *
 * 调用处在别的窗口里（另一个 WindowDialog / 底部弹窗 / Popup 里面）或这个窗口没有覆盖层宿主（桌面端）时，
 * 退回原来的 [WindowDialog]。
 */

/**
 * 同窗口对话框。参数和 MIUIX `WindowDialog` 一一对应（换个名字就能替换），多一个 [anchor]。
 *
 * 和 WindowDialog 一样：[show] 变 false 时演完退场动画再消失，演完调 [onDismissFinished]；
 * 调用方直接把它移出组合（`if (x) MorphDialog(show = true)` 那种写法）则立刻消失、没有退场动画。
 * 要「缩回元素」就得让它留在组合里、改 [show]。
 *
 * 返回键、点外部都走 [onDismissRequest]；为 null 时两样都不关（和 WindowDialog 一样由调用方自己决定）。
 *
 * @param anchor 点出这个对话框的元素。元素外层挂 [morphSource] 才能逐像素接手；
 *   只挂了 [elementAnchor]、没交外观的，对话框照样从它的位置长出来，只是元素不藏、面板在它上面淡入淡出。
 *   元素的轮廓（圆角）要和屏幕上真看到的一致，见 [morphSource] 的 cornerRadius。
 */
@Composable
fun MorphDialog(
    show: Boolean,
    modifier: Modifier = Modifier,
    title: String? = null,
    titleColor: Color = DialogDefaults.titleColor(),
    summary: String? = null,
    summaryColor: Color = DialogDefaults.summaryColor(),
    backgroundColor: Color = DialogDefaults.backgroundColor(),
    anchor: ElementAnchor? = null,
    enableWindowDim: Boolean = true,
    onDismissRequest: (() -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    outsideMargin: DpSize = DialogDefaults.outsideMargin,
    insideMargin: DpSize = DialogDefaults.insideMargin,
    defaultWindowInsetsPadding: Boolean = true,
    maxWidth: Dp = DialogDefaults.MaxWidth,
    largeScreen: Boolean? = null,
    cornerRadius: Dp? = null,
    content: @Composable () -> Unit,
) {
    val host = rememberOverlayHost()
    if (host == null) {
        WindowDialog(
            show = show, modifier = modifier, title = title, titleColor = titleColor, summary = summary,
            summaryColor = summaryColor, backgroundColor = backgroundColor, enableWindowDim = enableWindowDim,
            onDismissRequest = onDismissRequest, onDismissFinished = onDismissFinished,
            outsideMargin = outsideMargin, insideMargin = insideMargin,
            defaultWindowInsetsPadding = defaultWindowInsetsPadding, maxWidth = maxWidth,
            largeScreen = largeScreen, cornerRadius = cornerRadius, content = content,
        )
        return
    }
    val motion = remember { InWindowDialogMotion() }
    // 打开那一刻决定走哪条路，之后一直走到收起演完：中途元素滚走、被删掉也不换路
    if (show && !motion.lastShow) {
        // 不订阅元素位置：元素每次排版都会更新它，读进组合的话列表一滚这里就跟着重组
        motion.fromElement = anchor != null && Snapshot.withoutReadObservation { anchor.boundsInWindow } != null
    }
    motion.lastShow = show
    val element = anchor?.takeIf { motion.fromElement }
    val appearance = element?.appearance as? LayerAppearance
    // 元素交出了外观才藏它：没交的话没人替它画，它得一直在，面板在它上面淡入淡出
    if (element != null && appearance != null) element.CoverWhile { motion.coversElement && !motion.lost }

    // 元素表面此刻在覆盖层里的位置：元素滚动、跟手时跟着动
    val startRect: () -> Rect? = {
        element?.let { (it.surfaceBoundsInWindow ?: it.boundsInWindow)?.translate(-host.originInWindow) }
    }
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val large = largeScreen ?: with(density) {
        windowInfo.containerSize.height.toDp() >= 480.dp && windowInfo.containerSize.width.toDp() >= 840.dp
    }
    val currentOnDismissFinished by rememberUpdatedState(onDismissFinished)

    LaunchedEffect(show, motion) {
        if (show) {
            motion.visible = true
            if (element == null) {
                coroutineScope {
                    launch { motion.enter.animateTo(1f, if (large) LargeEnterSpring else EnterSpring) }
                    launch { motion.dim.animateTo(1f, DimEnterSpec) }
                }
                return@LaunchedEffect
            }
            motion.lost = false
            motion.fade.snapTo(1f)
            // 对话框排好了才开始：同一个窗口，排好的下一帧就能接手，不用再等「真画出来」
            snapshotFlow { motion.end != null }.first { it }
            // 硬切之一：覆盖层从这一帧起在元素那一端画元素，元素同一帧藏起来
            motion.coversElement = true
            coroutineScope {
                launch { motion.center.animateTo(1f, OpenCenterSpring) }
                launch { motion.size.animateTo(1f, OpenSizeSpring) }
            }
        } else {
            if (!motion.visible) return@LaunchedEffect
            if (element == null) {
                coroutineScope {
                    launch { motion.enter.animateTo(0f, ExitSpec) }
                    launch { motion.dim.animateTo(0f, ExitSpec) }
                }
            } else if (startRect() == null || !motion.coversElement) {
                // 元素已经不在了（删掉、挪进别的分组）：没有地方可缩回，原地淡出
                motion.lost = true
                motion.fade.animateTo(0f, tween(LostFadeMs))
            } else {
                coroutineScope {
                    val springs = listOf(
                        launch { motion.size.animateTo(0f, CloseSpring) },
                        launch { motion.center.animateTo(0f, CloseSpring) },
                    )
                    // 终点：面板在屏幕上和元素重合到 HandoffPx 以内（临界阻尼的尾巴很长，不必等它爬到 0）
                    snapshotFlow {
                        val start = startRect() ?: return@snapshotFlow true
                        val end = motion.end ?: return@snapshotFlow true
                        val travel = (end.center - start.center).getDistance().coerceAtLeast(1f)
                        val grow = max(end.width - start.width, end.height - start.height).coerceAtLeast(1f)
                        abs(motion.center.value) <= HandoffPx / travel && abs(motion.size.value) <= HandoffPx * 2f / grow
                    }.first { it }
                    springs.forEach { it.cancel() }
                }
            }
            // 硬切之二：此刻覆盖层在元素那一端画的就是元素本身，同一帧里覆盖层停画、元素回来
            motion.coversElement = false
            motion.visible = false
            motion.center.snapTo(0f)
            motion.size.snapTo(0f)
            motion.end = null
            currentOnDismissFinished?.invoke()
        }
    }
    if (!show && !motion.visible) return

    val roundedCorner = getRoundedCorner()
    val endRadius = cornerRadius ?: if (large) DialogDefaults.CornerRadius
    else (roundedCorner - outsideMargin.width).coerceIn(32.dp, 48.dp)
    val endRadiusPx = with(density) { endRadius.toPx() }
    val topInset = with(density) {
        max(
            WindowInsets.statusBars.getTop(density),
            max(WindowInsets.captionBar.getTop(density), WindowInsets.displayCutout.getTop(density)),
        ).toDp()
    }
    val windowHeight = with(density) { windowInfo.containerSize.height.toDp() }
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val captionInsets = WindowInsets.captionBar
    val marginBottomPx = with(density) { outsideMargin.height.toPx() }
    val squircle = isSquircleEnabled()
    val dimColor = MiuixTheme.colorScheme.windowDimming
    val pane = title ?: summary ?: "对话框"
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val dismiss: () -> Unit = { currentOnDismissRequest?.invoke() }

    // 变形的这一帧：容器矩形、圆角、尺寸进度。只在绘制 / 图层阶段调用，不触发重组
    fun geometry(): MorphGeometry? {
        val end = motion.end ?: return null
        val start = startRect() ?: end
        val s = motion.size.value
        val t = s.coerceIn(0f, 1f)
        val top = with(density) { (appearance?.topCornerRadius ?: 0.dp).toPx() }
        val bottom = with(density) { (appearance?.bottomCornerRadius ?: 0.dp).toPx() }
        return MorphGeometry(motion.frame(start, end), end, lerp(top, endRadiusPx, t), lerp(bottom, endRadiusPx, t), s)
    }

    OverlayLayer(
        interactive = show,
        scrim = if (!enableWindowDim) null else ({
            val fraction = when {
                element == null -> motion.dim.value
                motion.lost -> motion.fade.value
                motion.coversElement -> motion.size.value
                else -> 0f
            }
            dimColor.copy(alpha = dimColor.alpha * fraction.coerceIn(0f, 1f))
        }),
        onOutsideTap = if (onDismissRequest != null) ({ dismiss() }) else null,
        onBack = if (onDismissRequest != null) dismiss else null,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (element == null) Modifier else Modifier
                        // 只在「激活」期画：打开前（还在排版）不画，收起落定的同一帧停画——和元素藏 / 显读同一份状态
                        .graphicsLayer { alpha = if (motion.lost) motion.fade.value else if (motion.coversElement) 1f else 0f }
                        .drawBehind {
                            // 面板：从元素的圆角、元素那块底的颜色长成对话框的圆角与底色
                            val g = geometry() ?: return@drawBehind
                            val panelAlpha = smoothStep(g.size / PanelFadeIn)
                            if (panelAlpha <= 0f) return@drawBehind
                            val from = appearance?.containerColor?.takeIf { it != Color.Unspecified } ?: backgroundColor
                            val color = lerp(from, backgroundColor, smoothStep(g.size / ColorBlend))
                            drawPath(squirclePath(g.rect, g.top, g.bottom, squircle), color.copy(alpha = color.alpha * panelAlpha))
                        },
                ),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (defaultWindowInsetsPadding) Modifier.imePadding().navigationBarsPadding().captionBarPadding()
                        else Modifier,
                    )
                    .padding(horizontal = outsideMargin.width)
                    .padding(top = topInset, bottom = outsideMargin.height),
            ) {
                val motionModifier = when {
                    element != null -> Modifier.graphicsLayer {
                        // 内容按对话框排好的样子画，整体缩放到此刻容器的宽度、顶边对齐，裁到容器里
                        val g = geometry()
                        if (g == null || motion.settled) return@graphicsLayer
                        val k = (g.rect.width / g.end.width).takeIf { it.isFinite() && it > 0f } ?: 1f
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = k
                        scaleY = k
                        translationX = g.rect.left - g.end.left
                        translationY = g.rect.top - g.end.top
                        alpha = smoothStep((g.size - ContentFadeStart) / ContentFadeLength)
                        shape = MorphClipShape(g.end.width, g.rect.height / k, g.top / k, g.bottom / k, squircle)
                        clip = true
                    }
                    large -> Modifier.graphicsLayer {
                        // 平板：缩放淡入（起始比例照 miuix startScale：最长边越长缩得越少，不小于 0.8）
                        val p = motion.enter.value
                        val longer = max(size.width, size.height)
                        val from = if (longer <= 0f) 0.8f else max(0.8f, 1f - 60f / longer)
                        val s = lerp(from, 1f, p)
                        scaleX = s
                        scaleY = s
                        alpha = p.coerceIn(0f, 1f)
                    }
                    else -> Modifier.layout { measurable, constraints ->
                        // 手机：从底边外滑上来，滑出的距离 = 自身高度 + 离底边距 + 底部插图
                        val placeable = measurable.measure(constraints)
                        val insetBottom = if (!defaultWindowInsetsPadding) 0 else max(
                            imeInsets.getBottom(this),
                            max(navInsets.getBottom(this), captionInsets.getBottom(this)),
                        )
                        val travel = placeable.height + marginBottomPx + insetBottom
                        layout(placeable.width, placeable.height) {
                            // 进度只在摆放时读：动画逐帧只重摆、不重新测量
                            val p = motion.enter.value
                            placeable.place(0, if (p >= 1f) 0 else ((1f - p) * travel).roundToInt())
                        }
                    }
                }
                CompositionLocalProvider(LocalDismissState provides dismiss) {
                    Column(
                        Modifier
                            .align(if (large) Alignment.Center else Alignment.BottomCenter)
                            .then(modifier)
                            .widthIn(max = maxWidth)
                            .heightIn(max = if (large) windowHeight * (2f / 3f) else Dp.Unspecified)
                            .onGloballyPositioned {
                                motion.end = Rect(it.positionInWindow() - host.originInWindow, it.size.toSize())
                            }
                            .then(motionModifier)
                            .closingInert(show)
                            // 对话框上的按下不落到遮罩上（遮罩那一下是「点外部关闭」）
                            .pointerInput(Unit) {}
                            .semantics { paneTitle = pane }
                            .then(
                                // 从元素长出来时面板由外层按此刻的容器画；标准动效时面板跟着对话框一起动
                                if (element != null) Modifier
                                else Modifier.drawBehind {
                                    drawPath(squirclePath(Rect(Offset.Zero, size), endRadiusPx, endRadiusPx, squircle), backgroundColor)
                                },
                            )
                            .padding(insideMargin.width, insideMargin.height),
                    ) {
                        if (title != null) {
                            Text(
                                text = title,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                color = titleColor,
                                fontSize = MiuixTheme.textStyles.title4.fontSize,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (summary != null) {
                            Text(
                                text = summary,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                color = summaryColor,
                                fontSize = MiuixTheme.textStyles.body1.fontSize,
                                textAlign = TextAlign.Center,
                            )
                        }
                        content()
                    }
                }
            }
            // 元素那一端：照元素交出来的绘制画一份元素，缩放到此刻容器的宽度、顶边对齐，面板长开时淡去
            if (appearance != null) {
                Spacer(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - smoothStep((geometry()?.size ?: 0f) / FaceFadeOut) }
                        .drawBehind {
                            val g = geometry() ?: return@drawBehind
                            val layer = appearance.layer
                            if (layer.isReleased || layer.size.width <= 0) return@drawBehind
                            val k = g.rect.width / layer.size.width
                            clipPath(squirclePath(g.rect, g.top, g.bottom, squircle)) {
                                translate(g.rect.left, g.rect.top) {
                                    scale(k, k, pivot = Offset.Zero) { drawLayer(layer) }
                                }
                            }
                        },
                )
            }
        }
    }
}

/**
 * 普通元素（列表行、卡片、按钮）交出来的外观：它自己这一层的绘制（逐帧录在 [layer] 里），
 * 外加圆角和底色——接手方在元素那一端照着画，面板从这个圆角、这个底色长出来。
 */
@Stable
class LayerAppearance internal constructor(internal val layer: GraphicsLayer) : ElementAppearance {
    /**
     * 元素可见表面上沿 / 下沿两角的圆角，要和屏幕上真看到的轮廓一致（包括被所在卡片裁出来的圆角）：
     * 覆盖层在元素那一端按这个轮廓画元素、长出面板，差了的话交接那一帧角上会变一下。
     */
    var topCornerRadius by mutableStateOf(0.dp)
        internal set
    var bottomCornerRadius by mutableStateOf(0.dp)
        internal set

    /** 元素所在那块底的颜色（例如列表行所在卡片的颜色）；[Color.Unspecified] 时面板直接用对话框底色。 */
    var containerColor by mutableStateOf(Color.Unspecified)
        internal set
}

/**
 * 挂在元素最外层：报告位置（[elementAnchor]），被接手时藏起来，并把自己这一层的绘制交给 [anchor]
 * （[LayerAppearance]），[MorphDialog] 之类的接手方照着画，和元素逐像素一样。
 *
 * @param cornerRadius 元素表面在屏幕上的圆角（见 [LayerAppearance.topCornerRadius]）：
 *   按钮就是按钮的圆角；卡片里的列表行没有自己的圆角，但贴着卡片上 / 下沿的那一行要按卡片的圆角给
 *   （用 [topCornerRadius] / [bottomCornerRadius] 分开给），中间的行是 0。
 * @param containerColor 元素所在那块底的颜色（见 [LayerAppearance.containerColor]）。
 */
@Composable
fun Modifier.morphSource(
    anchor: ElementAnchor,
    cornerRadius: Dp = 0.dp,
    containerColor: Color = Color.Unspecified,
    topCornerRadius: Dp = cornerRadius,
    bottomCornerRadius: Dp = cornerRadius,
): Modifier {
    val layer = rememberGraphicsLayer()
    val appearance = remember(layer) { LayerAppearance(layer) }
    SideEffect {
        appearance.topCornerRadius = topCornerRadius
        appearance.bottomCornerRadius = bottomCornerRadius
        appearance.containerColor = containerColor
    }
    anchor.PublishAppearance(appearance)
    return this
        .elementAnchor(anchor)
        .elementAnchorSurface(anchor)
        .drawWithContent {
            // 元素照常画自己；同一份绘制录下来，元素藏着的时候覆盖层也画得出它此刻的样子（含按压态）
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
}

/** 同窗口对话框的状态与动画（两条路共用一份，打开那一刻定下走哪条）。 */
@Stable
private class InWindowDialogMotion {
    var lastShow = false
    var fromElement = false

    /** 覆盖层组合着（打开到收起演完）。 */
    var visible by mutableStateOf(false)

    // ── 标准动效（照 miuix）：进度 0 → 1，遮罩单独一条 ──
    val enter = Animatable(0f)
    val dim = Animatable(0f)

    // ── 从元素长出来 ──

    /**
     * 覆盖层正替元素画着它。元素藏不藏读它，覆盖层画不画也读它：
     * 两边在同一个窗口、读同一份状态，打开那一帧一个藏一个出，收起落定那一帧一个停一个回来。
     */
    var coversElement by mutableStateOf(false)

    /** 收起时元素已经不在了（被删、被挪走）：原地淡出，不再往回缩。 */
    var lost by mutableStateOf(false)

    /** 对话框排好后的位置（覆盖层坐标）。 */
    var end by mutableStateOf<Rect?>(null)

    // 参考顶栏圆钮变菜单（CouiMenuMotion）：中心与尺寸各走一根弹簧，展开时中心先到、尺寸随后舒展；
    // 收起两者同一根临界阻尼弹簧，同步缩回元素
    val center = Animatable(0f)
    val size = Animatable(0f)
    val fade = Animatable(1f)

    val settled: Boolean
        get() = !center.isRunning && !size.isRunning && center.value == 1f && size.value == 1f

    fun frame(start: Rect, end: Rect): Rect {
        val c = androidx.compose.ui.geometry.lerp(start.center, end.center, center.value)
        val s = size.value
        val w = lerp(start.width, end.width, s).coerceAtLeast(0f)
        val h = lerp(start.height, end.height, s).coerceAtLeast(0f)
        return Rect(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f)
    }
}

private class MorphGeometry(val rect: Rect, val end: Rect, val top: Float, val bottom: Float, val size: Float)

/**
 * 退场途中的对话框不再收按下、也不再出现在无障碍树里：已经点过「确定」的按钮在收起动画里再点一下，
 * 不能把操作再做一遍。按下在最早一轮就吃掉，里面的按钮收不到。
 */
private fun Modifier.closingInert(show: Boolean): Modifier =
    if (show) this else this.clearAndSetSemantics {}.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

/** 内容层的裁剪：图层自己坐标里的「容器」，顶边对齐，宽是对话框排好的宽。 */
private class MorphClipShape(
    private val width: Float,
    private val height: Float,
    private val top: Float,
    private val bottom: Float,
    private val squircle: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(squirclePath(Rect(0f, 0f, width, height), top, bottom, squircle))
}

/** 和 MIUIX squircleSurface 同一条曲线（miuix-squircle 的 addSquircleRect），圆角随动画变。 */
private fun squirclePath(rect: Rect, top: Float, bottom: Float, squircle: Boolean): Path {
    val path = Path()
    val limit = minOf(rect.width, rect.height) / 2f
    val t = top.coerceIn(0f, limit)
    val b = bottom.coerceIn(0f, limit)
    path.addSquircleRect(rect.width, rect.height, t, t, b, b, SquircleDefaults.Extension, squircle)
    path.translate(rect.topLeft)
    return path
}

private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

// 弹簧写法同 CouiMenuMotion / miuix folmeSpring：damping + response（周期，秒）
private fun responseSpring(damping: Float, response: Float): SpringSpec<Float> {
    val omega = (2.0 * PI / response).toFloat()
    return spring(dampingRatio = damping, stiffness = omega * omega, visibilityThreshold = 0.001f)
}

/** miuix 的 DecelerateEasing(factor)：和 Android DecelerateInterpolator 同一条曲线。 */
private class DecelerateEasing(private val factor: Float) : Easing {
    override fun transform(fraction: Float): Float = 1f - (1f - fraction).pow(2f * factor)
}

// 标准动效：照 miuix 0.9.5 DialogMotion.Default（enterSpec / exitSpec / dimEnterSpec）
private val EnterSpring = responseSpring(damping = 0.82f, response = 0.3f)
private val LargeEnterSpring = responseSpring(damping = 0.8f, response = 0.3f)
private val ExitSpec = tween<Float>(200, easing = DecelerateEasing(1.5f))
private val DimEnterSpec = tween<Float>(300, easing = DecelerateEasing(1.5f))

// 从元素长出来：对话框比菜单大、走得远，比菜单的 0.25 / 0.40 稍慢一点、Q 弹收一点
private val OpenCenterSpring = responseSpring(damping = 0.9f, response = 0.32f)
private val OpenSizeSpring = responseSpring(damping = 0.86f, response = 0.42f)
// 收起用临界阻尼、中心和尺寸同一根：冲过头再回来的话，交还那几帧就是两份错开的元素
private val CloseSpring = responseSpring(damping = 1f, response = 0.3f)

/** 交还元素时面板中心离元素中心最多差这么多屏幕像素。 */
private const val HandoffPx = 0.75f

/** 面板在元素外观底下淡入完的尺寸进度：远早于元素外观开始变淡，中途不透底。 */
private const val PanelFadeIn = 0.05f

/** 面板底色从元素那块底的颜色换成对话框底色用掉的尺寸进度。 */
private const val ColorBlend = 0.35f

/** 元素外观淡完的尺寸进度。 */
private const val FaceFadeOut = 0.3f

/** 对话框内容在元素外观淡完之后才开始显出来（先出后进，不叠着）。 */
private const val ContentFadeStart = 0.3f
private const val ContentFadeLength = 0.45f

/** 元素不在了时原地淡出的时长。 */
private const val LostFadeMs = 180
