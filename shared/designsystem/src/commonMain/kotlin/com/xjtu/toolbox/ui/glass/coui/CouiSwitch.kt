// 移植自 COUI-Kit `switch/Switch.kt`、`CouiSwitchLoadingMotion.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
//
// 和原厂不同的地方：
//   1. 「等待中」的圈自己画成一段圆弧：原厂那张 switch_loading 图不在 MPL 授权范围内，没有搬。
//   2. 滑块上可以画主题的图案（[CouiSwitchArt]），轨道颜色由宿主给。
//   3. 触摸热区靠 Compose 自带的最小触摸尺寸外扩，不占布局，换掉旧开关时各页的行高不变。
//   4. 按压和速度用 Compose 的指针事件，桌面、网页的鼠标也能拖。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.internal.blur
import com.xjtu.toolbox.ui.rememberHaptics
import kotlinx.coroutines.launch

@Immutable
data class CouiSwitchColors(
    val checkedTrack: Color,
    val uncheckedTrack: Color,
    val thumb: Color,
    val disabledCheckedTrack: Color,
    val disabledUncheckedTrack: Color,
    val disabledThumb: Color,
    val focusOutline: Color = checkedTrack.copy(alpha = .4f),
)

/** 画在滑块上的图案：[bounds] 是滑块此刻的位置，[checked] 是宿主的值。 */
typealias CouiSwitchArt = DrawScope.(bounds: Rect, checked: Boolean) -> Unit

object CouiSwitchDefaults {
    val width = 44.dp
    val height = 24.dp
    val thumbSize = 18.dp
    val thumbPadding = 3.dp
    internal const val flingVelocityDp = 285f
    internal const val dragDistanceDp = 1.2f
    internal const val toggleResponse = .4f
    internal const val toggleBounce = .3f
    internal const val dragResponse = .3f
    internal const val dragBounce = 0f
    internal const val attachResponse = .4f
    internal const val attachBounce = .2f

    fun colors(accent: Color, dark: Boolean) = CouiSwitchColors(
        checkedTrack = accent,
        uncheckedTrack = Color(if (dark) 0x40FFFFFF else 0x29000000),
        thumb = Color.White,
        disabledCheckedTrack = accent.copy(alpha = accent.alpha * .3f),
        disabledUncheckedTrack = Color(if (dark) 0x26FFFFFF else 0x14000000),
        disabledThumb = Color(if (dark) 0x29FFFFFF else 0x8AFFFFFF),
        focusOutline = Color(if (dark) 0x665C9DFF else 0x660080FF),
    )
}

/**
 * COUI 开关；值由宿主持有。点一下、按住拖都能切，拖到一半松手吸到近的一头，被打断或宿主不接受就滑回去。
 *
 * - [onCheckedChange] 为 null：只展示，点击和语义由外面整行负责。
 * - [loading]：要联网才生效的开关，等结果时传 true；滑块换成转圈，这段时间点不动。
 */
@Composable
fun CouiSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    dark: Boolean = CouiTheme.isDark,
    colors: CouiSwitchColors = CouiSwitchDefaults.colors(CouiTheme.colorSchemeFor(dark).accent, dark),
    art: CouiSwitchArt? = null,
) {
    val interactive = enabled && !loading
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thumbPx = with(density) { CouiSwitchDefaults.thumbSize.toPx() }
    val paddingPx = with(density) { CouiSwitchDefaults.thumbPadding.toPx() }
    val travel = with(density) { CouiSwitchDefaults.width.toPx() } - paddingPx * 2f - thumbPx
    val scope = rememberCoroutineScope()
    val state = remember(scope, travel, rtl) { CouiSwitchMotion(scope, checked, travel, density.density, rtl) }
    val haptics = rememberHaptics()
    val currentChecked by rememberUpdatedState(checked)
    val submit by rememberUpdatedState { target: Boolean ->
        if (onCheckedChange != null) {
            haptics.click()
            onCheckedChange(target)
        }
    }
    val source = remember { MutableInteractionSource() }
    var touchPressed by remember { mutableStateOf(false) }
    SideEffect {
        state.onCommit = { target -> if (target != currentChecked) submit(target) }
        state.update(checked, interactive)
        if (!interactive) touchPressed = false
    }
    DisposableEffect(state) { onDispose { state.dispose() } }
    LaunchedEffect(state.settled, checked) {
        withFrameNanos { }
        state.reconcile(currentChecked)
    }
    val wait = rememberSwitchLoading(loading)
    val thumb = remember { SwitchThumb() }

    val dragInput = if (onCheckedChange == null) Modifier else Modifier.pointerInput(interactive, state) {
        if (!interactive) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val accepted = state.begin(down.position.x)
            val tracker = VelocityTracker()
            // 按滑块夹在行程里的位置估速，手指甩出开关以外的那截不算数
            fun sample(time: Long, x: Float) = tracker.addPosition(time, Offset((x / size.width * travel).coerceIn(0f, travel), 0f))
            sample(down.uptimeMillis, down.position.x)
            var dragging = false
            var complete = false
            touchPressed = true
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.isCouiTouchCancelled()) break
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (accepted && !dragging) {
                        val moved = change.position - down.position
                        val slop = viewConfiguration.touchSlop
                        // 竖着划是在滚页面，不接管
                        if (kotlin.math.abs(moved.y) > slop && kotlin.math.abs(moved.y) > kotlin.math.abs(moved.x)) break
                        if (kotlin.math.abs(moved.x) > slop) dragging = true
                    }
                    if (dragging) {
                        change.consume()
                        if (change.pressed) {
                            sample(change.uptimeMillis, change.position.x)
                            state.drag(change.position.x)
                        }
                    }
                    if (!change.pressed) {
                        if (dragging) state.attach(tracker.calculateVelocity().x) else if (accepted) state.cancel()
                        complete = true
                        break
                    }
                    if (!dragging && awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }) break
                }
            } finally {
                touchPressed = false
                if (!complete && accepted) state.cancel()
            }
        }
    }
    val clickInput = if (onCheckedChange == null) Modifier else Modifier.toggleable(
        value = checked, interactionSource = source, indication = null, enabled = interactive, role = Role.Switch,
        onValueChange = { submit(it) },
    )
    Box(
        modifier.then(clickInput).then(dragInput)
            .semantics {
                if (loading) {
                    stateDescription = "正在设置"
                    liveRegion = LiveRegionMode.Polite
                }
            }
            .size(CouiSwitchDefaults.width, CouiSwitchDefaults.height)
            // 焦点圈在轨道外侧，要画在轨道自己的裁剪层之外
            .couiSwitchFocusOutline(source, enabled, colors.focusOutline, CouiCapsuleShape)
            .clip(CouiCapsuleShape)
            .drawBehind {
                // 和滑块在绘制阶段读同一帧，颜色不会比位置慢一拍
                drawRect(
                    if (enabled) Color(couiEvaluateArgb(state.fraction, colors.uncheckedTrack.toArgb(), colors.checkedTrack.toArgb()))
                    else if (checked) colors.disabledCheckedTrack else colors.disabledUncheckedTrack,
                )
            }
            .couiSwitchFeedback(dark, source, enabled, touchPressed),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // 右边那一头从右往左拉长：滑块始终不越过轨道内边
            val width = thumbPx * state.stretch
            val left = (paddingPx + state.translation).coerceAtMost(size.width - paddingPx - width).coerceAtLeast(paddingPx)
            val bounds = Rect(Offset(left, (size.height - thumbPx) / 2f), Size(width, thumbPx))
            if (wait.thumbScale > 0f) scale(wait.thumbScale, bounds.center) {
                thumb.draw(this, bounds, if (enabled) colors.thumb else colors.disabledThumb, shadow = enabled)
                art?.invoke(this, bounds, checked)
            }
            if (wait.alpha > 0f) drawSwitchLoading(bounds.center, thumbPx, wait, if (enabled) colors.thumb else colors.disabledThumb)
        }
    }
}

/** 等待圈：一段圆弧，和滑块同一个中心。 */
private fun DrawScope.drawSwitchLoading(center: Offset, size: Float, wait: CouiSwitchLoading, color: Color) {
    val stroke = 2.dp.toPx()
    val diameter = size - stroke * 2f
    withTransform({
        rotate(wait.rotation, center)
        scale(wait.scale, wait.scale, center)
    }) {
        drawArc(color, startAngle = -90f, sweepAngle = 270f, useCenter = false,
            topLeft = center - Offset(diameter / 2f, diameter / 2f), size = Size(diameter, diameter),
            alpha = wait.alpha, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** 滑块的平滑轮廓和投影；静止时复用同一条 Path。 */
private class SwitchThumb {
    private var size = Size.Zero
    private var path = Path()
    private val shadowPaint = Paint().apply { color = Color(0x19000000) }
    private var blurred = 0f

    fun draw(scope: DrawScope, bounds: Rect, color: Color, shadow: Boolean) {
        val outline = path(bounds.size, scope.layoutDirection, scope)
        scope.translate(bounds.left, bounds.top) {
            if (shadow) {
                val sigma = 1.5.dp.toPx()
                if (blurred != sigma) { shadowPaint.blur(sigma); blurred = sigma }
                translate(0f, 1.dp.toPx()) { drawIntoCanvas { it.drawPath(outline, shadowPaint) } }
            }
            drawPath(outline, color)
        }
    }

    private fun path(next: Size, direction: LayoutDirection, density: Density): Path {
        if (next != size) {
            size = next
            path = (CouiCapsuleShape.createOutline(next, direction, density) as Outline.Generic).path
        }
        return path
    }
}

/** 等待态的四个通道：滑块缩没、圈转出来。 */
private class CouiSwitchLoading(initial: Boolean) {
    val thumb = Animatable(if (initial) 0f else 1f)
    val glyphScale = Animatable(if (initial) 1f else .5f)
    val glyphAlpha = Animatable(if (initial) 1f else 0f)
    val spin = Animatable(0f)
    val thumbScale: Float get() = thumb.value
    val scale: Float get() = glyphScale.value
    val alpha: Float get() = glyphAlpha.value
    val rotation: Float get() = spin.value
}

private val SwitchLoadingEasing = CubicBezierEasing(.3f, 0f, .1f, 1f)

@Composable
private fun rememberSwitchLoading(loading: Boolean): CouiSwitchLoading {
    val state = remember { CouiSwitchLoading(loading) }
    LaunchedEffect(loading) {
        if (loading) {
            launch { state.thumb.animateTo(0f, tween(433, easing = SwitchLoadingEasing)) }
            launch { state.glyphScale.animateTo(1f, tween(550, easing = SwitchLoadingEasing)) }
            launch { state.glyphAlpha.animateTo(1f, tween(550, easing = SwitchLoadingEasing)) }
            state.spin.animateTo(360f, infiniteRepeatable(tween(800, easing = LinearEasing)))
        } else {
            state.thumb.snapTo(1f)
            state.glyphAlpha.animateTo(0f, tween(100, easing = SwitchLoadingEasing))
            state.glyphScale.snapTo(.5f)
            state.spin.snapTo(0f)
        }
    }
    return state
}
