package com.xjtu.toolbox.ui.glass.coui.menu

import android.animation.ArgbEvaluator
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import com.xjtu.toolbox.ui.glass.coui.CouiIcon as Icon
import com.xjtu.toolbox.ui.glass.coui.CouiText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.xjtu.toolbox.ui.components.IconMenuMorph
import com.xjtu.toolbox.ui.glass.coui.Checkbox
import com.xjtu.toolbox.ui.glass.coui.CouiCornerWeight
import com.xjtu.toolbox.ui.glass.coui.CouiShape
import com.xjtu.toolbox.ui.glass.coui.CouiStateProgress
import com.xjtu.toolbox.ui.glass.coui.SpotlightDiagnostic
import com.xjtu.toolbox.ui.glass.coui.isCouiTouchCancelled
import com.xjtu.toolbox.ui.glass.coui.CouiTouchMotion
import com.xjtu.toolbox.ui.glass.coui.couiTouchMotion
import com.xjtu.toolbox.ui.glass.coui.rememberCouiTouchMotion
import com.xjtu.toolbox.ui.glass.overlay.GlassAnchorFace
import com.xjtu.toolbox.ui.glass.overlay.GlassAnchorSurface
import com.xjtu.toolbox.ui.glass.overlay.GlassFaceFrame
import com.xjtu.toolbox.ui.overlay.CoverWhile
import com.xjtu.toolbox.ui.overlay.ElementTransform
import com.xjtu.toolbox.ui.overlay.OverlayHostState
import com.xjtu.toolbox.ui.overlay.OverlayLayer
import com.xjtu.toolbox.ui.overlay.rememberOverlayHost

internal val CouiMenuItemHeight = 40.dp
internal val CouiMenuMinWidth = 128.dp
internal val CouiMenuMaxWidth = 280.dp
private val CouiMenuItemStateHorizontalInset = 8.dp
private val CouiMenuItemStateVerticalInset = 1.5.dp
private val CouiMenuItemContentHorizontalPadding = 12.dp
private val CouiMenuItemContentVerticalPadding = 8.dp
private val CouiMenuItemIconSize = 20.dp
private val CouiMenuItemIconSpacing = 12.dp
internal val CouiMenuContentVerticalPadding = 8.dp
private val CouiMenuHeaderTopPadding = 4.dp
private val CouiMenuDividerThickness = 1.dp
private val CouiMenuDividerGap = 5.dp
private val CouiMenuDividerHeight = (CouiMenuDividerGap - CouiMenuItemStateVerticalInset) * 2f + CouiMenuDividerThickness
private const val CouiMenuSelectedContainerAlpha = 0.12f

/**
 * COUI 菜单项数据。
 *
 * @param value 菜单项提交给业务层的值。
 * @param text 菜单项显示文本。
 * @param icon 菜单项显示图标。
 * @param selected 是否展示为当前选中项。
 * @param enabled 是否允许点击或滑动提交。
 * @param checked 独立开关的勾选状态; null 表示普通菜单项, 与 selected 的选中样式独立。
 * @param iconTint 图标自定义颜色; null 时沿用菜单项文字颜色。
 * @param dividerBefore 手动在菜单项前添加分隔区域, 该区域不参与选中或提交。
 * @param children 二级菜单项; 非空时本项只负责展开, 不提交业务值。分隔线由子项的 dividerBefore 指定。
 */
data class CouiMenuItem<T>(
    val value: T,
    val text: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
    val dividerBefore: Boolean = false,
    val iconTint: Color? = null,
    val children: List<CouiMenuItem<T>> = emptyList(),
)

/**
 * COUI 菜单内容。
 *
 * @param expanded 菜单是否展开。
 * @param onDismissRequest 菜单请求关闭时的回调。
 * @param items 菜单项列表。
 * @param onItemClick 菜单项被点击或滑动松手提交时的回调。
 * @param modifier 菜单容器的修饰符。
 * @param offset 菜单相对锚点的偏移量。
 * @param properties 透传给底层 Popup 的弹窗属性；按钮变形（画在根部覆盖层）时只用 dismissOnBackPress、dismissOnClickOutside。
 * @param anchor 设置行提供的触点锚点; 不提供时沿用父布局定位。
 * @param headerText 顶部提示文本, 不参与选择或提交; null 或空字符串时不显示。
 * @param headerTextAlign 顶部提示文本的对齐方式。
 * @param themeTintEnabled 是否为采样材质叠加 Material 页面背景色的色相, 默认开启。
 */
@Composable
private fun <T> CouiMenuContent(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<CouiMenuItem<T>>,
    onItemClick: (CouiMenuItem<T>) -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    properties: PopupProperties = PopupProperties(focusable = true),
    anchor: CouiMenuAnchor? = null,
    placement: CouiMenuPlacement = CouiMenuPlacement.Touch,
    /** 按钮变形时，可见边缘相对布局边缘的内缩（触控区比可见圆钮大一圈时用）。 */
    anchorInset: DpOffset = DpOffset.Zero,
    headerText: String? = null,
    headerTextAlign: TextAlign = TextAlign.Center,
    themeTintEnabled: Boolean = true,
    trigger: (@Composable () -> Unit)? = null,
) {
    require(items.all { item -> item.children.all { it.children.isEmpty() } }) {
        "Menu 只支持两级菜单"
    }
    // 菜单所在的页面被切走（换了底栏页、被别的页盖住）：菜单连同它的动画状态整个移出组合，不演收起。
    // 菜单画在 App 根部的覆盖层（或 Popup 窗口）里，页面走了它不会跟着走；留着演完收起，
    // 就是一块按钮大小的东西挂在别的页面上。移出组合后覆盖层那一层随之撤掉，
    // 按钮也立刻放回来（CoverWhile 离开组合即交还），页面回来时是干净的
    if (!com.xjtu.toolbox.ui.components.LocalPageVisible.current.value) {
        if (expanded) LaunchedEffect(Unit) { onDismissRequest() }
        return
    }
    if (items.any { it.children.isNotEmpty() }) {
        CouiMenuWithSubMenu(
            expanded, onDismissRequest, items, onItemClick, modifier, offset, properties,
            anchor, placement, anchorInset, headerText, headerTextAlign, themeTintEnabled, trigger,
        )
        return
    }
    val selection = remember { CouiMenuSelection() }
    val effectivePlacement = resolveCouiMenuPlacement(placement, anchor)
    val motion = rememberCouiMenuMotion(expanded, morph = effectivePlacement == CouiMenuPlacement.FromElement)
    val touchMotion = rememberCouiTouchMotion(expanded)
    val menuShape = LocalCouiMenuStyle.current.shape
    val menuBackdrop = LocalCouiMenuBackdrop.current
    val material = if (menuBackdrop != null && (expanded || motion.visible)) {
        couiMenuMaterial(menuBackdrop, menuShape, expanded, motion, touchMotion, themeTintEnabled)
    } else {
        CouiMenuMaterial()
    }

    fun dismissMenu() {
        if (!expanded) return
        selection.pressedIndex.value = null
        onDismissRequest()
    }

    CouiMenuPopup(
        expanded = expanded,
        motion = motion,
        touchMotion = touchMotion,
        anchor = anchor,
        placement = effectivePlacement,
        anchorInset = anchorInset,
        onDismissRequest = ::dismissMenu,
        offset = offset,
        shape = menuShape,
        containerColor = if (menuBackdrop != null) Color.Transparent else LocalCouiMenuStyle.current.colors.container,
        modifier = modifier.then(material.drawing).then(material.input)
            .widthIn(min = CouiMenuMinWidth, max = CouiMenuMaxWidth),
        properties = properties,
        trigger = trigger,
    ) { scrollState ->
        CouiMenuList(items = items, expanded = expanded, onItemClick = onItemClick,
            selection = selection, scrollState = scrollState, headerText = headerText, headerTextAlign = headerTextAlign)
    }
}

internal class CouiMenuSelection {
    val pressedIndex = mutableStateOf<Int?>(null)
    val pressedIndicatorIndex = mutableStateOf<Int?>(null)
    val pressedIndicatorSession = mutableIntStateOf(0)
    var pressedIndicatorProgress by mutableStateOf(CouiStateProgress())
    var pressHandoff by mutableStateOf(false)

    fun restartIndicator() {
        pressedIndicatorProgress.dispose()
        pressedIndicatorProgress = CouiStateProgress()
        pressHandoff = false
        pressedIndicatorSession.intValue++
    }

    fun handoffPress(progress: Float) {
        pressedIndicatorProgress.dispose()
        pressedIndex.value = null
        pressedIndicatorIndex.value = 0
        pressedIndicatorProgress = CouiStateProgress(progress)
        pressHandoff = true
        pressedIndicatorSession.intValue++
    }

    fun clear() {
        pressedIndicatorProgress.dispose()
        pressedIndex.value = null
        pressedIndicatorIndex.value = null
    }
}

@Composable
internal fun <T> CouiMenuList(
    modifier: Modifier = Modifier,
    items: List<CouiMenuItem<T>>,
    expanded: Boolean,
    onItemClick: (CouiMenuItem<T>) -> Unit,
    selection: CouiMenuSelection,
    scrollState: ScrollState,
    headerText: String? = null,
    headerTextAlign: TextAlign = TextAlign.Center,
    panel: CouiMenuPanel<T>? = null,
    activeSubMenuIndex: Int? = null,
    onSubMenuHeaderClick: (() -> Unit)? = null,
) {
    var pressedIndex by selection.pressedIndex
    var pressedIndicatorIndex by selection.pressedIndicatorIndex
    val pressedIndicatorSession by selection.pressedIndicatorSession
    val currentOnItemClick by rememberUpdatedState(onItemClick)
    val context = LocalContext.current
    val accessibilityManager = remember(context) {
        context.getSystemService(AccessibilityManager::class.java)
    }
    val hapticFeedback = LocalHapticFeedback.current
    var measuredHeaderHeightPx by remember { mutableStateOf(0) }
    val headerHeightPx = if (headerText.isNullOrEmpty()) 0 else measuredHeaderHeightPx
    val density = LocalDensity.current
    val itemHeightPx = with(density) { CouiMenuItemHeight.roundToPx() }
    val dividerHeightPx = with(density) { CouiMenuDividerHeight.roundToPx() }
    val contentPaddingPx = with(density) { CouiMenuContentVerticalPadding.roundToPx() }
    var nextItemTopPx = 0
    val itemTopsPx = items.map { item ->
        if (item.dividerBefore) nextItemTopPx += dividerHeightPx
        val top = nextItemTopPx
        nextItemTopPx += itemHeightPx
        top
    }
    panel?.items = items
    panel?.itemTops = itemTopsPx
    panel?.headerHeight = headerHeightPx
    panel?.itemHeight = itemHeightPx
    Column(
        modifier = modifier.then(if (expanded && panel == null) {
            Modifier.pointerInput(expanded, items, itemHeightPx, dividerHeightPx, itemTopsPx, headerHeightPx, contentPaddingPx, hapticFeedback, accessibilityManager) {
                fun itemIndexAtY(positionY: Float): Int? {
                    return itemTopsPx.indexOfFirst { top ->
                        positionY >= top && positionY < top + itemHeightPx
                    }.takeIf { it >= 0 }
                }

                fun enabledItemIndexAt(position: Offset): Int? {
                    if (position.x < 0f || position.x >= size.width) return null
                    return itemIndexAtY(position.y - contentPaddingPx - headerHeightPx)?.takeIf { items[it].enabled }
                }

                fun isNonSelectableContentAt(position: Offset): Boolean {
                    if (position.x < 0f || position.x >= size.width) return false
                    val contentY = position.y - contentPaddingPx
                    if (contentY < 0f) return false
                    if (contentY < headerHeightPx) return true
                    val itemY = contentY - headerHeightPx
                    return items.indices.any { index ->
                        items[index].dividerBefore &&
                            itemY >= itemTopsPx[index] - dividerHeightPx && itemY < itemTopsPx[index]
                    }
                }

                try {
                    awaitPointerEventScope {
                        while (true) {
                            // 对应 COUI dispatchTouchEvent 在 super 前记录 DOWN, 外层滚动条仍优先消费。
                            val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                            if (downEvent.changes.count { it.pressed } != 1) continue
                            val down = downEvent.changes
                                .firstOrNull { it.pressed && !it.previousPressed && !it.isConsumed }
                                ?: continue
                            if (scrollState.isScrollInProgress ||
                                accessibilityManager?.isTouchExplorationEnabled == true
                            ) continue
                            val canSlideSelect = scrollState.maxValue == 0
                            var pendingIndex = enabledItemIndexAt(down.position)
                            val initialIndex = pendingIndex
                            var movedBetweenItems = false
                            if (pendingIndex != null) selection.restartIndicator()
                            pressedIndex = pendingIndex
                            pendingIndex?.let { pressedIndicatorIndex = it }
                            var pointerPressed = true
                            while (pointerPressed) {
                                val event = awaitPointerEvent()
                                if (event.isCouiTouchCancelled() || event.changes.count { it.pressed } > 1 ||
                                    accessibilityManager?.isTouchExplorationEnabled == true
                                ) {
                                    event.changes.forEach { it.consume() }
                                    pendingIndex = null
                                    break
                                }
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    if (change == null) pendingIndex = null
                                    pointerPressed = false
                                } else if (!canSlideSelect) {
                                    // 厂商可滚动菜单超过 touch slop 后交给滚动, 不切换滑选项。
                                    if (scrollState.isScrollInProgress ||
                                        kotlin.math.abs(change.position.y - down.position.y) > viewConfiguration.touchSlop
                                    ) {
                                        pendingIndex = null
                                        break
                                    }
                                } else {
                                    val nextIndex = enabledItemIndexAt(change.position)
                                    if (isNonSelectableContentAt(change.position)) {
                                        // COUI 的提示与分隔区域不切换目标, 也不让共享遮罩退场。
                                        if (pendingIndex != null) movedBetweenItems = true
                                    } else if (nextIndex == null) {
                                        movedBetweenItems = true
                                        pendingIndex = null
                                        pressedIndex = null
                                    } else if (nextIndex != pendingIndex) {
                                        if (pendingIndex == null) selection.restartIndicator()
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        pendingIndex = nextIndex
                                        pressedIndex = nextIndex
                                        pressedIndicatorIndex = nextIndex
                                        if (nextIndex != initialIndex) movedBetweenItems = true
                                    }
                                    // 对应厂商 cancelLastItemSelect, 防止原项点击与滑选各提交一次。
                                    if (movedBetweenItems || pendingIndex == null) change.consume()
                                }
                            }
                            if (movedBetweenItems) {
                                pendingIndex?.let { index -> currentOnItemClick(items[index]) }
                            }
                            pressedIndex = null
                        }
                    }
                } finally {
                    // 列表更新或修饰符移除也会取消协程, 此时不能保留旧项遮罩。
                    pressedIndex = null
                    pressedIndicatorIndex = null
                }
            }
        } else {
            Modifier
        })
            // 留白须在 DOWN 命中范围内; 内容坐标仍以留白内侧为原点, 并随列表滚动。
            .padding(vertical = CouiMenuContentVerticalPadding)
            .onGloballyPositioned { panel?.contentCoordinates = it },
    ) {
        if (!headerText.isNullOrEmpty()) {
            CouiMenuHeader(
                modifier = Modifier.onSizeChanged { measuredHeaderHeightPx = it.height },
                text = headerText,
                textAlign = headerTextAlign,
            )
        }
        Box {
            key(pressedIndicatorSession) {
                CouiMenuPressedIndicator(
                    itemTop = pressedIndicatorIndex?.let { index ->
                        itemTopsPx.getOrNull(index)?.let { with(density) { it.toDp() } }
                    },
                    visible = pressedIndex != null,
                    progress = selection.pressedIndicatorProgress,
                    pressHandoff = selection.pressHandoff,
                    onFadeOutFinished = {
                        if (pressedIndex == null) pressedIndicatorIndex = null
                    }
                )
            }
            Column {
                items.forEachIndexed { index, item ->
                    if (item.dividerBefore) CouiMenuDivider()
                    val headerClick = if (index == 0) onSubMenuHeaderClick else null
                    CouiMenuRow(
                        item = item,
                        subMenuExpanded = index == activeSubMenuIndex,
                        sharedMaskVisible = pressedIndicatorIndex != null,
                        onClick = if (!item.enabled || (!expanded && headerClick == null)) null else {
                            {
                                pressedIndex = null
                                if (headerClick != null) headerClick() else onItemClick(item)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CouiMenuHeader(modifier: Modifier = Modifier, text: String, textAlign: TextAlign) {
    val dark = LocalCouiMenuStyle.current.isDark
    val horizontalPadding = CouiMenuItemStateHorizontalInset + CouiMenuItemContentHorizontalPadding
    Text(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                top = CouiMenuHeaderTopPadding,
                end = horizontalPadding,
                bottom = CouiMenuItemContentVerticalPadding,
            ),
        style = LocalCouiMenuStyle.current.headerTextStyle,
        color = Color(if (dark) 0x8AFFFFFF else 0x8A000000),
        textAlign = textAlign,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 按钮变形（[CouiMenuPlacement.FromElement]）只在和按钮同一个窗口的根部覆盖层里做；
 * 没有锚点、或这个窗口没有覆盖层宿主（对话框、底部弹窗里）时退回从触点弹出。
 */
@Composable
internal fun resolveCouiMenuPlacement(placement: CouiMenuPlacement, anchor: CouiMenuAnchor?): CouiMenuPlacement {
    if (placement != CouiMenuPlacement.FromElement) return placement
    val host = rememberOverlayHost()
    return if (anchor != null && host != null) CouiMenuPlacement.FromElement else CouiMenuPlacement.Touch
}

/**
 * 菜单的容器。菜单本身（面板、材质、投影、子菜单）在各条路径上完全相同：
 *
 * - 从触点弹出（[CouiMenuPlacement.Touch]）：与 COUI 一致, 菜单在一块「可用区域」里独立定位和变换。
 *   有同窗口的覆盖层宿主时这块区域是根部覆盖层里摆在窗口可见区域上的一个盒子（[couiMenuVisibleFrame]），
 *   和页面同一个窗口、同一帧上屏；定位照 Popup 的入参自己算（[CouiMenuMotionPositionProvider.placeInLayer]），
 *   触点、父布局、可见区域、弹出路径与弹簧和 Popup 路径逐项一致。没有宿主（对话框、底部弹窗里）时这块区域是
 *   一个容纳整个可用区域的 Popup 窗口。
 * - 按钮变成菜单（[CouiMenuPlacement.FromElement]）：画在和按钮**同一个窗口**的根部覆盖层里（OverlayLayer）。
 *   Popup 是另一个窗口，和主窗口不在同一帧上屏，按钮和面板交接时总有一两帧两份叠着（投影加重）或一份都没有；
 *   同一个窗口里，「按钮藏」和「覆盖层画」读同一份状态（[CouiMenuMotion.coversElement]），同一帧切换。
 *   按钮那一端由覆盖层照按钮交出来的外观画（GlassAnchorSurface：同采样源、同材质、同投影、同图标、
 *   同按压形变），和按钮逐像素一样，所以整段变形只有打开、收起落定两次硬切，不需要任何交叉淡化。
 *   覆盖层宿主在窗口采样源之外，菜单采样时采不到自己。
 */
@Composable
internal fun CouiMenuPopup(
    expanded: Boolean,
    motion: CouiMenuMotion,
    touchMotion: CouiTouchMotion,
    anchor: CouiMenuAnchor?,
    placement: CouiMenuPlacement = CouiMenuPlacement.Touch,
    anchorInset: DpOffset = DpOffset.Zero,
    onDismissRequest: () -> Unit,
    offset: DpOffset,
    shape: Shape,
    containerColor: Color,
    modifier: Modifier,
    properties: PopupProperties,
    rootModifier: Modifier = Modifier,
    touchInputOnRoot: Boolean = false,
    mainTransition: Modifier = Modifier,
    transitionProgress: (() -> Float)? = null,
    onPositioned: (CouiMenuMotionPositionProvider) -> Unit = {},
    overlay: @Composable BoxScope.(CouiMenuMotionPositionProvider) -> Unit = {},
    onOutsideRequest: (Offset) -> Unit = { onDismissRequest() },
    scrollState: ScrollState = rememberScrollState(),
    scrollBar: CouiMenuScrollBar = remember(scrollState) { CouiMenuScrollBar(scrollState) },
    scrollEnabled: Boolean = true,
    /** 按钮变形时按钮里的图标：由面板带着走，在小面板上和内容交接。 */
    trigger: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(ScrollState) -> Unit,
) {
    LaunchedEffect(expanded, scrollState) {
        if (expanded) {
            scrollState.stopScroll(MutatePriority.PreventUserInput)
            scrollState.scrollTo(0)
        }
    }
    // 同窗口的覆盖层宿主：有就画在覆盖层里（从触点弹出也一样），没有（对话框、底部弹窗里）才用 Popup 窗口
    val host = rememberOverlayHost()
    val inWindow = host != null
    // 按钮变形只走覆盖层（resolveCouiMenuPlacement 已确认有宿主和锚点）
    val morphInWindow = inWindow && placement == CouiMenuPlacement.FromElement && motion.morph && anchor != null
    val element = anchor?.element
    val anchorSurface = if (morphInWindow) element?.appearance as? GlassAnchorSurface else null
    if (morphInWindow && element != null) {
        // 覆盖层替按钮画着的这段时间按钮藏起来；离开组合（收起演完、页面被切走）立即交还
        element.CoverWhile { motion.coversElement }
        SideEffect {
            motion.anchorTransform = anchorSurface?.transform ?: IdentityAnchorTransform
            motion.hasAnchorSurface = anchorSurface != null
        }
    }
    if (!expanded && !motion.visible) return
    val shadow = rememberCouiMenuShadow(shape, motion, touchMotion, transitionProgress)

    val density = LocalDensity.current
    val materialPositionProvider = remember(offset, density) { CouiMenuPositionProvider(offset, density) }
    val touchOffsetY = with(LocalDensity.current) { offset.y.roundToPx() }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val insetX = with(density) { anchorInset.x.roundToPx() }
    val insetY = with(density) { anchorInset.y.roundToPx() }
    val positionProvider = remember(
        materialPositionProvider, motion, anchor, touchOffsetY, placement, marginPx, insetX, insetY,
    ) {
        CouiMenuMotionPositionProvider(
            materialPositionProvider, motion,
            anchorPosition = { anchor?.positionInWindow },
            visibleWindowBounds = { anchor?.visibleWindowBounds },
            touchOffsetY = touchOffsetY,
            elementBounds = { anchor?.boundsInWindow },
            placement = placement,
            horizontalMarginPx = marginPx,
            elementInsetX = insetX,
            elementInsetY = insetY,
            elementSurfaceBounds = { element?.takeIf { it.appearance is GlassAnchorSurface }?.surfaceBoundsInWindow },
        )
    }
    val currentOnOutsideRequest by rememberUpdatedState(onOutsideRequest)
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val hostView = LocalView.current
    val layoutDirection = LocalLayoutDirection.current
    val menuStyle = LocalCouiMenuStyle.current
    val morphWeight = (menuStyle.shape as? CouiShape)?.cornerWeight ?: CouiCornerWeight
    val outsideEnabled = expanded && properties.dismissOnClickOutside
    if (inWindow && !morphInWindow) {
        // Popup 的定位入参里有它在调用处的父布局矩形（键盘、无障碍点击没有触点时菜单按它摆）。
        // 覆盖层没有这个回调：和 Popup 自己一样，在调用处放一个零尺寸探针读父布局
        Spacer(Modifier.onGloballyPositioned { positionProvider.parentCoordinates = it.parentLayoutCoordinates })
    }
    val body: @Composable BoxScope.() -> Unit = {
        // 背景是菜单的兄弟节点, 仅菜单外的按下命中它, 不截获菜单拖动。
        // 覆盖层和页面在同一个窗口：这一下按住要吃掉，不能再落到下面的页面上（Popup 窗口原本就会吃掉）。
        Spacer(
            Modifier.matchParentSize().then(if (!outsideEnabled) Modifier else Modifier.pointerInput(inWindow) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.firstOrNull { it.pressed && !it.previousPressed }
                            ?.let { currentOnOutsideRequest(it.position) }
                        if (inWindow) event.changes.forEach { it.consume() }
                    }
                }
            }),
        )
        Box(
            Modifier
                .absoluteOffset {
                    // 覆盖层没有 Popup 的定位回调：摆放时自己算（元素 / 触点所在的行滚动、顶栏折叠时跟着重摆）
                    when {
                        morphInWindow -> positionProvider.placeFromElement() ?: positionProvider.menuPosition
                        inWindow -> positionProvider.placeInLayer(layoutDirection) ?: positionProvider.menuPosition
                        else -> positionProvider.menuPosition
                    }
                }
                .onSizeChanged { positionProvider.menuSize = it }
                .then(shadow.drawing),
        ) {
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        val frame = motion.frame
                        scaleX = frame.scale * touchMotion.scaleX.value
                        scaleY = frame.scaleY * touchMotion.scaleY.value
                        translationX = frame.translation.x + touchMotion.translationX.value
                        translationY = frame.translation.y + touchMotion.translationY.value
                        alpha = frame.alpha
                        transformOrigin = TransformOrigin.Center
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        // 按钮变形：外框裁到此刻的轮廓
                        val morph = motion.morphFrame
                        clip = morph != null
                        this.shape = if (morph != null) {
                            CouiMenuMorphShape(morph, menuStyle.resolvedRadius.toPx(), morphWeight)
                        } else RectangleShape
                    }
                    .then(mainTransition)
                    .then(shadow.surface)
                    .then(if (!touchInputOnRoot) Modifier.couiTouchMotion(touchMotion, expanded) else Modifier)
                    .then(if (properties.excludeFromSystemGesture) Modifier.systemGestureExclusion() else Modifier)
                    .background(containerColor, shape)
                    .clip(shape)
                    .then(modifier)
                    .then(if (motion.morph) Modifier.couiMenuMorphContent(motion) else Modifier)
                    .width(IntrinsicSize.Max)
                    .then(couiMenuScrollBar(scrollBar, expanded, scrollEnabled,
                        dark = LocalCouiMenuStyle.current.isDark,
                        contentPadding = CouiMenuContentVerticalPadding))
                    .verticalScroll(scrollState, enabled = scrollEnabled)
                    .semantics { isTraversalGroup = true },
                content = { content(scrollState) },
            )
        }
        // 按钮那一端：照按钮交出来的外观画一份按钮（投影、材质、跟手光），面板长开时淡去
        if (anchorSurface != null) CouiMenuMorphFace(motion, anchorSurface)
        if (motion.morph) CouiMenuMorphIcon(motion, anchorSurface, trigger)
        overlay(positionProvider)
    }
    if (host != null) {
        // 从触点弹出时菜单根只占窗口可见区域：可见区域外（状态栏、导航栏、输入法那一块）的按下落到覆盖层的
        // 外部点击上，换成菜单根的坐标再交给同一个处理（子菜单据此判断按的是不是面板）
        val outsideOfRoot = remember(positionProvider, host) {
            { point: Offset ->
                val origin = positionProvider.popupOriginInHostWindow
                val rootOffset = if (origin == null) Offset.Zero else Offset(origin.x.toFloat(), origin.y.toFloat()) - host.originInWindow
                currentOnOutsideRequest(point - rootOffset)
            }
        }
        val safeDrawing = WindowInsets.safeDrawing
        OverlayLayer(
            interactive = expanded,
            onOutsideTap = if (outsideEnabled) outsideOfRoot else null,
            onBack = if (properties.dismissOnBackPress) ({ currentOnDismissRequest() }) else null,
        ) {
            Box(
                modifier = (if (morphInWindow) Modifier.fillMaxSize() else Modifier.couiMenuVisibleFrame(hostView, host, safeDrawing))
                    // 按钮变形只在「激活」期画：打开前（还在定位）不画，收起落定的同一帧停画——和按钮藏 / 显读同一份状态。
                    // 从触点弹出没有要交接的元素，一直画（打开前透明度弹簧还在 0）
                    .graphicsLayer { alpha = if (!morphInWindow || motion.coversElement) 1f else 0f }
                    .onGloballyPositioned { coordinates ->
                        positionProvider.popupOriginInHostWindow = coordinates.positionInWindow().round()
                        positionProvider.hostSize = coordinates.size
                        onPositioned(positionProvider)
                    }.then(rootModifier),
                contentAlignment = AbsoluteAlignment.TopLeft,
                content = body,
            )
        }
        return
    }
    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = properties.withMenuInput(expanded),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                val hostOnScreen = IntArray(2)
                val hostInWindow = IntArray(2)
                hostView.getLocationOnScreen(hostOnScreen)
                hostView.getLocationInWindow(hostInWindow)
                // 系统会移动全窗口 Popup 以避让 Insets, 不能把请求的 (0, 0) 当作实际原点。
                positionProvider.popupOriginInHostWindow = coordinates.positionOnScreen().round() - IntOffset(
                    hostOnScreen[0] - hostInWindow[0],
                    hostOnScreen[1] - hostInWindow[1],
                )
                onPositioned(positionProvider)
            }.then(rootModifier),
            contentAlignment = AbsoluteAlignment.TopLeft,
            content = body,
        )
    }
}

private val IdentityAnchorTransform: () -> ElementTransform = { ElementTransform.Identity }

/**
 * 从触点弹出时覆盖层里的菜单根：摆在窗口的可见区域上（扣掉系统栏、输入法），占的正是 Popup 窗口占的那块。
 * 菜单的最大尺寸、Popup 的 windowSize、子菜单的上下边界都按这块区域算，和 Popup 路径一致。
 * 拿不到可见区域时铺满覆盖层。
 *
 * 可见区域是向视图查询的、不是状态：顺带读一下 [insets]（状态），输入法弹出 / 收起、系统栏变化时跟着重新量。
 */
private fun Modifier.couiMenuVisibleFrame(view: View, host: OverlayHostState, insets: WindowInsets): Modifier =
    layout { measurable, constraints ->
        insets.getTop(this)
        insets.getBottom(this)
        insets.getLeft(this, layoutDirection)
        insets.getRight(this, layoutDirection)
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val frame = view.visibleWindowFrame()
        if (frame == null) {
            val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
            return@layout layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
        }
        val width = frame.width.coerceIn(0, constraints.maxWidth)
        val height = frame.height.coerceIn(0, constraints.maxHeight)
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            // 宿主左上角的窗口坐标在摆放时读：宿主挪了跟着重摆
            val origin = host.originInWindow.round()
            placeable.place(
                (frame.left - origin.x).coerceIn(0, constraints.maxWidth - width),
                (frame.top - origin.y).coerceIn(0, constraints.maxHeight - height),
            )
        }
    }

/** 按钮那一端的按钮外观：尺寸进度 0 时就是按钮本身，长到 [MorphAnchorFaceFade] 时淡完、只剩菜单。 */
@Composable
private fun CouiMenuMorphFace(motion: CouiMenuMotion, surface: GlassAnchorSurface) {
    val bounds = motion.morphBounds ?: return
    GlassAnchorFace(surface, bounds.start.size) {
        motion.morphFrame?.let { GlassFaceFrame(it.rect, morphAnchorFaceAlpha(it.sizeProgress)) }
    }
}

/** 按钮变形时的菜单内容：先是一块干净的面板，撑开后才由模糊变清晰地显出来。 */
private fun Modifier.couiMenuMorphContent(motion: CouiMenuMotion): Modifier = graphicsLayer {
    val morph = motion.morphFrame
    alpha = morph?.contentAlpha ?: 1f
    val blur = IconMenuMorph.CONTENT_BLUR.toPx() * (morph?.contentBlur ?: 0f)
    renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
}

/**
 * 按钮的图标：跟着面板走，在小面板上和内容交接。
 * 按钮交出了外观时用它的内容拷贝，按按钮表面的尺寸排版、跟着按钮的按压缩放，落在按钮上时和按钮里的图标重合；
 * 没交时退回调用方给的 [icon]。
 */
@Composable
private fun CouiMenuMorphIcon(motion: CouiMenuMotion, surface: GlassAnchorSurface?, icon: (@Composable () -> Unit)?) {
    val content = surface?.content ?: icon ?: return
    val start = motion.morphBounds?.start
    val density = LocalDensity.current
    val sizing = if (surface != null && start != null) {
        with(density) { Modifier.size(start.width.toDp(), start.height.toDp()) }
    } else Modifier
    Box(
        Modifier
            .clearAndSetSemantics {}
            .then(sizing)
            .graphicsLayer {
                val morph = motion.morphFrame
                alpha = morph?.iconAlpha ?: 0f
                if (morph != null) {
                    translationX = morph.rect.center.x - size.width / 2f
                    translationY = morph.rect.center.y - size.height / 2f
                    scaleX = morph.iconScaleX
                    scaleY = morph.iconScaleY
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * 按钮变形中的面板轮廓：屏幕上是此刻的圆角矩形，圆角和圆角形状从按钮的正圆过渡到菜单的，
 * 再换回面板自身（缩放前）的坐标。
 */
private class CouiMenuMorphShape(
    private val frame: CouiMenuMorphFrame,
    private val endRadius: Float,
    private val endWeight: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = frame.radius(endRadius) / density.density
        val weight = lerp(2f, endWeight, frame.sizeProgress).coerceAtLeast(2f)
        val path = Path()
        path.addOutline(CouiShape(radius.dp, weight).createOutline(frame.rect.size, layoutDirection, density))
        path.transform(Matrix().apply { scale(1f / frame.scaleX, 1f / frame.scaleY) })
        return Outline.Generic(path)
    }
}

/**
 * 绘制滑动预选框，使预选切换时只移动同一个状态层。
 *
 * @param itemTop 当前预选项的顶部位置, 包含分隔区域高度; null 时不绘制。
 * @param visible 是否显示预选框，用于按下和松手时的淡入淡出。
 * @param onFadeOutFinished 淡出完成后清理保留的绘制位置。
 */
@Composable
private fun CouiMenuPressedIndicator(
    itemTop: Dp?,
    visible: Boolean,
    progress: CouiStateProgress,
    pressHandoff: Boolean,
    onFadeOutFinished: () -> Unit
) {
    if (itemTop == null) {
        return
    }
    val dark = LocalCouiMenuStyle.current.isDark
    // COUITouchRecyclerView 的共享遮罩以 hover 色作为按压终色。
    val maskColor = if (dark) 0x26FFFFFF else 0x14000000
    val evaluator = remember { ArgbEvaluator() }
    val currentOnFadeOutFinished by rememberUpdatedState(onFadeOutFinished)
    DisposableEffect(progress) { onDispose { progress.dispose() } }
    LaunchedEffect(visible, progress, pressHandoff) {
        // animateToProgressFrom 交接的预选框直接淡出，不补短按最低进度。
        progress.setActive(visible, minimumPress = !pressHandoff, onHidden = { currentOnFadeOutFinished() })
    }
    val offsetY by animateDpAsState(
        targetValue = itemTop,
        // COUI TouchRecyclerView 的垂直菜单使用 response=0.15, bounce=0。
        animationSpec = spring(dampingRatio = 1f, stiffness = 1754.5962f),
        label = "couiMenuPressedIndicatorOffsetY",
    )

    Box(
        modifier = Modifier
            .offset { IntOffset(0, offsetY.roundToPx()) }
            .padding(horizontal = CouiMenuItemStateHorizontalInset)
            .fillMaxWidth()
            .height(CouiMenuItemHeight)
            .clip(LocalCouiMenuStyle.current.itemShape)
            .drawBehind {
                drawRect(Color(evaluator.evaluate(progress.value.coerceIn(0f, 1f), 0, maskColor) as Int))
            }
    )
}

/** 展开时保留调用方的输入配置; 收起动画保留窗口, 但立即释放触摸和焦点。 */
private fun PopupProperties.withMenuInput(expanded: Boolean): PopupProperties {
    var flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    if (!expanded || !focusable) {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    }
    if (!expanded) {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }
    if (securePolicy == SecureFlagPolicy.SecureOn) {
        flags = flags or WindowManager.LayoutParams.FLAG_SECURE
    }
    if (!clippingEnabled) {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
    return PopupProperties(
        flags = flags,
        inheritSecurePolicy = securePolicy == SecureFlagPolicy.Inherit,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        // 手势排除由菜单节点提供, 不能排除全窗口的系统返回手势。
        excludeFromSystemGesture = false,
        usePlatformDefaultWidth = false,
        windowType = windowType,
        windowToken = windowToken,
        // 本仓库的 Compose 1.12.1 的 PopupProperties 尚无 blurBehindRadius / scrimAlpha 参数;
        // 菜单不使用窗口级背景模糊与弹窗遮罩, 因此不转发这两项, 其余字段保持一致。
    )
}

@Composable
private fun <T> CouiMenuRow(
    item: CouiMenuItem<T>,
    sharedMaskVisible: Boolean,
    subMenuExpanded: Boolean = false,
    onClick: (() -> Unit)?
) {
    val clickInteractionSource = remember { MutableInteractionSource() }
    val selectedColor = LocalCouiMenuStyle.current.colors.primary
    val onSurfaceColor = LocalCouiMenuStyle.current.colors.onSurface
    val textColor = when {
        !item.enabled -> onSurfaceColor.copy(alpha = 0.38f)
        item.selected -> selectedColor
        else -> onSurfaceColor
    }
    val rowModifier = Modifier
        .fillMaxWidth()
        .height(CouiMenuItemHeight)
        .padding(horizontal = CouiMenuItemStateHorizontalInset, vertical = CouiMenuItemStateVerticalInset)
        .clip(LocalCouiMenuStyle.current.itemShape)
        .then(
            if (item.selected) {
                Modifier.background(selectedColor.copy(alpha = CouiMenuSelectedContainerAlpha))
            } else {
                Modifier
            }
        )
        .then(couiMenuItemMask(clickInteractionSource, item.enabled && onClick != null, sharedMaskVisible,
            dark = LocalCouiMenuStyle.current.isDark))
        .then(
            if (item.checked != null) {
                Modifier.toggleable(
                    value = item.checked,
                    enabled = item.enabled && onClick != null,
                    role = Role.Checkbox,
                    interactionSource = clickInteractionSource,
                    indication = null,
                    onValueChange = { onClick?.invoke() }
                )
            } else if (onClick != null) {
                Modifier.clickable(
                    enabled = item.enabled,
                    interactionSource = clickInteractionSource,
                    indication = null,
                    onClick = onClick
                )
            } else {
                Modifier
            }
        )
        .padding(
            horizontal = CouiMenuItemContentHorizontalPadding,
            // 状态层内缩计入行内边距, 保持内容可用高度。
            vertical = CouiMenuItemContentVerticalPadding - CouiMenuItemStateVerticalInset
        )

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        item.checked?.let { checked ->
            Checkbox(
                checked = checked,
                enabled = item.enabled,
                shape = LocalCouiMenuStyle.current.checkboxShape,
                borderShape = LocalCouiMenuStyle.current.checkboxBorderShape,
                colors = LocalCouiMenuStyle.current.checkboxColors,
            )
            Spacer(modifier = Modifier.width(CouiMenuItemIconSpacing))
        }
        item.icon?.let { icon ->
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(CouiMenuItemIconSize),
                tint = if (item.enabled) item.iconTint ?: textColor else textColor
            )
            Spacer(modifier = Modifier.width(CouiMenuItemIconSpacing))
        }
        Text(
            text = item.text,
            modifier = Modifier.weight(1f),
            style = LocalCouiMenuStyle.current.itemTextStyle,
            color = textColor
        )
        if (item.children.isNotEmpty()) {
            Spacer(Modifier.width(CouiMenuItemIconSpacing))
            Icon(
                imageVector = CouiMenuSubMenuIndicator,
                contentDescription = null,
                modifier = Modifier.size(width = 14.dp, height = 24.dp),
                tint = onSurfaceColor.copy(alpha = when {
                    !item.enabled -> 0.38f
                    subMenuExpanded -> 1f
                    else -> 0.30f
                }),
            )
        }
    }
}

@Composable
private fun CouiMenuDivider() {
    val outline = LocalCouiMenuStyle.current.colors.outlineVariant
    val color = outline.copy(alpha = outline.alpha * 0.6f)
    Spacer(
        Modifier.fillMaxWidth().height(CouiMenuDividerHeight).drawBehind {
            val inset = (CouiMenuItemStateHorizontalInset + CouiMenuItemContentHorizontalPadding).toPx()
            drawLine(
                color = color,
                start = Offset(inset, size.height / 2f),
                end = Offset(size.width - inset, size.height / 2f),
                strokeWidth = CouiMenuDividerThickness.toPx(),
            )
        },
    )
}

/** 默认使用当前 COUI 主题；显式 style 优先。菜单独立管理窗口、输入和退场资源。 */
@Composable
fun <T> Menu(
    modifier: Modifier = Modifier,
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<CouiMenuItem<T>>,
    onItemClick: (CouiMenuItem<T>) -> Unit,
    style: CouiMenuStyle = CouiMenuDefaults.style(),
    offset: DpOffset = DpOffset.Zero,
    properties: PopupProperties = PopupProperties(focusable = true),
    anchor: CouiMenuAnchor? = null,
    /** 从触点长出来，还是按钮本身变成菜单（[CouiMenuPlacement.FromElement]）。 */
    placement: CouiMenuPlacement = CouiMenuPlacement.Touch,
    /** 按钮变形时，可见边缘相对布局边缘的内缩（触控区比可见圆钮大一圈时用）。 */
    anchorInset: DpOffset = DpOffset.Zero,
    headerText: String? = null,
    headerTextAlign: TextAlign = TextAlign.Center,
    onSpotlightDiagnostic: ((SpotlightDiagnostic) -> Unit)? = null,
    /** [CouiMenuPlacement.FromElement] 时按钮里的图标：变形时由面板带着走。 */
    trigger: (@Composable () -> Unit)? = null,
) {
    CompositionLocalProvider(
        LocalCouiMenuStyle provides style,
        LocalCouiMenuDiagnostic provides onSpotlightDiagnostic,
    ) {
        CouiMenuContent(
            expanded, onDismissRequest, items, onItemClick, modifier,
            offset, properties, anchor, placement, anchorInset, headerText, headerTextAlign,
            style.themeTint.alpha > 0f, trigger,
        )
    }
}
