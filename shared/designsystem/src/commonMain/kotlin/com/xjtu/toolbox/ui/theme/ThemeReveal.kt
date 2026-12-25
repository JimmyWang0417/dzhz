// 改写自 Mochi `effect/content/MochiThemeReveal.kt`（c3a44e2，Apache-2.0，Copyright 2026 mochi-compose contributors，
// 见 THIRD_PARTY_NOTICES.md）。保留了铺开的节奏、洞口形状和着色器。
//
// 改动：
//   1. 入口是全局的 [ThemeReveal.change]，设置页、小岱、任何地方改主题都能用，不用一路传状态。
//   2. 旧画面统一放在一个图层里：安卓是 PixelCopy 拍的图，其他端是录下来的那一帧（玻璃着色器要显卡算，
//      转成位图会丢，录下来重放不会）。洞由图层上的着色器挖。
//   3. 着色器跑不动时（安卓 12 及以下、软件渲染、开了简化光效）旧画面直接淡出。
//   4. 等画面的每一步都有时限，窗口不在前台、帧停了也一定会换上新主题。
package com.xjtu.toolbox.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.SharedRuntimeShaders
import com.kyant.backdrop.internal.RuntimeShaderEffect
import com.xjtu.toolbox.platform.LocalWindowCornerRadiusPx
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.effect.lightEffectsSupported
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 换主题、切深浅色时的转场：先留住旧画面，新样子从手指点的地方铺满全屏。 */
object ThemeReveal {
    private val hosts = mutableListOf<ThemeRevealState>()

    internal fun attach(state: ThemeRevealState) { hosts += state }
    internal fun detach(state: ThemeRevealState) { hosts -= state }

    /**
     * 执行 [change]，画面从旧样子过渡到新样子。没有窗口在前台、系统关了动画时直接执行。
     *
     * [fromTouch]：从最近一次按下的地方铺开；为 false（小岱替用户改）时从屏幕中间铺开。
     * [animate] 为 false 直接换，例如「浅色」改「跟随系统」而系统正是浅色，看不出变化就不演。
     */
    fun change(fromTouch: Boolean = true, animate: Boolean = true, change: () -> Unit) {
        val host = if (animate) hosts.toList().let { all -> all.lastOrNull { it.focused } ?: all.lastOrNull() } else null
        if (host == null) change() else host.start(fromTouch, change)
    }
}

@Stable
internal class ThemeRevealState(private val scope: CoroutineScope, private val layers: List<GraphicsLayer>) {
    var focused = true
    var shaped = false
    var bounds = Rect.Zero
    var lastPress: Offset? = null

    /** 拍一张屏幕；为 null 表示这一端靠录自己的画面。 */
    var capture: (suspend (Rect) -> ImageBitmap?)? = null

    /** 旧画面；非 null 时盖在新画面上。 */
    var frozen by mutableStateOf<GraphicsLayer?>(null)
        private set

    /** 要录进去的图层：下一帧画的时候录，录完清掉。 */
    private var recording by mutableStateOf<GraphicsLayer?>(null)
    var origin = Offset.Zero
        private set
    var fromScale = StartScale
        private set

    /** 这一次是整屏淡过去，不挖洞。 */
    var fading = false
        private set
    val progress = Animatable(1f)

    // 连点时后一次接手：前一次还没做的改动交给它一起做
    private var generation = 0
    private val pending = mutableListOf<() -> Unit>()
    private var running: Job? = null

    fun start(fromTouch: Boolean, change: () -> Unit) {
        if (bounds.width < 1f || bounds.height < 1f || scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
            change()
            return
        }
        scope.launch {
            val mine = ++generation
            pending += change
            val from = lastPress?.takeIf { fromTouch } ?: bounds.size.center
            // 上一次还在铺：先让它接着走，等录下「一半旧一半新」的样子再无缝接上
            val chained = frozen != null
            try {
                val next = layers.first { it !== frozen }
                if (!freeze(next) || mine != generation) return@launch
                running?.cancel()
                running = coroutineContext[Job]
                fading = !shaped
                origin = from
                fromScale = if (chained) ChainScale else StartScale
                progress.snapTo(0f)
                frozen = next
                // 盖上旧画面、换主题、开始计时分在不同的帧：换主题那一帧很重，不能让它吃掉动画的开头
                awaitFrames(1)
                flush()
                awaitFrames(2)
                val millis = if (fading) FadeMillis else if (chained) ChainMillis else RevealMillis
                progress.animateTo(1f, tween(millis, easing = if (fading) FadeEasing else RevealEasing))
            } finally {
                if (mine == generation) finish()
            }
        }
    }

    /** 窗口大小变了，旧画面对不上，马上收掉。 */
    fun abort() {
        if (frozen == null && pending.isEmpty()) return
        generation++
        running?.cancel()
        finish()
    }

    private fun finish() {
        running = null
        flush()
        frozen = null
        recording = null
    }

    private fun flush() {
        val changes = pending.toList()
        pending.clear()
        changes.forEach { it() }
    }

    private suspend fun freeze(into: GraphicsLayer): Boolean {
        val shoot = capture
        if (shoot != null) {
            shot = withTimeoutOrNull(CaptureTimeout) { shoot(bounds) } ?: return false
        }
        recording = into
        // 录在画的那一步里做，帧回调在画之前：等到第二帧才算录好
        awaitFrames(2)
        return recording == null
    }

    private var shot: ImageBitmap? = null

    private suspend fun awaitFrames(count: Int) {
        withTimeoutOrNull(FrameTimeout) { repeat(count) { withFrameNanos { } } }
    }

    fun ContentDrawScope.drawReveal(cornerPx: Float) {
        recording?.let { layer ->
            val picture = shot
            layer.renderEffect = null
            layer.alpha = 1f
            if (picture != null) layer.record { drawImage(picture) } else recordFrozen(layer) { this@drawReveal.drawFrame(cornerPx) }
            shot = null
            recording = null
        }
        drawFrame(cornerPx)
    }

    private fun ContentDrawScope.drawFrame(cornerPx: Float) {
        val old = frozen
        if (old == null || old === recording) {
            drawContent()
            return
        }
        val p = progress.value
        if (fading) {
            drawContent()
            old.renderEffect = null
            old.alpha = 1f - p
            drawLayer(old)
            return
        }
        val s = fromScale + (1f - fromScale) * p
        scale(s, s) { this@drawFrame.drawContent() }
        val hole = revealHole(size, origin, p, cornerPx)
        // 边缘的羽化和微光随进度收掉，最后正好是屏幕的轮廓
        val feather = 20.dp.toPx() * (1f - p)
        old.alpha = 1f
        old.renderEffect = RuntimeShaderEffect(
            SharedRuntimeShaders.obtainRuntimeShader("ThemeReveal", RevealShader).apply { set(hole, feather, 0.16f * (1f - p)) },
            "uShot",
        )
        drawLayer(old)
    }

    private fun RuntimeShader.set(hole: RevealHole, feather: Float, glow: Float) {
        setFloatUniform("uRect", hole.rect.left, hole.rect.top, hole.rect.right, hole.rect.bottom)
        setFloatUniform("uCorners", hole.topLeft, hole.topRight, hole.bottomRight, hole.bottomLeft)
        setFloatUniform("uFeatherGlow", feather, if (feather > 1f) glow else 0f)
    }

    private companion object {
        const val StartScale = 0.97f
        const val ChainScale = 0.99f
        const val RevealMillis = 640
        const val ChainMillis = 500
        const val FadeMillis = 500
        const val CaptureTimeout = 400L
        const val FrameTimeout = 250L

        // 起步快、收尾很长：先冲出去，最后贴着屏幕轮廓慢慢收
        val RevealEasing = CubicBezierEasing(0.3f, 0f, 0.12f, 1f)
        val FadeEasing = CubicBezierEasing(0.33f, 0f, 0.2f, 1f)
    }
}

/** 新画面露出来的那块：四角圆角矩形，像素。 */
internal data class RevealHole(
    val rect: Rect, val topLeft: Float, val topRight: Float, val bottomRight: Float, val bottomLeft: Float,
)

/** [progress] 时洞有多大：从 [origin] 长起的圆，碰到屏幕边就贴边，快够到屏幕角时收成屏幕的圆角 [cornerPx]。 */
internal fun revealHole(size: Size, origin: Offset, progress: Float, cornerPx: Float): RevealHole {
    val topLeft = hypot(origin.x, origin.y)
    val topRight = hypot(size.width - origin.x, origin.y)
    val bottomRight = hypot(size.width - origin.x, size.height - origin.y)
    val bottomLeft = hypot(origin.x, size.height - origin.y)
    val r = max(max(topLeft, topRight), max(bottomRight, bottomLeft)) * progress
    val rect = Rect(max(0f, origin.x - r), max(0f, origin.y - r), min(size.width, origin.x + r), min(size.height, origin.y + r))
    val half = min(rect.width, rect.height) / 2f
    fun corner(distance: Float): Float {
        val t = ((r - distance * 0.55f) / (distance * 0.45f + 1f)).coerceIn(0f, 1f)
        return (r + (cornerPx - r) * t * t * (3f - 2f * t)).coerceIn(0f, half.coerceAtLeast(0f))
    }
    return RevealHole(rect, corner(topLeft), corner(topRight), corner(bottomRight), corner(bottomLeft))
}

/** 包在整个窗口外面（主题里面、覆盖层外面）；[ThemeReveal.change] 靠它拿到旧画面。 */
@Composable
fun ThemeRevealHost(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val first = rememberGraphicsLayer()
    val second = rememberGraphicsLayer()
    val state = remember(scope, first, second) { ThemeRevealState(scope, listOf(first, second)) }
    val capture = rememberScreenCapture()
    val window = LocalWindowInfo.current
    val shaped = lightEffectsSupported && !LocalReducedEffects.current
    val corner = LocalWindowCornerRadiusPx.current
    SideEffect {
        state.capture = capture
        state.focused = window.isWindowFocused
        state.shaped = shaped
    }
    DisposableEffect(state) {
        ThemeReveal.attach(state)
        onDispose {
            ThemeReveal.detach(state)
            state.abort()
        }
    }
    Box(
        modifier
            .onGloballyPositioned {
                val next = it.boundsInWindow()
                if (state.frozen != null && next.size.round() != state.bounds.size.round()) state.abort()
                state.bounds = next
            }
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) event.changes.firstOrNull()?.let { state.lastPress = it.position }
                    }
                }
            }
            .drawWithContent { with(state) { drawReveal(corner) } },
        propagateMinConstraints = true,
    ) { content() }
}

private fun Size.round() = Offset(width, height).round()

/** 拍下窗口里 [Rect] 这一块此刻的画面。返回 null 的端录自己的画面。 */
@Composable
internal expect fun rememberScreenCapture(): (suspend (Rect) -> ImageBitmap?)?

/** 把 [block] 画的东西录进 [layer] 并定住：里面嵌套的图层以后重画，录下来的也不跟着变。 */
internal expect fun DrawScope.recordFrozen(layer: GraphicsLayer, block: DrawScope.() -> Unit)

/** 采旧画面，按四角圆角矩形的距离场挖洞，沿洞口叠一圈微光。 */
internal const val RevealShader = """
uniform shader uShot;
uniform float4 uRect;
uniform float4 uCorners;
uniform float2 uFeatherGlow;

half4 main(float2 fragCoord) {
    float2 center = 0.5 * (uRect.xy + uRect.zw);
    float2 halfSize = 0.5 * (uRect.zw - uRect.xy);
    float2 rel = fragCoord - center;
    float r = rel.x > 0.0
        ? (rel.y > 0.0 ? uCorners.z : uCorners.y)
        : (rel.y > 0.0 ? uCorners.w : uCorners.x);
    float2 q = abs(rel) - halfSize + r;
    float d = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;

    float feather = uFeatherGlow.x;
    float halfBand = max(feather * 1.15, 0.5);
    float shotMask = smoothstep(-halfBand, halfBand, d);

    float glowPeak = uFeatherGlow.y;
    float glowA = 0.0;
    if (glowPeak > 0.005 && feather > 1.0) {
        float t = clamp(1.0 - abs(d) / (feather * 1.35), 0.0, 1.0);
        glowA = glowPeak * 0.65 * t * t * (3.0 - 2.0 * t);
    }
    half4 base = uShot.eval(fragCoord) * half(shotMask);
    half ga = half(glowA);
    return half4(ga) + base * (half(1.0) - ga);
}
"""
