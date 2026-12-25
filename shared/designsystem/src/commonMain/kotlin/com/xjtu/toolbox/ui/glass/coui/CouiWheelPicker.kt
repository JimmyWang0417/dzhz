// 移植自 COUI-Kit `picker/WheelPicker.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
//
// 和原厂不同的地方：
//   1. 文字用 Compose 排版（原厂直接用安卓的 Paint），字号跟着系统字号放大，最多 1.3 倍，再大三行就叠在一起。
//   2. 上下总是渐隐；选择线、扩散间距、固定视觉宽度没有用到，没有搬。
//   3. 多了鼠标滚轮：一格走一步。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.input.wheelNotches
import com.xjtu.toolbox.ui.rememberHaptics
import com.xjtu.toolbox.ui.theme.AppFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 滚轮普通项和选中项配色。 */
@Immutable
data class CouiWheelColors(val normal: Color, val focus: Color)

object CouiWheelDefaults {
    val height = 135.dp
    internal const val maxFontScale = 1.3f
    internal const val repeatMillis = 300L

    /** 选中带的半高；带内用大字、带外用小字，字从一头滚到另一头时在这条线上换。 */
    internal val halfBand = 24.dp

    fun colors(onSurface: Color, dark: Boolean) =
        CouiWheelColors(onSurface.copy(alpha = if (dark) .30f else .26f), onSurface)
}

/**
 * COUI 数值滚轮：能甩，停在整格，每过一格轻震一下。上下两格点一下走一步，按住连着走；
 * 键盘 ↑ / ↓、鼠标滚轮也能调。值由宿主持有，每跨过一格回调一次。
 *
 * [label] 给读屏念这是什么；[formatter] 决定显示的字（补零、单位、任意文字）。
 */
@Composable
fun CouiWheelPicker(
    value: Int,
    onValueChange: (Int) -> Unit,
    valueRange: IntRange,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    wrap: Boolean = true,
    textSize: Dp = 16.dp,
    focusTextSize: Dp = 20.dp,
    formatter: (Int) -> String = Int::toString,
    dark: Boolean = CouiTheme.isDark,
    colors: CouiWheelColors = CouiWheelDefaults.colors(CouiTheme.colorSchemeFor(dark).onSurface, dark),
) {
    require(!valueRange.isEmpty() && value in valueRange) { "当前值必须在范围内" }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val callback by rememberUpdatedState(onValueChange)
    val scaled = density.fontScale.coerceIn(1f, CouiWheelDefaults.maxFontScale)
    val normalPx = with(density) { (textSize * scaled).toPx() }
    val defaultHeight = with(density) { CouiWheelDefaults.height.roundToPx() }
    var measuredHeight by remember(density) { mutableIntStateOf(defaultHeight) }
    // 三行铺满实际高度，触摸、动画、绘制用同一个行距
    fun pitch(height: Int) = maxOf(normalPx, height / 3f).roundToInt().toFloat()
    val motion = remember(scope, valueRange, wrap, density) {
        CouiWheelMotion(scope, density.density, value, valueRange, wrap, pitch(measuredHeight))
    }
    SideEffect {
        motion.onChange = { next -> callback(next); haptics.tick() }
        motion.sync(value)
        if (!enabled) motion.reset(value)
    }
    LaunchedEffect(value, motion.value, motion.busy) { withFrameNanos { }; motion.reconcile(value) }
    DisposableEffect(motion) { onDispose { motion.stop() } }

    val measurer = rememberTextMeasurer(cacheSize = 32)
    val normalStyle = remember(density, normalPx) {
        TextStyle(fontSize = with(density) { normalPx.toSp() }, fontWeight = FontWeight.Medium, fontFamily = AppFontFamily)
    }
    val focusStyle = remember(normalStyle, focusTextSize) {
        normalStyle.copy(fontSize = with(density) { (focusTextSize * scaled).toPx().toSp() })
    }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val steps = (valueRange.last.toLong() - valueRange.first - 1L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    Canvas(
        modifier.height(CouiWheelDefaults.height)
            .onSizeChanged {
                if (motion.step != pitch(it.height)) motion.resize(pitch(it.height))
                measuredHeight = it.height
            }
            .progressSemantics(motion.value.toFloat(), valueRange.first.toFloat()..valueRange.last.toFloat(), steps)
            .semantics {
                contentDescription = label
                stateDescription = formatter(motion.value)
                if (!enabled) disabled()
                setProgress { next ->
                    if (!enabled || !next.isFinite()) false
                    else {
                        motion.stop()
                        callback(next.roundToInt().coerceIn(valueRange))
                        true
                    }
                }
            }
            .onKeyEvent { event ->
                val direction = when (event.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> 0 }
                enabled && direction != 0 && event.type == KeyEventType.KeyDown && motion.nudge(direction)
            }
            .focusable(enabled, source)
            .pointerInput(motion, enabled) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.first()
                        if (change.isConsumed || change.scrollDelta.y == 0f) continue
                        if (abs(wheelNotches(change.scrollDelta.y)) >= .5f) motion.nudge(if (change.scrollDelta.y > 0f) 1 else -1)
                        // 到头了也接着：滚轮停在这上面时整页跟着滚走会很突然
                        change.consume()
                    }
                }
            }
            .pointerInput(motion, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    motion.begin()
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var dragging = false
                    var finished = false
                    var longPressed = false
                    val direction = if (down.position.y < size.height / 3f) -1 else if (down.position.y > size.height * 2 / 3f) 1 else 0
                    val repeat = scope.launch {
                        if (direction == 0) return@launch
                        delay(viewConfiguration.longPressTimeoutMillis)
                        longPressed = true
                        while (true) { motion.tap(direction); delay(CouiWheelDefaults.repeatMillis) }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.isCouiTouchCancelled() || (pointer.isConsumed && pointer.pressed)) break
                            tracker.addPosition(pointer.uptimeMillis, pointer.position)
                            if (!dragging && abs(pointer.position.y - down.position.y) > viewConfiguration.touchSlop) {
                                dragging = true
                                repeat.cancel()
                                motion.begin()
                            } else if (dragging && pointer.pressed) motion.drag(pointer.position.y - pointer.previousPosition.y)
                            pointer.consume()
                            if (!pointer.pressed) {
                                repeat.cancel()
                                if (dragging) motion.end(tracker.calculateVelocity().y, cancelled = false)
                                else {
                                    if (!longPressed && direction != 0) motion.tap(direction)
                                    motion.releaseTap()
                                }
                                finished = true
                                break
                            }
                        }
                    } finally {
                        repeat.cancel()
                        if (!finished) motion.end(0f, cancelled = true)
                    }
                }
            }
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (size.height <= 0f) return@drawWithContent
                val edge = ((size.height - normalPx) / 2f * .9f / size.height).coerceIn(0f, .5f)
                drawRect(Brush.verticalGradient(0f to Color.Transparent, edge to Color.White,
                    1f - edge to Color.White, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
    ) {
        val center = size.height / 2f
        val band = CouiWheelDefaults.halfBand.toPx()
        if (focused) drawRoundRect(colors.focus, Offset(0f, center - band), Size(size.width, band * 2f), CornerRadius(8.dp.toPx()), alpha = .08f)
        val alpha = if (enabled) 1f else .5f
        val limits = Constraints(maxWidth = size.width.toInt().coerceAtLeast(0))
        for (relative in -2..2) {
            val text = formatter(motion.display(relative) ?: continue)
            val normal = measurer.measure(text, normalStyle, TextOverflow.Ellipsis, maxLines = 1, constraints = limits)
            val large = measurer.measure(text, focusStyle, TextOverflow.Ellipsis, maxLines = 1, constraints = limits)
            // 大小两种字对齐同一条基线，滚进选中带时不会跳
            val baseline = center + motion.offset + relative * motion.step - normal.size.height / 2f + normal.firstBaseline
            clipRect(0f, center - band, size.width, center + band, ClipOp.Difference) {
                drawText(normal, colors.normal, Offset((size.width - normal.size.width) / 2f, baseline - normal.firstBaseline), alpha)
            }
            clipRect(0f, center - band, size.width, center + band) {
                drawText(large, colors.focus, Offset((size.width - large.size.width) / 2f, baseline - large.firstBaseline), alpha)
            }
        }
    }
}
