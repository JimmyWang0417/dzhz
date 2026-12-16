package com.xjtu.toolbox.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.ProvideGlassHostTransform
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 菜单从哪里长出来。 */
enum class MenuMorph {
    /** 按钮本身变成菜单：全程包住按钮，收起时缩回按钮（顶栏按钮）。 */
    FromIcon,

    /** 在这一行右侧、顶边压着行中线展开，全程是圆角矩形（设置里的下拉项）。 */
    FromRow,

    /** 在锚点正下方居中展开（分段切换器的某一格）。 */
    FromTab,
}

/**
 * 弹出菜单：挂在触发按钮（或整行）所在的那个 Box 里，节奏照 HyperOS 系统菜单。
 *
 * 下拉行：面板贴着行的右上角长大，内容等比缩放，外框高度展开得更慢（[AppDecelerate]）。
 * 按钮：一开始就边变大边往目标方向走，宽度先撑开、高度慢慢展开，内容跟着宽度等比缩放；收起走同一条路径。
 * 收起时边缩边模糊淡出。顶栏按钮直接用 [AppIconMenu]，它把按钮和菜单的交接都管了。
 *
 * [onVisibleChange]：弹层真正上屏 / 收起动画播完时回调，需要跟菜单同步的外部状态读它，不要自己估时间。
 *
 * 弹层铺满整个窗口：起点在菜单外面，弹层只有菜单大的话起点会被窗口裁掉。
 */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopEnd,
    /**
     * 默认在锚点右侧展开（[MenuMorph.FromRow]，360ms）。[MenuMorph.FromIcon] 是顶栏圆钮「变成菜单」的那一套，
     * 820ms 的编排是给带着图标走的变形设计的，正文里的「⋯」用它会显得慢——只有 [AppIconMenu] 用。
     */
    morph: MenuMorph = MenuMorph.FromRow,
    trigger: (@Composable () -> Unit)? = null,
    onVisibleChange: (Boolean) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    // 菜单所在的页面被切走：弹层画在 App 根部的覆盖层（或独立的 Popup 窗口）里，不会跟着页面走，整个撤掉、不演收起
    if (!LocalPageVisible.current.value) {
        if (expanded) LaunchedEffect(Unit) { onDismissRequest() }
        return
    }
    // 同窗口的根部覆盖层宿主（Android 主窗口）：有就画在它里面，和页面同一帧上屏；
    // 没有（对话框、底部弹窗里，桌面 / Web）才用 Popup 窗口
    val inWindow = com.xjtu.toolbox.ui.overlay.rememberOverlayHost() != null
    // 收起动画播完之前弹层还得留着
    var shown by remember { mutableStateOf(false) }
    val opening = expanded && !shown
    if (expanded) shown = true
    val progress = remember { Animatable(0f) }
    val sub = remember { MenuSub() }
    // 弹层量好、摆好才开始，否则开头那段画在错的地方
    var ready by remember { mutableStateOf(false) }
    val visibleCallback by rememberUpdatedState(onVisibleChange)
    val onScreen = shown && ready
    LaunchedEffect(onScreen) { visibleCallback(onScreen) }
    LaunchedEffect(expanded, ready) {
        if (expanded) {
            if (ready) {
                // Popup 窗口量好以后还要再过一帧才真上屏，等它，否则最快的开头那段没人看见。
                // 覆盖层和页面同一个窗口，摆好的那一帧就在屏幕上，不用等
                if (!inWindow) withFrameNanos { }
                if (morph == MenuMorph.FromIcon) progress.animateTo(1f, tween(IconMenuMorph.OPEN_MS, easing = LinearEasing))
                else progress.animateTo(1f, tween(MENU_OPEN_MS, easing = AppDecelerate))
            }
        } else if (shown) {
            if (morph == MenuMorph.FromIcon) progress.animateTo(0f, tween(IconMenuMorph.CLOSE_MS, easing = AppDecelerate))
            else progress.animateTo(0f, tween(MENU_CLOSE_MS, easing = AppDecelerate))
            shown = false
            ready = false
            sub.reset()
        }
    }
    LaunchedEffect(sub.opened) {
        if (sub.opened) {
            sub.anim.animateTo(1f, tween(SUB_OPEN_MS, easing = AppDecelerate))
        } else if (sub.panel != null) {
            sub.anim.animateTo(0f, tween(SUB_CLOSE_MS, easing = AppDecelerate))
            sub.panel = null
        }
    }
    // 锚点（触发按钮所在的那个父布局）在屏幕上的矩形：用一个零尺寸的探针读父布局的坐标。
    // 用屏幕坐标：Popup 窗口的原点在状态栏下面，和应用窗口的坐标差一个状态栏；覆盖层两边同一个窗口，屏幕坐标照样对得上
    // 收着的时候只记坐标对象、不写状态：页面滚动时这个回调每帧都来，一屏几个菜单就是每帧几次白写
    val anchorOnScreen = remember { mutableStateOf<Rect?>(null) }
    val anchorCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun anchorRect(parent: LayoutCoordinates) = Rect(parent.positionOnScreen(), parent.size.toSize())
    Spacer(
        Modifier.onGloballyPositioned { probe ->
            val parent = probe.parentLayoutCoordinates ?: return@onGloballyPositioned
            anchorCoordinates[0] = parent
            if (shown && parent.isAttached) anchorOnScreen.value = anchorRect(parent)
        },
    )
    // 打开的那一刻按最新位置定一次锚点
    if (opening) anchorCoordinates[0]?.takeIf { it.isAttached }?.let { anchorOnScreen.value = anchorRect(it) }
    // 菜单自己的毛玻璃底：打开那一刻截一张被盖住的窗口（已缩小、模糊），铺在面板下面。
    // 要在弹层外面截（这里的 LocalView 是应用窗口），截不到的端面板保持不透明。
    // 画在覆盖层里时菜单和页面同一个窗口、会被截进去：截图请求在打开那一帧发出，而覆盖层组合、摆好、
    // 再到进度动起来之前面板一直全透明、没有投影（进度 0），截到的只有页面
    val frost = com.xjtu.toolbox.platform.rememberWindowSnapshot(capture = shown)
    if (!shown) return

    val alignEnd = alignment == Alignment.TopEnd || alignment == Alignment.BottomEnd
    // 二级面板开着时，返回键和点外面先退回上一层
    val dismiss = { if (sub.opened) sub.opened = false else onDismissRequest() }
    // 点外面的手势协程跨重组存活，要调最新的回调
    val latestDismiss by rememberUpdatedState(dismiss)
    val layer: @Composable () -> Unit = {
        // 弹层自己在屏幕上的原点：锚点减掉它，就是锚点在弹层坐标里的位置
        var popupOrigin by remember { mutableStateOf<Offset?>(null) }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned {
                    popupOrigin = it.positionOnScreen()
                    ready = true
                }
                // 点到菜单以外：收起（菜单项自己的点击先被它们吃掉）
                .pointerInput(Unit) { detectTapGestures { latestDismiss() } },
        ) {
            val screen = anchorOnScreen.value
            val origin = popupOrigin
            if (screen != null && origin != null) {
                val local = screen.translate(-origin)
                val bounds = IntRect(
                    local.left.roundToInt(), local.top.roundToInt(),
                    local.right.roundToInt(), local.bottom.roundToInt(),
                )
                // 快照左上角在弹层坐标里的位置
                val frostAt = frost?.let { it.originOnScreen - origin }
                MorphMenu(bounds, { progress.value }, !expanded, alignEnd, morph, modifier, trigger, sub, frost, frostAt ?: Offset.Zero, inWindow, content)
            }
        }
    }
    // 覆盖层：展开期间挡住页面、接返回键；收起动画期间只画不收触摸（和 Popup 收起时放开触摸一样）。
    // 点外面由上面整层的点按处理，覆盖层自己的外部点击不用
    val drawn = com.xjtu.toolbox.ui.overlay.OverlayLayer(
        interactive = expanded,
        onBack = { latestDismiss() },
    ) { layer() }
    if (!drawn) {
        Popup(
            popupPositionProvider = FullWindowPopup,
            onDismissRequest = dismiss,
            properties = PopupProperties(focusable = true),
        ) { layer() }
    }
}

/**
 * 顶栏图标按钮 + 它弹出的菜单：按钮本身变成菜单。弹层在屏幕上时真按钮藏起来，图标由面板带着走；
 * 弹层撤掉的那一刻按钮才回来，这时图标已经落回原位，两者重合。
 *
 * 桌面 / Web 的 `CouiIconMenu` 用它；Android 是 COUI 菜单的同一套变形（`CouiMenuPlacement.FromElement`）。
 */
@Composable
fun AppIconMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    var menuOnScreen by remember { mutableStateOf(false) }
    Box(modifier) {
        // 藏真按钮也走宿主变换（GlassHostTransform），不在玻璃件外面套图层透明度
        ProvideGlassHostTransform(alpha = { if (menuOnScreen) 0f else 1f }) {
            CouiToolbarActionButton(onClick = { onExpandedChange(true) }) { icon() }
        }
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            morph = MenuMorph.FromIcon,
            trigger = icon,
            onVisibleChange = { menuOnScreen = it },
            content = content,
        )
    }
}

/** 弹层铺满整个窗口（变形起点在菜单外面，弹层只有菜单大的话起点会被裁掉）。 */
private object FullWindowPopup : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}

/**
 * 菜单本体：排在最终位置，由图层把它变到当前的矩形（内容等比缩放、外框裁切），进度只在绘制阶段读，
 * 不逐帧重组、不重排。
 */
@Composable
private fun MorphMenu(
    anchor: IntRect,
    progress: () -> Float,
    closing: Boolean,
    alignEnd: Boolean,
    morph: MenuMorph,
    modifier: Modifier,
    trigger: (@Composable () -> Unit)?,
    sub: MenuSub,
    /** 被盖住窗口的模糊快照（null = 这一端截不到，面板不透明）；[frostAt] 是它左上角在弹层里的位置。 */
    frost: com.xjtu.toolbox.platform.WindowSnapshot?,
    frostAt: Offset,
    /** 画在同窗口的根部覆盖层里：弹层铺满整个窗口（含导航栏、输入法那一块），底边和两侧要自己让开。 */
    inWindow: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val surface = MiuixTheme.colorScheme.surfaceContainer.let { if (frost != null) it.copy(alpha = MENU_FROSTED_ALPHA) else it }
    // 面板图层此刻的缩放与位移（图层块里写、绘制时读），用来把快照反变换回屏幕上的原位
    val layerXf = remember { FloatArray(3) }
    // 二级面板的摆放纵坐标（布局时写）与此刻的上下位移（图层块里写）
    val subPanelY = remember { FloatArray(1) }
    val subTy = remember { FloatArray(1) }
    val hairline = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val ltr =LocalLayoutDirection.current == LayoutDirection.Ltr
    val safeTop = WindowInsets.statusBars.getTop(density)
    // Popup 窗口本身不伸到导航栏、输入法后面；覆盖层是整个窗口，底边和两侧按导航栏、输入法、挖孔让出来
    val safeArea = WindowInsets.safeDrawing
    val safeBottom = if (inWindow) safeArea.getBottom(density) else 0
    val safeStart = if (inWindow) safeArea.getLeft(density, LayoutDirection.Ltr) else 0
    val safeEnd = if (inWindow) safeArea.getRight(density, LayoutDirection.Ltr) else 0
    val endRadius = with(density) { MENU_RADIUS.toPx() }
    val rowDrop = with(density) { ROW_START_DROP.toPx() }
    val closeBlur = with(density) { MENU_CLOSE_BLUR.toPx() }
    val end = alignEnd == ltr
    // 菜单最终的矩形（窗口坐标），量完时填进来，绘制阶段读
    val target = remember { mutableStateOf(Rect.Zero) }

    // 起点：按钮那颗圆；或贴着菜单右上角的一小条（宽约七成、高一成，内容按宽度缩放）
    fun startRect(t: Rect): Rect = when (morph) {
        MenuMorph.FromIcon -> {
            val d = minOf(anchor.width, anchor.height).toFloat().coerceAtLeast(1f)
            val c = anchor.center
            Rect(c.x - d / 2f, c.y - d / 2f, c.x + d / 2f, c.y + d / 2f)
        }
        MenuMorph.FromRow -> {
            val w = t.width * 0.7f
            val top = t.top + rowDrop
            if (end) Rect(t.right - w, top, t.right, top + t.height * 0.1f)
            else Rect(t.left, top, t.left + w, top + t.height * 0.1f)
        }
        MenuMorph.FromTab -> {
            val w = t.width * 0.7f
            Rect(t.center.x - w / 2f, t.top, t.center.x + w / 2f, t.top + t.height * 0.1f)
        }
    }

    // 下拉行：四条边走同一条曲线。
    // 按钮：宽高分开走（见 [IconMenuMorph]）。带图标的连位置一起移动；
    // 没传图标的真按钮藏不了，面板贴边长大、全程盖住它
    fun current(p: Float, t: Rect): Rect {
        val s = startRect(t)
        if (morph != MenuMorph.FromIcon) {
            return Rect(lerp(s.left, t.left, p), lerp(s.top, t.top, p), lerp(s.right, t.right, p), lerp(s.bottom, t.bottom, p))
        }
        if (trigger != null) return IconMenuMorph.rect(p, s, t)
        val ph = IconMenuMorph.height(p)
        val pw = IconMenuMorph.width(p)
        return Rect(lerp(s.left, t.left, pw), lerp(s.top, t.top, ph), lerp(s.right, t.right, pw), lerp(s.bottom, t.bottom, ph))
    }

    Layout(
        content = {
            Column(
                modifier
                    // 按最长那一项收紧宽度：菜单项都 fillMaxWidth，不收的话会一路撑到上限
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 160.dp, max = 280.dp)
                    .heightIn(max = 400.dp)
                    .graphicsLayer {
                        val p = progress().coerceIn(0f, 1f)
                        val t = target.value
                        if (t.width <= 0f) return@graphicsLayer
                        val r = current(p, t)
                        val s = (r.width / t.width).coerceAtLeast(0.01f)
                        transformOrigin = TransformOrigin(if (end) 1f else 0f, 0f)
                        // 二级面板展开时，这一层退到后面
                        val recede = 1f - (1f - SUB_PARENT_SCALE) * sub.anim.value
                        scaleX = s * recede
                        scaleY = s * recede
                        translationX = if (end) r.right - t.right else r.left - t.left
                        translationY = r.top - t.top
                        layerXf[0] = s * recede
                        layerXf[1] = translationX
                        layerXf[2] = translationY
                        val fromIcon = morph == MenuMorph.FromIcon
                        val startRadius = if (fromIcon) startRect(t).minDimension / 2f else endRadius
                        val radius = lerp(startRadius, endRadius, if (fromIcon) IconMenuMorph.height(p) else p)
                            .coerceAtMost(r.minDimension / 2f)
                        // 轮廓写在缩放前的坐标里
                        shape = OffsetRoundRectShape(Rect(0f, 0f, t.width, r.height / s), radius / s)
                        clip = true
                        shadowElevation = MENU_ELEVATION.toPx() * p
                        ambientShadowColor = MenuAmbientShadow
                        spotShadowColor = MenuSpotShadow
                        // 展开几乎立刻显形；收起提前淡出，同时糊掉内容
                        // 按钮：面板最后才褪去（内容和图标的交接都在它上面完成）。下拉行：收起时整块糊掉淡出
                        val a = when {
                            !closing -> (p / if (morph == MenuMorph.FromIcon) 0.04f else 0.1f).coerceIn(0f, 1f)
                            morph == MenuMorph.FromIcon -> ((p - 0.02f) / 0.1f).coerceIn(0f, 1f)
                            else -> ((p - 0.15f) / 0.5f).coerceIn(0f, 1f)
                        }
                        alpha = a
                        val blur = if (closing && morph != MenuMorph.FromIcon) closeBlur * (1f - a) else 0f
                        renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                    }
                    // 毛玻璃底：把快照反变换回它在屏幕上的原位再画，面板缩放、移动时透出来的仍是正下方那块
                    .then(
                        if (frost == null) Modifier else Modifier.drawBehind {
                            val sc = layerXf[0].takeIf { it > 0.01f } ?: return@drawBehind
                            val m = target.value
                            val pivotX = if (end) size.width else 0f
                            withTransform({
                                translate(pivotX, 0f)
                                scale(1f / sc, 1f / sc, pivot = Offset.Zero)
                                translate(-(m.left + pivotX + layerXf[1]), -(m.top + layerXf[2]))
                            }) {
                                drawImage(
                                    frost.image,
                                    dstOffset = IntOffset(frostAt.x.roundToInt(), frostAt.y.roundToInt()),
                                    dstSize = frost.fullSize,
                                    filterQuality = FilterQuality.Low,
                                )
                            }
                        },
                    )
                    .background(surface)
                    // 一圈极细的描边：面板和页面同色时也分得出层次
                    .border(0.5.dp, hairline, RoundedCornerShape(MENU_RADIUS))
                    // 内容：按钮还小时先是一块干净的面板，撑开后才由模糊变清晰地显出来
                    .graphicsLayer {
                        if (morph == MenuMorph.FromIcon) {
                            val p = progress()
                            alpha = IconMenuMorph.contentAlpha(p)
                            val blur = IconMenuMorph.CONTENT_BLUR.toPx() * IconMenuMorph.contentBlur(p)
                            renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                        }
                    }
                    // 菜单空白处的点击不算「点到外面」
                    .pointerInput(Unit) { detectTapGestures { } }
                    // 退到后面时：里面的项不接点击，点这一层任意处和点菜单外一样，收起二级、回到这一层
                    .pointerInput(sub.opened) {
                        if (sub.opened) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                    if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Release) sub.opened = false
                                }
                            }
                        }
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
            ) {
                CompositionLocalProvider(LocalMenuClosing provides closing, LocalMenuSub provides sub) { content() }
            }
            // 按钮的图标：跟着面板走，在小面板上和内容交接
            if (trigger != null) {
                Box(
                    Modifier.graphicsLayer {
                        val p = progress().coerceIn(0f, 1f)
                        val t = target.value
                        if (t.width <= 0f) return@graphicsLayer
                        val c = current(p, t).center
                        translationX = c.x - size.width / 2f
                        translationY = c.y - size.height / 2f
                        alpha = IconMenuMorph.iconAlpha(p)
                    },
                    contentAlignment = Alignment.Center,
                ) { trigger() }
            }
            sub.panel?.let { panel ->
                val drop = with(density) { SUB_DROP.toPx() }
                val inset = with(density) { 12.dp.toPx() }
                Column(
                    Modifier
                        .graphicsLayer {
                            val q = sub.anim.value
                            translationY = -drop * (1f - q)
                            // 文字不缩放：面板从标题行往下展开，只动裁切的高度
                            val height = lerp(sub.rowHeight + inset, size.height, q)
                            shape = OffsetRoundRectShape(Rect(0f, 0f, size.width, height), endRadius)
                            clip = true
                            shadowElevation = MENU_ELEVATION.toPx()
                            ambientShadowColor = MenuAmbientShadow
                            spotShadowColor = MenuSpotShadow
                            val leaving = if (closing) ((progress() - 0.45f) / 0.4f).coerceIn(0f, 1f) else 1f
                            alpha = (q / 0.08f).coerceIn(0f, 1f) * leaving
                            subTy[0] = translationY
                        }
                        // 二级面板同样铺毛玻璃底：它只上下位移、不缩放，反着挪回去就对上屏幕原位
                        .then(
                            if (frost == null) Modifier else Modifier.drawBehind {
                                translate(-target.value.left, -(subPanelY[0] + subTy[0])) {
                                    drawImage(
                                        frost.image,
                                        dstOffset = IntOffset(frostAt.x.roundToInt(), frostAt.y.roundToInt()),
                                        dstSize = frost.fullSize,
                                        filterQuality = FilterQuality.Low,
                                    )
                                }
                            },
                        )
                        .background(surface)
                        .border(0.5.dp, hairline, RoundedCornerShape(MENU_RADIUS))
                        .pointerInput(Unit) { detectTapGestures { } }
                        .padding(vertical = 6.dp),
                ) {
                    MenuSubRow(panel.title, panel.summary, panel.leadingIcon, { -90f * sub.anim.value }) { sub.opened = false }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).height(0.5.dp).background(hairline))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        CompositionLocalProvider(LocalMenuClosing provides closing) { panel.content(this) }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val windowW = constraints.maxWidth
        val windowH = (constraints.maxHeight - safeBottom).coerceAtLeast(0)
        val margin = 8.dp.roundToPx()
        val loose = Constraints(maxWidth = windowW, maxHeight = windowH)
        val menu = measurables[0].measure(loose)
        val icon = if (trigger != null) measurables[1].measure(loose) else null
        val inset = if (morph == MenuMorph.FromRow) 12.dp.roundToPx() else 0
        val x = when {
            morph == MenuMorph.FromTab -> anchor.center.x - menu.width / 2
            end -> anchor.right - inset - menu.width
            else -> anchor.left + inset
        }
            .coerceIn(safeStart + margin, (windowW - safeEnd - menu.width - margin).coerceAtLeast(safeStart + margin))
        val top = safeTop + margin
        val y = when (morph) {
            // 顶边略高于这一行的中线，盖住当前值；碰到屏幕底就往上让
            MenuMorph.FromRow -> (anchor.center.y - ROW_OVERLAP.roundToPx())
                .coerceIn(top, (windowH - margin - menu.height).coerceAtLeast(top))
            MenuMorph.FromTab -> (anchor.bottom + 4.dp.roundToPx())
                .coerceIn(top, (windowH - margin - menu.height).coerceAtLeast(top))
            // 顶边压在按钮的顶边上，全程包住按钮（按钮变成了菜单）；往下放不下才往上挪
            MenuMorph.FromIcon -> anchor.top
                .coerceIn(top, (windowH - margin - menu.height).coerceAtLeast(top))
        }
        target.value = Rect(x.toFloat(), y.toFloat(), (x + menu.width).toFloat(), (y + menu.height).toFloat())
        // 二级面板和上一层同宽，高度可以超过上一层，到屏幕底才在里面滚
        val panelY = y + sub.rowTop.roundToInt() + SUB_DROP.roundToPx()
        subPanelY[0] = panelY.toFloat()
        val panel = if (sub.panel != null) {
            measurables.last().measure(
                Constraints(
                    minWidth = menu.width,
                    maxWidth = menu.width,
                    maxHeight = (windowH - panelY - margin).coerceAtLeast(0),
                ),
            )
        } else {
            null
        }
        layout(windowW, constraints.maxHeight) {
            menu.placeWithLayer(x, y)
            icon?.placeWithLayer(0, 0)
            panel?.placeWithLayer(x, panelY)
        }
    }
}

/** 按给定矩形与圆角裁切（矩形可以在图层自身的范围之外）。 */
private class OffsetRoundRectShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}

/**
 * 菜单项：按下时只有这一行（四周留着白边）慢慢压灰，松手再缓缓退掉。
 */
@Composable
fun AppDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // 点中后菜单开始收起：这一项的灰色留着，一起收走；点了菜单不收（原地切换的项）就照常退掉
    var clicked by remember { mutableStateOf(false) }
    val closing by rememberUpdatedState(LocalMenuClosing.current)
    // 点完没让菜单收起（打开二级、原地切换）就忘掉这次点击，否则之后收起菜单时它会再灰一次
    LaunchedEffect(clicked) {
        if (clicked) {
            withFrameNanos { }
            withFrameNanos { }
            if (!closing) clicked = false
        }
    }
    val active = pressed || (clicked && closing)
    val press by animateFloatAsState(
        if (active) 1f else 0f,
        if (active) tween(240, easing = LinearOutSlowInEasing) else tween(480, easing = FastOutSlowInEasing),
        label = "menuItemPress",
    )
    val tint = MiuixTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .drawBehind { if (press > 0f) drawRect(tint.copy(alpha = 0.08f * press)) }
            .clickable(interactionSource = source, indication = null, enabled = enabled) {
                clicked = true
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f)) {
            text()
        }
        if (trailingIcon != null) {
            Spacer(Modifier.width(12.dp))
            trailingIcon()
        }
    }
}

/**
 * 带二级菜单的一行：点开后这一层退到后面，二级面板从这一行往下展开，箭头由 > 转成 ^。
 * 只能放在 [AppDropdownMenu] 里。
 */
@Composable
fun AppDropdownSubMenu(
    title: String,
    summary: String? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sub = LocalMenuSub.current ?: return
    // 位置各记各的：一个菜单可以有好几行二级，点到哪行才交给面板
    val placed = remember { floatArrayOf(0f, 0f) }
    Box(
        Modifier.onPlaced {
            placed[0] = it.positionInParent().y
            placed[1] = it.size.height.toFloat()
        },
    ) {
        MenuSubRow(title, summary, leadingIcon, { 0f }) {
            sub.rowTop = placed[0]
            sub.rowHeight = placed[1]
            sub.panel = MenuPanel(title, summary, leadingIcon, content)
            sub.opened = true
        }
    }
}

@Composable
private fun MenuSubRow(
    title: String,
    summary: String?,
    leadingIcon: @Composable (() -> Unit)?,
    chevronRotation: () -> Float,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    AppDropdownMenuItem(
        text = {
            Column {
                Text(title, style = MiuixTheme.textStyles.body1, color = colors.onSurfaceContainer)
                if (summary != null) {
                    Text(summary, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
                }
            }
        },
        leadingIcon = leadingIcon,
        trailingIcon = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariantSummary,
                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = chevronRotation() },
            )
        },
        onClick = onClick,
    )
}

/** 单选菜单项（学期、时间范围这类）：选中的那项主题色加粗、右侧打勾。 */
@Composable
fun AppDropdownOption(text: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
    AppDropdownMenuItem(
        text = {
            Text(
                text,
                style = MiuixTheme.textStyles.body1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = color,
            )
        },
        trailingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = "已选", tint = color, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        onClick = onClick,
    )
}

/** 菜单是否正在收起：菜单项据此决定点中后的灰色要不要留着。 */
private val LocalMenuClosing = compositionLocalOf { false }

private val LocalMenuSub = compositionLocalOf<MenuSub?> { null }

private class MenuPanel(
    val title: String,
    val summary: String?,
    val leadingIcon: @Composable (() -> Unit)?,
    val content: @Composable ColumnScope.() -> Unit,
)

/** 一个菜单的二级面板状态。[rowTop]、[rowHeight] 是触发行在上一层里的位置。 */
@Stable
private class MenuSub {
    var panel by mutableStateOf<MenuPanel?>(null)
    var opened by mutableStateOf(false)
    val anim = Animatable(0f)
    var rowTop = 0f
    var rowHeight = 0f

    suspend fun reset() {
        opened = false
        panel = null
        anim.snapTo(0f)
    }
}

private const val SUB_OPEN_MS = 340
private const val SUB_CLOSE_MS = 280
private const val SUB_PARENT_SCALE = 0.95f

/** 二级面板比触发行低多少，上一层的顶边从这里露出来。 */
private val SUB_DROP = 8.dp

private val MENU_RADIUS = 18.dp

/** 铺了毛玻璃底时面板的不透明度：下面糊开的颜色要透得出来才看得出是玻璃，字仍清楚。 */
private const val MENU_FROSTED_ALPHA = 0.62f
private const val MENU_OPEN_MS = 360
private const val MENU_CLOSE_MS = 280

/** 下拉行：菜单顶边高出行中线多少。 */
private val ROW_OVERLAP = 11.dp

/** 下拉行：起点比菜单最终顶边低多少。 */
private val ROW_START_DROP = 24.dp

/** 收起时内容的最大模糊半径。 */
private val MENU_CLOSE_BLUR = 10.dp

/**
 * 菜单投影：一圈柔和的环境光加一层往下的投影。系统还会把这里的透明度乘上自己的低系数
 * （环境光约 4%、投影约 19%），所以写得比看上去的深。
 */
private val MENU_ELEVATION = 24.dp
private val MenuAmbientShadow = Color.Black
private val MenuSpotShadow = Color.Black.copy(alpha = 0.5f)
