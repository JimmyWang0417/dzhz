// 移植自 COUI-Kit `floatingtoolbar/`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
//
// 和原厂不同的地方：
//   1. [backdrop] 可以为 null（经典风格、没有显卡加速）：画实底胶囊，进出场和增删动画照旧。
//   2. 胶囊最前面可以放一段文字（[status]，「已选 3 项」），也参加增删动画、计入可用宽度。
//   3. 「更多」菜单接公共层现有的 COUI 菜单；底部让出多少由宿主决定，这里只管左右。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.glass.coui.menu.CouiMenuItem
import com.xjtu.toolbox.ui.glass.coui.menu.Menu
import com.xjtu.toolbox.ui.glass.coui.menu.couiMenuAnchor
import com.xjtu.toolbox.ui.glass.coui.menu.rememberCouiMenuAnchor
import com.xjtu.toolbox.ui.theme.AppFontFamily
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** [value] 是重排、进出场及点击共用的稳定标识；[label] 给读屏和「更多」菜单用。 */
data class CouiToolbarItem<T : Any>(
    val value: T,
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    /** 不指定就用内容色；删除这类可以给红色。 */
    val iconTint: Color? = null,
)

/** 尺寸取自系统便签 17.0.30 的 `coui_floating_toolbar_*`。 */
object CouiFloatingToolbarDefaults {
    val height = 44.dp
    internal val itemSize = 44.dp
    internal val itemHeight = 40.dp

    /** 删除时先扩到 1.75 倍，插入时先压到 0.25 倍再收拢。 */
    internal val itemSpacing = 4.dp

    /** 胶囊边缘到首、末操作项的距离；只有一项时为 0。 */
    internal val edgeInset = 6.dp
    internal val singleItemFeedbackInset = 2.dp
    internal val iconSize = 24.dp
    internal const val disabledAlpha = .38f
}

private object OverflowKey
private object StatusKey
private class ToolbarAction(val item: State<CouiToolbarItem<*>>, val onClick: () -> Unit)

private val LocalToolbarSingle = compositionLocalOf { false }
private val LocalToolbarInteractive = compositionLocalOf { true }

/**
 * 悬浮操作条：一条胶囊横着排图标按钮，放不下的收进「更多」；增删按钮时图标弹进弹出。
 * [visible] 切换时整条缩放显隐，所以宿主要一直留着它，不要按 [visible] 决定组不组合。
 */
@Composable
fun <T : Any> CouiFloatingToolbar(
    items: List<CouiToolbarItem<T>>,
    onItemClick: (T) -> Unit,
    visible: Boolean,
    backdrop: CouiBackdrop?,
    modifier: Modifier = Modifier,
    status: String? = null,
    moreLabel: String = "更多",
    dark: Boolean = CouiTheme.isDark,
) {
    require(items.distinctBy { it.value }.size == items.size) { "操作条的 value 必须唯一" }
    val density = LocalDensity.current
    val window = with(density) { LocalWindowInfo.current.containerSize.let { it.width.toDp() to it.height.toDp() } }
    val contentColor = CouiTheme.colorSchemeFor(dark).onSurface
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val spacing = with(density) { CouiFloatingToolbarDefaults.itemSpacing.roundToPx() }
        val direct = with(density) {
            val margin = toolbarMarginDp(window.first.value, window.second.value).dp.roundToPx()
            val inset = if (items.size > 1 || status != null) CouiFloatingToolbarDefaults.edgeInset.roundToPx() else 0
            val text = if (status == null) 0
                else measurer.measure(status, StatusStyle, maxLines = 1).size.width + StatusPadding.roundToPx() * 2 + spacing
            val available = constraints.maxWidth - 2 * (margin + inset) - text
            toolbarDirectCount(items.size, available, CouiFloatingToolbarDefaults.itemSize.roundToPx(), spacing)
        }
        val click by rememberUpdatedState(onItemClick)
        // 一直在的动作可以换内容；移走再加回来算新的一颗，正在退场的那颗仍认自己的旧绑定
        val directItems = items.take(direct).map { item ->
            key(item.value) {
                val current = rememberUpdatedState(item)
                remember { ToolbarAction(current) { click(current.value.value) } }
            }
        }
        val overflow = items.drop(direct)
        val group = ToolbarGroup(buildList {
            if (status != null) add(StatusKey)
            addAll(directItems)
            if (overflow.isNotEmpty()) add(OverflowKey)
        }, items.size > 1 || status != null)
        val animation = rememberToolbarAnimation(group)
        val batch = animation.batch
        SideEffect { animation.submit(group) }
        ToolbarSurface(visible, backdrop, dark, animation, batch) {
            for (id in batch.order) key(id) {
                val active = visible && id in batch.target && id in group.ids
                when (id) {
                    is ToolbarAction -> {
                        val item = id.item.value
                        ToolbarButton(Modifier.toolbarItem(id), id.onClick, item.enabled, active, dark) {
                            CouiIcon(
                                Modifier.size(CouiFloatingToolbarDefaults.iconSize), item.icon, item.label,
                                tint = (item.iconTint ?: contentColor).let {
                                    if (item.enabled) it else it.copy(alpha = it.alpha * CouiFloatingToolbarDefaults.disabledAlpha)
                                },
                            )
                        }
                    }
                    StatusKey -> ToolbarStatus(status, contentColor)
                    else -> ToolbarOverflow(overflow, active, dark, contentColor, moreLabel) { click(it) }
                }
            }
        }
    }
}

private val StatusStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = AppFontFamily)
private val StatusPadding = 8.dp

/** 退场时字还要留着，记住最后一次的。 */
@Composable
private fun ToolbarStatus(status: String?, color: Color) {
    var shown by remember { mutableStateOf(status.orEmpty()) }
    if (status != null) shown = status
    CouiText(
        Modifier.toolbarItem(StatusKey).padding(horizontal = StatusPadding), shown, color,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = StatusStyle,
    )
}

@Composable
private fun <T : Any> ToolbarOverflow(
    items: List<CouiToolbarItem<T>>, active: Boolean, dark: Boolean, color: Color, label: String, onItemClick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var menuItems by remember { mutableStateOf(items) }
    if (items.isNotEmpty()) menuItems = items
    val anchor = rememberCouiMenuAnchor()
    ToolbarButton(Modifier.toolbarItem(OverflowKey).couiMenuAnchor(anchor), { anchor.open { open = true } }, true, active, dark) {
        Canvas(Modifier.size(CouiFloatingToolbarDefaults.iconSize).semantics { contentDescription = label }) {
            val unit = size.width / 24f
            repeat(3) { drawCircle(color, 1.75f * unit, Offset(12f * unit, (4.875f + it * 7.125f) * unit)) }
        }
        CompositionLocalProvider(LocalCouiDarkTheme provides dark) {
            Menu(
                expanded = open && active,
                onDismissRequest = { open = false },
                items = menuItems.map { CouiMenuItem(it.value, it.label, it.icon, enabled = it.enabled, iconTint = it.iconTint) },
                onItemClick = { open = false; onItemClick(it.value) },
                anchor = anchor,
            )
        }
    }
    if (!active && open) SideEffect { open = false }
}

@Composable
private fun ToolbarSurface(
    visible: Boolean, backdrop: CouiBackdrop?, dark: Boolean, animation: ToolbarAnimation, batch: ToolbarItems,
    content: @Composable () -> Unit,
) {
    var width by remember { mutableFloatStateOf(0f) }
    val single = batch.target.size == 1
    val shape = if (single) SingleShape else CouiCapsuleShape
    val visibility = rememberCouiScaleVisibility(visible)
    val session by rememberUpdatedState(if (visible) remember { Any() } else null)
    // 按下时那一次显示期间收起过，就算又弹出来了，这一下也不算点中
    val input = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            var pressed = false
            var started: Any? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!pressed) started = session
                if (started != null && started !== session) event.changes.forEach { it.consume() }
                pressed = event.changes.any { it.pressed }
            }
        }
    }
    val hidden = if (visible) Modifier else Modifier.clearAndSetSemantics {}
        .focusProperties { canFocus = false }.onPreviewKeyEvent { true }
    // 按钮一个挨一个，不能再各自往外扩触摸范围
    val viewConfiguration = LocalViewConfiguration.current
    val tight = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    val slots: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalToolbarSingle provides single, LocalToolbarInteractive provides visible,
            LocalViewConfiguration provides tight, content = content,
        )
    }
    Layout(modifier = Modifier.height(CouiFloatingToolbarDefaults.height), content = {
        if (backdrop == null) {
            val fill = if (dark) Color.Black else Color.White
            Box(input.then(hidden).graphicsLayer {
                scaleX = visibility.scale.value
                scaleY = visibility.scale.value
                alpha = visibility.alpha.value.coerceIn(0f, 1f)
                shadowElevation = 12.dp.toPx()
                this.shape = shape
                clip = true
            }.background(fill)) {
                ToolbarLayout(Modifier.graphicsLayer { renderEffect = visibility.blurEffect }, animation, batch, { width = it }, slots)
            }
        } else GlassToolbar(input.then(hidden), visible, backdrop, dark, shape, single, visibility, { width }) { modifier ->
            ToolbarLayout(modifier, animation, batch, { width = it }, slots)
        }
    }) { measurables, constraints ->
        val capsule = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val hostWidth = constraints.constrainWidth(capsule.width)
        layout(hostWidth, constraints.constrainHeight(capsule.height)) {
            if (!visibility.isPresent) return@layout
            // 居中对齐的是当帧背景的浮点边界，整数坐标只在最后摆放时取
            val left = (hostWidth - width) / 2f
            val whole = left.roundToInt()
            capsule.placeWithLayer(whole, 0) { translationX = left - whole }
        }
    }
}

private val SingleShape = CouiShape(CouiFloatingToolbarDefaults.height / 2, 2f)

/** 玻璃胶囊：材质、投影、跟手形变和高光同底栏，进出场的缩放和透明度交给渲染器。 */
@Composable
private fun GlassToolbar(
    modifier: Modifier, visible: Boolean, backdrop: CouiBackdrop, dark: Boolean,
    shape: androidx.compose.ui.graphics.Shape, single: Boolean, visibility: CouiScaleVisibilityState,
    width: () -> Float, content: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val contour = LocalCouiContourGlowEnabled.current
    val tint = CouiTheme.materialTintFor(dark)
    val material = remember(dark, tint, density) {
        navigationMaterial(dark, Color.White, tint, density).copy(
            edgeAlpha = if (dark) .8f else .2f,
            edgeWidthDp = if (dark) 2.5f else 2.3f,
        )
    }
    val shadow = remember(dark, density, contour) { navigationShadow(dark, Color.White, density, contour) }
    val renderer = remember { CouiFloatingRenderer.standalone() }
    val contentLayer = rememberGraphicsLayer()
    val motion = rememberCouiTouchMotion(visible)
    val press = rememberCouiPressMotion()
    val (lightInput, drawLight) = rememberCouiSpotlight(visible, SpotlightPreset.OpaqueSmall2, dark)
    val height = with(density) { CouiFloatingToolbarDefaults.height.toPx() }
    Box(modifier.couiFloatingSurface(backdrop, renderer, material, shadow, shape, contentLayer, contour, foregroundComposition = true) {
        val x = motion.translationX.value
        val y = motion.translationY.value
        CouiFloatingSurface(
            bounds = Rect(x, y, x + width(), y + height),
            scaleX = (motion.scaleX.value + press.scale.value - 1f) * visibility.scale.value,
            scaleY = (motion.scaleY.value + press.scale.value - 1f) * visibility.scale.value,
            cornerWeight = if (single) 2f else 1f,
            cornerRadius = if (single) height / 2f else null,
            alpha = visibility.alpha.value.coerceIn(0f, 1f),
            visible = visibility.isPresent && width() > 0f,
        )
    }) {
        content(
            Modifier.graphicsLayer {
                if (size.width > 0f) transformOrigin = TransformOrigin(width() / (2f * size.width), .5f)
                translationX = motion.translationX.value
                translationY = motion.translationY.value
                scaleX = (motion.scaleX.value + press.scale.value - 1f) * visibility.scale.value
                scaleY = (motion.scaleY.value + press.scale.value - 1f) * visibility.scale.value
            }.couiTouchMotion(motion, visible, cancelOnConsumedMove = false, consumeDrag = true)
                .couiPressMotion(press, visible).then(lightInput)
                .drawWithContent {
                    contentLayer.pivotOffset = Offset(width() / 2f, height / 2f)
                    contentLayer.renderEffect = visibility.blurEffect
                    contentLayer.record { this@drawWithContent.drawContent() }
                }
                .clip(shape).drawBehind { drawLight?.invoke(this) },
        )
    }
}

@Composable
private fun ToolbarButton(
    modifier: Modifier, onClick: () -> Unit, enabled: Boolean, interactive: Boolean, dark: Boolean, content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val active = interactive && LocalToolbarInteractive.current
    val inset = if (LocalToolbarSingle.current) CouiFloatingToolbarDefaults.singleItemFeedbackInset else 0.dp
    val input = if (active) Modifier.couiToolbarFeedback(dark, source, enabled, pressFeedback = true, maskInset = inset)
        .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.clearAndSetSemantics {}
    Box(
        modifier.height(CouiFloatingToolbarDefaults.itemHeight).widthIn(min = CouiFloatingToolbarDefaults.itemSize).then(input),
        contentAlignment = Alignment.Center,
    ) { content() }
}

// ---- 增删动画：先把间距撑开或压紧，再弹进弹出 ----

private class ToolbarAnimation(scope: CoroutineScope, initial: ToolbarGroup) {
    private val waiting = ArrayDeque<ToolbarGroup>()
    private var requested: ToolbarGroup = initial
    var batch by mutableStateOf(ToolbarItems(initial, initial))
        private set
    val gap = Animatable(0f)
    val progress = CouiSpring(scope, 0f, minimumChange = 0.0001f)
    private var playing: ToolbarItems? by mutableStateOf(null)

    fun fraction(change: ToolbarItems): Float = if (playing === change) progress.value else 0f
    fun gapFraction(change: ToolbarItems): Float = if (playing === change) gap.value else 0f

    fun submit(group: ToolbarGroup) {
        if (requested == group) return
        requested = group
        // 正在演的演完再演下一批；中间攒下的只有最后一批算数
        if (batch.from == batch.to) batch = ToolbarItems(batch.to, group)
        else {
            waiting.clear()
            waiting.addLast(group)
        }
    }

    suspend fun play(change: ToolbarItems) {
        progress.snapTo(0f)
        gap.snapTo(0f)
        playing = change
        if (change.from == change.to) return
        val timing = tween<Float>(200, easing = LinearEasing)
        gap.animateTo(0.75f, timing)
        coroutineScope {
            launch { gap.animateTo(0f, timing) }
            suspendCancellableCoroutine { continuation ->
                progress.animateTo(1f, response = 0.5f, bounce = 0.4f, onEnd = { continuation.resume(Unit) })
                continuation.invokeOnCancellation { progress.cancel() }
            }
        }
        if (batch === change) batch = ToolbarItems(change.to, waiting.removeFirstOrNull() ?: change.to)
    }

    fun dispose() = progress.cancelComplete()
}

@Composable
private fun rememberToolbarAnimation(initial: ToolbarGroup): ToolbarAnimation {
    val scope = rememberCoroutineScope()
    val animation = remember(scope) { ToolbarAnimation(scope, initial) }
    val batch = animation.batch
    LaunchedEffect(batch) { animation.play(batch) }
    DisposableEffect(animation) { onDispose { animation.dispose() } }
    return animation
}

// ---- 摆放 ----

private class ToolbarItemData(val id: Any)

private fun Modifier.toolbarItem(id: Any): Modifier = then(object : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = ToolbarItemData(id)
})

private class ToolbarWidths {
    val measured = mutableMapOf<Any, Int>()
    var before: Map<Any, Int> = emptyMap()
        private set
    private var batch: ToolbarItems? = null

    fun begin(next: ToolbarItems) {
        if (batch === next) return
        batch = next
        // 同一批的起点不变，后面几帧只更新当帧量到的
        before = if (next.from == next.to) emptyMap() else measured.toMap()
    }
}

@Composable
private fun ToolbarLayout(
    modifier: Modifier, animation: ToolbarAnimation, batch: ToolbarItems, onWidth: (Float) -> Unit, content: @Composable () -> Unit,
) {
    val widths = remember { ToolbarWidths() }
    Layout(modifier = modifier, content = content) { measurables, constraints ->
        val ids = measurables.map { (it.parentData as? ToolbarItemData)?.id ?: it }
        widths.begin(batch)
        val height = constraints.constrainHeight(CouiFloatingToolbarDefaults.height.roundToPx())
        val children = ids.mapIndexed { index, id ->
            val previous = if (id !in batch.target && id in batch.old) widths.before[id]?.coerceAtMost(constraints.maxWidth) else null
            measurables[index].measure(Constraints(minWidth = previous ?: 0, maxWidth = previous ?: constraints.maxWidth, maxHeight = height))
                .also { widths.measured[id] = it.width }
        }
        if (batch.from == batch.to) widths.measured.keys.retainAll(ids.toSet())
        val frame = batch.frame(
            widths.measured, CouiFloatingToolbarDefaults.itemSpacing.roundToPx(), CouiFloatingToolbarDefaults.edgeInset.roundToPx(),
            animation.fraction(batch), animation.gapFraction(batch), layoutDirection == LayoutDirection.Rtl,
        )
        onWidth(frame.width.coerceIn(constraints.minWidth.toFloat(), constraints.maxWidth.toFloat()))
        layout(constraints.constrainWidth(frame.width.roundToInt()), height) {
            ids.forEachIndexed { index, id ->
                val position = frame.items[id]?.takeIf { it.scale > 0f } ?: return@forEachIndexed
                val child = children[index]
                val left = position.x.roundToInt()
                child.placeWithLayer(left, (height - child.height) / 2) {
                    translationX = position.x - left
                    scaleX = position.scale
                    scaleY = position.scale
                    alpha = position.scale.coerceAtMost(1f)
                }
            }
        }
    }
}
