// 移植自 COUI-Kit `progressbar/ProgressBar.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
//
// 和原厂不同的地方：
//   1. 没有播放锥光、轨道内的跟手光和两侧的时间文字，着色器也就用不上，各端画出来一样。
//   2. 按住时整条轨道一起变粗（原厂歌曲条的做法，1.5 倍），不只是底轨。
//   3. 多了 [onPreview]：拖动、滑行途中的位置随时交给宿主，时间文字跟着变。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

object CouiProgressBarDefaults {
    val minHeight: Dp = 24.dp
    val minWidth: Dp = 144.dp
    val thickness: Dp = 4.dp

    fun trackColor(dark: Boolean): Color = Color(if (dark) 0x33FFFFFF else 0x1F000000)

    /** 缓冲段和底轨同色，只是更实一点。 */
    fun bufferedColor(trackColor: Color): Color = trackColor.copy(alpha = (trackColor.alpha * 2.5f).coerceIn(0f, 1f))

    internal const val pressScale = 1.5f
    internal const val keyIncrement = .05f
    internal const val maximumVelocity = 8000f
}

/**
 * COUI 细轨进度条：点一下平滑滑过去，按住变粗、可以拖，甩一下带惯性；能看到缓冲到哪。
 *
 * - [progress]、[bufferedProgress] 由宿主持有，0..1；[onSeek] 在滑到位或松手停稳后交一次。
 * - [onPreview]：途中的位置，停下来或被打断时交 null。用它更新时间文字，不要拿来跳转。
 * - [label]、[valueText] 给读屏念，例如「播放进度」「12:03，共 45:00」。
 * - 键盘：←/→/↑/↓ 每次 5%，Home、End 到两头。
 */
@Composable
fun CouiProgressBar(
    progress: Float,
    onSeek: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    valueText: String? = null,
    bufferedProgress: Float? = null,
    onPreview: (Float?) -> Unit = {},
    enabled: Boolean = true,
    dark: Boolean = CouiTheme.isDark,
    thickness: Dp = CouiProgressBarDefaults.thickness,
    color: Color = CouiTheme.colorSchemeFor(dark).accent,
    trackColor: Color = CouiProgressBarDefaults.trackColor(dark),
    bufferedColor: Color = CouiProgressBarDefaults.bufferedColor(trackColor),
) {
    require(progress.isFinite() && bufferedProgress?.isFinite() != false) { "进度必须为有限值" }
    val value = progress.coerceIn(0f, 1f)
    val latest by rememberUpdatedState(value)
    val seekTo by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val motion = remember(scope) { CouiSeekMotion(scope) { preview(it) } }
    // 拖过头时整条轻轻跟着手指偏一点
    val touch = remember(scope, density) { CouiTouchMotion(scope, density, deformationEnabled = false) }
    DisposableEffect(motion) { onDispose { motion.dispose() } }
    DisposableEffect(touch) { onDispose { touch.dispose() } }
    SideEffect { if (!enabled) motion.cancel() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val trackPath = remember { Path() }

    fun jump(to: Float) {
        motion.cancel()
        seekTo(to.coerceIn(0f, 1f))
    }

    Box(
        modifier
            .defaultMinSize(CouiProgressBarDefaults.minWidth, CouiProgressBarDefaults.minHeight)
            .progressSemantics(value)
            .semantics {
                contentDescription = label
                if (valueText != null) stateDescription = valueText
                if (!enabled) disabled()
                setProgress { next ->
                    if (!enabled || !next.isFinite()) false else { jump(next); true }
                }
            }
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = CouiProgressBarDefaults.keyIncrement
                val current = motion.position ?: latest
                jump(when (event.key) {
                    Key.DirectionLeft -> current + if (rtl) step else -step
                    Key.DirectionRight -> current + if (rtl) -step else step
                    Key.DirectionUp -> current + step
                    Key.DirectionDown -> current - step
                    Key.MoveHome -> 0f
                    Key.MoveEnd -> 1f
                    else -> return@onKeyEvent false
                })
                true
            }
            .focusable(enabled, source)
            .onGloballyPositioned { touch.coordinates = it }
            .pointerInput(rtl, enabled, motion, touch) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val width = size.width.toFloat()
                    if (width <= 0f) return@awaitEachGesture
                    fun fraction(x: Float) = (x / width).let { if (rtl) 1f - it else it }.coerceIn(0f, 1f)
                    fun window(at: Offset) = touch.coordinates?.takeIf { it.isAttached }?.localToWindow(at) ?: at
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    val downWindow = window(down.position)
                    if (motion.still) touch.reset() else touch.begin(downWindow, size)
                    motion.expand()
                    var completed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.isCouiTouchCancelled() || change.isConsumed) break
                            if (change.pressed && event.type != PointerEventType.Move) continue
                            val at = change.position
                            if (!change.pressed) {
                                change.consume()
                                val target = quantizeSeek(fraction(at.x))
                                if (motion.isDragging) {
                                    val limit = CouiProgressBarDefaults.maximumVelocity
                                    val speed = tracker.calculateVelocity().x.coerceIn(-limit, limit)
                                    motion.endDrag(target, width, if (rtl) -speed else speed) { seekTo(it) }
                                } else if (at.y in 0f..size.height.toFloat()) {
                                    motion.tap(latest, target, width) { seekTo(it) }
                                }
                                completed = true
                                break
                            }
                            tracker.addPosition(change.uptimeMillis, at)
                            if (!motion.still) touch.move(Offset(window(at).x, downWindow.y))
                            if (!motion.isDragging) {
                                val moved = at - down.position
                                if (maxOf(abs(moved.x), abs(moved.y)) <= viewConfiguration.touchSlop) {
                                    if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }) break
                                    continue
                                }
                                // 竖着划是在滚页面或调音量，不接管
                                if (abs(moved.x) <= abs(moved.y)) break
                                motion.beginDrag(motion.position ?: latest, fraction(at.x))
                            } else motion.dragTo(fraction(at.x))
                            change.consume()
                        }
                    } finally {
                        if (!completed && motion.isDragging) motion.cancel()
                        motion.release()
                        touch.release(Offset.Zero)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = touch.translationX.value }) {
            val scale = 1f + (CouiProgressBarDefaults.pressScale - 1f) * motion.expansion
            val height = minOf(size.height, thickness.toPx() * scale)
            val track = Rect(Offset(0f, (size.height - height) / 2f), Size(size.width, height))
            val radius = CornerRadius(height / 2f)
            val alpha = if (enabled) 1f else .5f
            if (focused) {
                val around = 4.dp.toPx()
                drawRoundRect(color, Offset(-around, track.top - around), Size(size.width + 2 * around, height + 2 * around),
                    CornerRadius(height / 2f + around), alpha = .2f)
            }
            drawRoundRect(trackColor, track.topLeft, track.size, radius, alpha = alpha)
            trackPath.rewind()
            trackPath.addRoundRect(RoundRect(track, radius))
            val head = size.width * (motion.position ?: value)
            val buffered = size.width * (bufferedProgress ?: 0f).coerceIn(0f, 1f)
            scale(if (rtl) -1f else 1f, 1f) {
                clipPath(trackPath) {
                    // 已播那段可能是半透明的，越过缓冲位置时下面仍要有缓冲色
                    if (buffered > 0f) drawRoundRect(bufferedColor, track.topLeft, Size(buffered, height), radius, alpha = alpha)
                    if (head > 0f) drawRoundRect(color, track.topLeft, Size(head, height), radius, alpha = alpha)
                }
            }
        }
    }
}
