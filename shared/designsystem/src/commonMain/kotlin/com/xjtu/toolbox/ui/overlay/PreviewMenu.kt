// 交互和节奏改写自 Mochi `basic/menu/ContextMenuPreview.kt`、`basic/MochiContextMenu.kt`（c3a44e2，Apache-2.0，
// Copyright 2026 mochi-compose contributors，见 THIRD_PARTY_NOTICES.md）：抬起、避让、预览和入口画面交接的比例照原版。
//
// 改动：菜单用我们自己的 COUI 菜单，背景模糊取窗口采样源，画在根部覆盖层里；Mochi 的玻璃和下拉菜单都没有带进来。
package com.xjtu.toolbox.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.effect.smooth
import com.xjtu.toolbox.ui.glass.CouiMenuScope
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported
import com.xjtu.toolbox.ui.glass.coui.isSyntheticRelease
import com.xjtu.toolbox.ui.glass.coui.menu.CouiMenuSlide
import com.xjtu.toolbox.ui.glass.coui.menu.LocalCouiMenuBackdrop
import com.xjtu.toolbox.ui.glass.coui.menu.LocalCouiMenuSlide
import com.xjtu.toolbox.ui.glass.coui.menu.Menu
import com.xjtu.toolbox.ui.glass.coui.menu.couiMenuAnchor
import com.xjtu.toolbox.ui.glass.coui.menu.rememberCouiKawaseBlur
import com.xjtu.toolbox.ui.glass.coui.menu.rememberCouiMenuAnchor
import com.xjtu.toolbox.ui.glass.rememberCouiMenuEntries
import com.xjtu.toolbox.ui.glass.toCouiMenuItems
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 长按一条，它浮起来、旁边出菜单；手指不用抬，滑到选项上松手就选中。电脑上是右键。
 *
 * 用法：
 * ```
 * val menu = rememberPreviewMenu()
 * PreviewMenu(menu) { option("删除") { … } }
 * Row(Modifier.previewMenuAnchor(menu).appCombinedClickable(onClick = …, onLongClick = menu::open))
 * ```
 * 长按、右键、读屏的「长按」动作都由那一条自己的 [com.xjtu.toolbox.ui.input.appCombinedClickable] 给，
 * 所以长按用来多选、拖动排序的页面不受影响：不挂就是了。
 */
@Stable
class PreviewMenuState internal constructor(private val context: GraphicsContext) {
    var isOpen by mutableStateOf(false)
        private set
    internal var coordinates: LayoutCoordinates? = null

    /** 位置，以及浮层替它画着时把它藏起来（见 [ElementAnchor.CoverWhile]）。 */
    internal val anchor = ElementAnchor()

    /** 浮起来的那份画的就是它。列表里每条都有一个菜单，所以第一次打开才建，一直留到这一条离开界面。 */
    internal var layer: GraphicsLayer? by mutableStateOf(null)
        private set

    /** 浮层开着，原处每画一次都录进 [layer]。 */
    internal var recording by mutableStateOf(false)
    internal val slide = CouiMenuSlide()
    internal var fingerDown = false

    /** 手指此刻在哪、菜单弹出来那一刻在哪（这一条自己的坐标）。 */
    internal var finger = Offset.Zero
    internal var openedAt = Offset.Zero

    /** 打开时手指还按着：接下来的滑动归菜单。 */
    internal var sliding = false

    /** 手指真的滑开过。没滑开就松手只是把菜单留着：条目靠下时菜单会弹在手指底下，不能一抬手就选中。 */
    internal var slid = false

    fun open() {
        sliding = fingerDown
        openedAt = finger
        slid = false
        // 这一刻就开始录，不等组合：下一帧浮层接手时那一层已经是画好的
        record(true)
        isOpen = true
    }

    fun close() {
        isOpen = false
    }

    internal fun record(on: Boolean) {
        if (on && layer == null) layer = context.createGraphicsLayer()
        recording = on
    }

    internal fun release() {
        layer?.let(context::releaseGraphicsLayer)
        layer = null
    }
}

@Composable
fun rememberPreviewMenu(): PreviewMenuState {
    val context = LocalGraphicsContext.current
    val state = remember(context) { PreviewMenuState(context) }
    DisposableEffect(state) { onDispose { state.release() } }
    return state
}

/** 挂在被长按的那一条最外层，要排在点击修饰符前面。 */
fun Modifier.previewMenuAnchor(state: PreviewMenuState): Modifier = this
    .onGloballyPositioned { state.coordinates = it }
    .pointerInput(state) {
        val slop = maxOf(viewConfiguration.touchSlop, SlideSlop.toPx())
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.pressed || it.previousPressed } ?: continue
                state.fingerDown = change.pressed
                state.finger = change.position
                if (!state.sliding) continue
                // 被系统打断（来电、截屏）：不是松手，不能把滑到的那一项执行了
                val interrupted = event.isSyntheticRelease()
                // 列表和这一条自己都不该再理会这根手指
                event.changes.forEach { it.consume() }
                if ((change.position - state.openedAt).getDistance() > slop) state.slid = true
                if (!change.pressed) {
                    state.sliding = false
                    state.slide.onRelease?.invoke(interrupted || !state.slid || !state.isOpen)
                } else if (state.slid) state.coordinates?.takeIf { it.isAttached }?.let { state.slide.onMove?.invoke(it.localToWindow(change.position)) }
            }
        }
    }
    // 藏起来只是透明，照样画着：安卓上有一帧没画到的图层，里面的内容会被系统清掉，浮层就只剩一块白底
    .elementAnchor(state.anchor)
    .drawWithContent {
        // 自己总是直接画，不经过录下来的那一层：收起后那一层停录、释放，都不影响原处
        drawContent()
        if (state.recording) state.layer?.record { this@drawWithContent.drawContent() }
    }

/**
 * 菜单和浮起来的那一条，写在挂了 [previewMenuAnchor] 的那一条旁边。
 *
 * 不给 [preview] 时那一条原样抬起来：太高就只留放得下的一段，字不缩小，截断的那头渐隐。
 *
 * @param cornerRadius 那一条自己的圆角；[containerColor] 是浮起来的底，列表里的行本身没有底色，要给所在卡片的颜色。
 * @param sourceColor 那一条自己的底色（课程的颜色），变成 [preview] 时外框从这个颜色过渡到 [containerColor]；没有就不给。
 * @param header 菜单最上面的说明，例如这条消息属于哪一类。
 * @param accessory 浮在上面的一条，例如评论的表情回应；能点，点完自己调 [PreviewMenuState.close]。
 * @param preview 比那一条更大的预览（文件首页、全文）；不给就只把那一条抬起来。里面不接触摸。
 */
@Composable
fun PreviewMenu(
    state: PreviewMenuState,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = Color.Unspecified,
    sourceColor: Color = Color.Unspecified,
    header: String? = null,
    accessory: (@Composable () -> Unit)? = null,
    preview: (@Composable () -> Unit)? = null,
    items: CouiMenuScope.() -> Unit,
) {
    // 页面被切走，浮层不会跟着走，自己收掉
    val pageVisible = LocalPageVisible.current.value
    val open = state.isOpen && pageVisible
    val progress = remember { Animatable(0f) }
    LaunchedEffect(open, pageVisible) {
        if (!pageVisible) { state.close(); progress.snapTo(0f) }
        else progress.animateTo(
            if (open) 1f else 0f,
            if (open) spring(0.754f, 400f, visibilityThreshold = 0.001f) else spring(1f, 340f, visibilityThreshold = 0.0005f),
        )
    }
    val shown = open || (pageVisible && progress.value > 0f)
    SideEffect { if (!shown) state.record(false) }
    if (!shown) return
    // 浮层画不画、原处藏不藏，读的都是这一个：同一帧换手，头尾都不会空一帧或叠两份。
    // 进度为 0 时浮起来的那份和原处一模一样，换过去看不出来
    val lifted = { progress.value > 0f && state.layer != null }
    state.anchor.CoverWhile(lifted)
    val entries = rememberCouiMenuEntries(items)
    val host = rememberOverlayHost()
    val density = LocalDensity.current
    val menuItems = entries.toCouiMenuItems()
    // 菜单项高 40dp、上下各 8dp、分隔线约 8dp、说明一行约 32dp，见 COUI 菜单的尺寸
    val menuHeight = with(density) {
        (40.dp * menuItems.size + 16.dp + 8.dp * menuItems.count { it.dividerBefore } + if (header == null) 0.dp else 32.dp).toPx()
    }
    val safe = WindowInsets.safeDrawing
    val fill = containerColor.takeOrElse { AppCardColor }
    val dark = LocalIsDarkTheme.current
    val drawn = OverlayLayer(interactive = open, onOutsideTap = { state.close() }, onBack = state::close) {
        val origin = host?.originInWindow ?: Offset.Zero
        val anchor = state.anchor.boundsInWindow?.translate(-origin) ?: Rect.Zero
        var target by remember { mutableStateOf(anchor) }
        var skipped by remember { mutableStateOf(0f) }
        var box by remember { mutableStateOf(Size.Zero) }
        PreviewVeil(LocalCouiMenuBackdrop.current.takeIf { couiEffectsSupported }, dark) { progress.value.coerceIn(0f, 1f) }
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                val motion = PreviewMotion({ progress.value }, lifted, { anchor }, { target }, { skipped }, rich = preview != null)
                PreviewFrame(motion, cornerRadius, fill, sourceColor.takeOrElse { fill })
                Box(Modifier.previewContent(motion, cornerRadius)) { preview?.invoke() }
                Spacer(Modifier.previewFace(motion, state, cornerRadius, fill))
                if (accessory != null) AccessoryBar({ if (lifted()) progress.value else 0f }, fill, accessory)
            },
        ) { measurables, constraints ->
            box = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val margin = 16.dp.toPx()
            val bar = measurables.getOrNull(3)?.measure(Constraints(maxWidth = (box.width - margin * 2f).toInt().coerceAtLeast(1)))
            val barRoom = bar?.let { it.height + AccessoryGap.roundToPx() } ?: 0
            val top = safe.getTop(this) + margin + barRoom
            // COUI 菜单自己要离屏幕下沿 48dp 才肯往下弹
            val bottom = box.height - max(safe.getBottom(this) + 52.dp.toPx(), margin)
            val room = (bottom - top - MenuGap.toPx() - menuHeight).coerceAtLeast(72.dp.toPx())
            val tray = measurables[1].measure(
                Constraints(maxWidth = min(box.width - margin * 2f, 420.dp.toPx()).toInt().coerceAtLeast(1), maxHeight = room.toInt()),
            ).takeIf { preview != null }
            val below = MenuGap.toPx() + menuHeight
            if (tray != null) {
                target = liftedRect(anchor, Size(tray.width.toFloat(), tray.height.toFloat()), box, top, bottom, margin, below, room)
            } else {
                val slice = liftedSlice(anchor, box, top, margin, room)
                skipped = slice.top - anchor.top
                target = liftedRect(slice, slice.size, box, top, bottom, margin, below, room)
            }
            val frame = measurables[0].measure(constraints)
            val face = measurables[2].measure(Constraints.fixed(anchor.width.roundToInt().coerceAtLeast(1), anchor.height.roundToInt().coerceAtLeast(1)))
            layout(constraints.maxWidth, constraints.maxHeight) {
                frame.place(0, 0)
                tray?.place(0, 0)
                face.place(0, 0)
                bar?.place(
                    (target.center.x - bar.width / 2f).coerceIn(margin, max(margin, box.width - margin - bar.width)).toInt(),
                    (target.top - barRoom).toInt(),
                )
            }
        }
        if (box != Size.Zero) {
            val menuAnchor = rememberCouiMenuAnchor()
            // 上下各放宽一道缝：菜单贴着这个框摆，和浮起来的那一条之间就空出来了
            val gap = with(density) { MenuGap.roundToPx() }
            Box(
                Modifier
                    .offset { IntOffset(target.left.toInt(), target.top.toInt() - gap) }
                    .size(with(density) { target.width.toDp() }, with(density) { target.height.toDp() } + MenuGap * 2)
                    .couiMenuAnchor(menuAnchor),
            ) {
                CompositionLocalProvider(LocalCouiMenuSlide provides state.slide, LocalCouiDarkTheme provides dark) {
                    Menu(
                        expanded = open,
                        onDismissRequest = state::close,
                        items = menuItems,
                        onItemClick = { state.close(); it.value() },
                        anchor = menuAnchor,
                        headerText = header,
                        headerTextAlign = TextAlign.Start,
                    )
                }
            }
        }
    }
    // 这个窗口没有覆盖层（对话框里）：不浮起来，免得藏了又画不出来
    if (!drawn) SideEffect { state.close() }
}

private val MenuGap = 10.dp

/** 长按以后手指挪开这么远才算在滑选，按着不动的抖动不算。 */
private val SlideSlop = 12.dp
private val AccessoryGap = 8.dp
private const val LiftScale = 1.02f

/** 太长的那一条被截断时，断口渐隐多高。 */
private val SliceFade = 40.dp

/** 预览浮起来以后的圆角。 */
private val PreviewRadius = 20.dp

/** 背景模糊加一层压暗；没有采样源时只压暗，压得重一点。 */
@Composable
private fun PreviewVeil(backdrop: CouiBackdrop?, dark: Boolean, alpha: () -> Float) {
    val scrim = Color.Black.copy(alpha = if (backdrop == null) (if (dark) 0.5f else 0.32f) else if (dark) 0.3f else 0.12f)
    if (backdrop == null) {
        Spacer(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = alpha()) })
        return
    }
    backdrop.RetainWhileComposed()
    val blur = rememberCouiKawaseBlur(backdrop, MiuixTheme.colorScheme.surface, VeilBlurLevel)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    Spacer(
        Modifier.fillMaxSize().onGloballyPositioned { coordinates = it }.graphicsLayer { this.alpha = alpha() }.drawBehind {
            coordinates?.let { blur.draw(this, it) }
            drawRect(scrim)
        },
    )
}

/** COUI 模糊的引擎等级，菜单是 160；这里背景还要认得出是哪一页，轻一些。 */
private const val VeilBlurLevel = 80

/**
 * 浮起来的那一块此刻在哪、多大。外框一块、预览一层、那一条自己一层，都照它摆：
 * 外框从原处连续长到停的地方，那一条先淡出、预览再淡入，收起时倒着走一遍，最后一帧就是原处的样子。
 */
private class PreviewMotion(
    private val progress: () -> Float,
    val shown: () -> Boolean,
    private val from: () -> Rect,
    private val to: () -> Rect,
    /** 停下来时那一条上面被截掉多少。 */
    private val skipped: () -> Float,
    /** 有单独的预览；没有就只把那一条抬起来。 */
    val rich: Boolean,
) {
    val rect: Rect
        get() {
            val p = progress()
            val rect = lerpRect(from(), to(), p)
            if (rich) return rect
            val grow = lerp(1f, LiftScale, p)
            return Rect(rect.center - Offset(rect.width, rect.height) * (grow / 2f), rect.size * grow)
        }

    /** 那一条此刻从哪儿开始露出来（它自己的坐标）：原处是 0，停下来是 [skipped]。 */
    val sliceTop: Float get() = if (rich) 0f else skipped() * progress().coerceIn(0f, 1f)

    /** 外框的底：刚离开原处就补满，原处透出来的东西不会跟着浮起来。 */
    val fill: Float get() = smooth(progress() / 0.1f)
    val tint: Float get() = if (rich) smooth((progress() - 0.12f) / 0.4f) else 1f
    val face: Float get() = if (rich) 1f - smooth((progress() - 0.08f) / 0.3f) else 1f
    val preview: Float get() = if (rich) smooth((progress() - 0.25f) / 0.4f) else 0f
    val shadow: Float get() = smooth(progress() / 0.35f)
    fun radius(own: Float, risen: Float): Float = if (rich) lerp(own, max(own, risen), progress().coerceIn(0f, 1f)) else own
}

/** 外框：底和投影。铺满整层、按此刻的位置裁一块画，圆角不跟着缩放变形。 */
@Composable
private fun PreviewFrame(motion: PreviewMotion, radius: Dp, fill: Color, source: Color) {
    Spacer(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = if (motion.shown()) motion.fill else 0f
            shadowElevation = 16.dp.toPx() * motion.shadow
            shape = PlacedShape(motion.rect, motion.radius(radius.toPx(), PreviewRadius.toPx()))
            clip = true
        }.drawBehind { drawRect(lerp(source, fill, motion.tint)) },
    )
}

/** 预览：按外框的宽度等比缩放，高出的部分裁掉。只看不念：它和菜单说的是同一件事，读屏焦点直接落在菜单上。 */
private fun Modifier.previewContent(motion: PreviewMotion, radius: Dp): Modifier = clearAndSetSemantics {}.graphicsLayer {
    val rect = motion.rect
    val fit = (rect.width / size.width.coerceAtLeast(1f)).coerceAtLeast(0.01f)
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = rect.left
    translationY = rect.top
    scaleX = fit
    scaleY = fit
    alpha = if (motion.shown()) motion.preview else 0f
    shape = PlacedShape(Rect(Offset.Zero, rect.size / fit), motion.radius(radius.toPx(), PreviewRadius.toPx()) / fit)
    clip = true
}

/**
 * 那一条自己。有单独的预览时它居中、整个放得下，不跟着外框的宽度拉大；
 * 没有时它就是外框里的内容：贴着外框、只露 [PreviewMotion.sliceTop] 起的那一段，截断的两头用 [fill] 渐隐。
 */
private fun Modifier.previewFace(motion: PreviewMotion, state: PreviewMenuState, radius: Dp, fill: Color): Modifier = clearAndSetSemantics {}.graphicsLayer {
    val rect = motion.rect
    val byWidth = (rect.width / size.width.coerceAtLeast(1f)).coerceAtLeast(0.01f)
    val fit = if (motion.rich) min(byWidth, rect.height / size.height.coerceAtLeast(1f)) else byWidth
    val from = motion.sliceTop
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = rect.center.x - size.width * fit / 2f
    translationY = if (motion.rich) rect.center.y - size.height * fit / 2f else rect.top - from * fit
    scaleX = fit
    scaleY = fit
    alpha = if (motion.shown()) motion.face else 0f
    // 行按着时的压暗是方的，浮起来跟着外框收圆
    val seen = if (motion.rich) size.toRect() else Rect(0f, from, size.width, from + rect.height / fit)
    shape = PlacedShape(seen, motion.radius(radius.toPx(), radius.toPx()) * motion.fill)
    clip = true
}.drawBehind {
    val layer = state.layer?.takeIf { !it.isReleased } ?: return@drawBehind
    drawLayer(layer)
    if (motion.rich) return@drawBehind
    val rect = motion.rect
    val from = motion.sliceTop
    val to = from + rect.height * size.width / rect.width.coerceAtLeast(1f)
    val fade = SliceFade.toPx()
    val clear = fill.copy(alpha = 0f)
    // 截掉得越多越实，刚开始截时不会突然冒出一道
    val above = (from / fade).coerceIn(0f, 1f)
    val beneath = ((size.height - to) / fade).coerceIn(0f, 1f)
    if (above > 0f) drawRect(
        Brush.verticalGradient(listOf(fill, clear), startY = from, endY = from + fade), Offset(0f, from), Size(size.width, fade), alpha = above,
    )
    if (beneath > 0f) drawRect(
        Brush.verticalGradient(listOf(clear, fill), startY = to - fade, endY = to), Offset(0f, to - fade), Size(size.width, fade), alpha = beneath,
    )
}

@Composable
private fun AccessoryBar(progress: () -> Float, fill: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.graphicsLayer {
            val p = progress()
            scaleX = lerp(0.36f, 1f, p)
            scaleY = scaleX
            alpha = smooth((p - 0.08f) / 0.42f)
            transformOrigin = TransformOrigin(0.5f, 1f)
            shadowElevation = 12.dp.toPx()
            shape = RoundedCornerShape(50)
            clip = true
        }.background(fill),
    ) { content() }
}

/** 画在 [rect] 那一块的圆角矩形。 */
private class PlacedShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(min(radius, rect.minDimension / 2f))))
}

/**
 * 抬起来停在哪：放得下就在原处；下面要给菜单留 [below]，不够就往上挪；太高就等比缩到 [room] 以内。
 * [size] 是要显示的大小（那一条自己，或者预览），全部是覆盖层坐标、像素。
 */
internal fun liftedRect(
    anchor: Rect, size: Size, box: Size, top: Float, bottom: Float, margin: Float, below: Float, room: Float,
): Rect {
    val fit = min(1f, min((box.width - margin) / size.width.coerceAtLeast(1f), room / size.height.coerceAtLeast(1f)))
    val width = size.width * fit
    val height = size.height * fit
    val x = (anchor.center.x - width / 2f).coerceIn(min(margin / 2f, (box.width - width) / 2f), max(box.width - margin / 2f - width, (box.width - width) / 2f))
    // 预览比那一条高，绕着那一条的中心展开
    val wanted = if (size == anchor.size) anchor.top else anchor.center.y - height / 2f
    val y = wanted.coerceIn(top, max(top, bottom - below - height))
    return Rect(Offset(x, y), Size(width, height))
}

/**
 * 没有单独的预览时，那一条露出哪一段（覆盖层坐标，尺寸是它自己的）：放得下就是整条；
 * 太高就取 [room] 那么高的一段，从 [top] 以下开始，眼前正在看的那一段就不挪地方。
 */
internal fun liftedSlice(anchor: Rect, box: Size, top: Float, margin: Float, room: Float): Rect {
    val fit = min(1f, (box.width - margin) / anchor.width.coerceAtLeast(1f))
    val height = min(anchor.height, room / fit)
    val skipped = (top - anchor.top).coerceIn(0f, anchor.height - height)
    return Rect(Offset(anchor.left, anchor.top + skipped), Size(anchor.width, height))
}

private fun lerpRect(a: Rect, b: Rect, t: Float) =
    Rect(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))
