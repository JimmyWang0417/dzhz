// 改写自 Mochi `effect/content/MochiStreamingText.kt`、`MochiFlyInText.kt`（c3a44e2，Apache-2.0，
// Copyright 2026 mochi-compose contributors，见 THIRD_PARTY_NOTICES.md）。出字节奏、弹簧、飞入的远近和下沉、
// 透明度与模糊跟速度走、退场和左侧渐隐都照原版参数。
//
// 改动：
//   1. 原版把每个字画成小图再贴网格，做出软纸卷曲；这里每个字用一层图层，卷曲换成朝人翘起的倾斜，不用各端各写一份贴图。
//   2. 时间按每帧的时长累加，不读系统时钟，切到后台再回来不会一下子全跳出来。
package com.xjtu.toolbox.ui.effect

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 一行字按稳定的节奏一个个飞进来，哪怕是一下子收到一大段；放不下时留着最新的，左边淡出。
 *
 * 传目前收到的**全部**文字，不是新增的部分；中间改了从改动处重来，旧的往上退开。只显示一行，长文用 [blurReveal]。
 * 读屏直接念全文。[animateFirst] 为 false 时，第一次显示时已有的字直接在那里。[onSettled]：目前这些字都落定了。
 */
@Composable
fun StreamingText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = MiuixTheme.textStyles.main,
    animateFirst: Boolean = true,
    onSettled: () -> Unit = {},
) {
    val line = remember(text) { singleLine(text) }
    val groups = remember(line) { graphemes(line) }
    val state = remember { StreamLine(if (animateFirst) emptyList() else groups) }
    val ink = color.takeOrElse { style.color.takeOrElse { MiuixTheme.colorScheme.onSurface } }
    val blur = lightEffectsSupported && !LocalReducedEffects.current
    // 就在组合里改：等到组合之后，这一帧会拿新字配旧排版，闪一下空白
    state.update(groups)
    val settled by rememberUpdatedState(onSettled)
    LaunchedEffect(state) {
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        while (true) {
            snapshotFlow { state.busy }.first { it }
            if (still) state.finish()
            var last = 0L
            while (state.busy) withFrameNanos { now ->
                state.advance(if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.05f))
                last = now
            }
            settled()
        }
    }
    val measurer = rememberTextMeasurer()
    val shown = state.text
    val layout = remember(shown, style, ink) { measurer.measure(shown, style.copy(color = ink), maxLines = 1, softWrap = false) }
    val context = LocalGraphicsContext.current
    val pool = remember(context) { LayerPool(context) }
    DisposableEffect(pool) { onDispose { pool.release() } }
    Spacer(
        modifier
            .clearAndSetSemantics { this.text = AnnotatedString(text) }
            .layout { measurable, constraints ->
                val width = layout.size.width.coerceIn(constraints.minWidth, constraints.maxWidth)
                val height = layout.size.height.coerceIn(constraints.minHeight, constraints.maxHeight)
                state.measured(layout, (layout.size.width - width).coerceAtLeast(0).toFloat())
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(width, height) { placeable.place(0, 0) }
            }
            .drawBehind { with(state) { drawLine(layout, ink, blur, pool) } },
    )
}

/** 一个飞着或已落定的字；[start] 是起飞的时刻（秒）。 */
private class FlyGlyph(val text: String, val start: Float) {
    fun settled(clock: Float) = clock - start >= SettleSeconds
}

/** 被换掉的一段：在原处往上、往远处退开。 */
private class FlyGhost(val layout: TextLayoutResult, val box: Rect, val left: Float, val start: Float)

internal class StreamLine(initial: List<String>) {
    private val glyphs = ArrayList<FlyGlyph>().apply { initial.forEach { add(FlyGlyph(it, -100f)) } }
    private var ghosts = emptyList<FlyGhost>()
    private var target = initial
    private var clock by mutableFloatStateOf(0f)
    private var nextRelease = 0f
    private var revision by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
        private set

    /** 已经放出来的字。 */
    val text: String get() { revision; return glyphs.joinToString("") { it.text } }

    private var layout: TextLayoutResult? = null
    private var overflow = 0f
    private var scroll = 0f
    private var scrollSpeed = 0f

    fun measured(next: TextLayoutResult, overflow: Float) {
        layout = next
        // 本来就放得下、第一次就放不下时不演滚动
        if (!busy) scroll = overflow
        this.overflow = overflow
    }

    fun update(next: List<String>) {
        if (next === target) return
        target = next
        var keep = 0
        while (keep < glyphs.size && keep < next.size && glyphs[keep].text == next[keep]) keep++
        if (keep < glyphs.size) {
            val old = layout
            val from = glyphs.take(keep).sumOf { it.text.length }
            if (old != null && from < old.layoutInput.text.length) {
                val left = old.getBoundingBox(from).left.coerceAtLeast(scroll)
                val right = old.size.width.toFloat()
                if (right - left > 0.5f) ghosts = ghosts + FlyGhost(old, Rect(left, 0f, right, old.size.height.toFloat()), left - scroll, clock)
            }
            while (glyphs.size > keep) glyphs.removeAt(glyphs.lastIndex)
            revision++
        }
        refresh()
    }

    fun advance(seconds: Float) {
        clock += seconds
        // 按计划的时刻放，不足一帧的余量留给下一个；等新字的空档不攒
        if (glyphs.size < target.size && nextRelease < clock - 2 * ReleaseSeconds) nextRelease = clock
        while (glyphs.size < target.size && nextRelease <= clock) {
            // 攒多了就放快一点，长的一句也在 [MaxRunSeconds] 左右写完
            nextRelease += minOf(ReleaseSeconds, MaxRunSeconds / (target.size - glyphs.size))
            glyphs += FlyGlyph(target[glyphs.size], clock)
            revision++
        }
        ghosts = ghosts.filter { clock - it.start < GhostSeconds }
        // 放不下时往左让：不回弹的弹簧，新字落定前就要让出来
        val pull = ScrollStiffness * (overflow - scroll) - 2f * ScrollDamping * sqrt(ScrollStiffness) * scrollSpeed
        scrollSpeed += pull * seconds
        scroll += scrollSpeed * seconds
        if (abs(overflow - scroll) < 0.5f && abs(scrollSpeed) < 5f) { scroll = overflow; scrollSpeed = 0f }
        refresh()
    }

    fun finish() {
        glyphs.clear()
        target.forEach { glyphs += FlyGlyph(it, clock - 100f) }
        ghosts = emptyList()
        scroll = overflow
        revision++
        refresh()
    }

    private fun refresh() {
        busy = glyphs.size < target.size || ghosts.isNotEmpty() || scroll != overflow || glyphs.lastOrNull()?.settled(clock) == false
    }

    internal fun DrawScope.drawLine(layout: TextLayoutResult, color: Color, blur: Boolean, pool: LayerPool) {
        val now = clock
        revision
        // 排版还是上一批字的，等这一帧重新量完
        if (layout.layoutInput.text.length != glyphs.sumOf { it.text.length }) return
        pool.begin()
        val height = layout.size.height.toFloat()
        val fade = EdgeFade.toPx()
        val fadeAmount = smooth(scroll / fade)
        val reach = height * DrawReach
        val body = {
            var offset = 0
            var cut = Float.MAX_VALUE
            for (index in glyphs.indices) {
                val glyph = glyphs[index]
                if (!glyph.settled(now)) {
                    val box = layout.boxOf(offset, glyph.text.length)
                    if (cut == Float.MAX_VALUE) cut = box.left - scroll
                    drawFlying(layout, box, color, now - glyph.start, blur, pool)
                }
                offset += glyph.text.length
            }
            if (cut > 0f) clipRect(-reach, -reach, minOf(cut, size.width + reach), size.height + reach) {
                translate(-scroll, 0f) { drawText(layout, color) }
            }
            ghosts.forEach { drawGhost(it, now - it.start, blur, pool) }
        }
        if (fadeAmount <= 0.002f) body() else drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(-reach, -reach, size.width + reach, size.height + reach), Paint())
            body()
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), 0f, fade),
                Offset(-reach, -reach), Size(reach + fade, size.height + reach * 2), alpha = fadeAmount, blendMode = BlendMode.DstOut,
            )
            canvas.restore()
        }
        pool.end()
    }

    private fun DrawScope.drawFlying(
        layout: TextLayoutResult, box: Rect, color: Color, seconds: Float, blur: Boolean, pool: LayerPool,
    ) {
        val height = layout.size.height.toFloat()
        val q = 1f - springStep(seconds, FlyOmega, FlyDamping)
        val motion = smooth(springSpeed(seconds, FlyOmega, FlyDamping) / BlurVelocity)
        val alpha = (1f - smooth((abs(q) - FadeStart) / (FadeEnd - FadeStart))) * (1f - MotionFade * motion)
        if (alpha <= 0.002f || box.width < 0.5f) return
        val near = 1f / (1f + FlyNear * q).coerceAtLeast(0.25f)
        val over = q.coerceAtMost(0f)
        val middle = box.center.x - scroll
        // 透视中心在可见区右边：近处放大的字往左铺开，不冲出右边
        val x = size.width + (middle - size.width) * near
        val y = height / 2f + FlyDrop * height * q * near
        val layer = pool.glyph(this, layout, box, color, if (blur) FlyBlur.toPx() * motion.coerceAtMost(MaximumBlur) else 0f)
        layer.alpha = alpha
        layer.translationX = x - middle - scroll
        layer.translationY = y - height / 2f + FlySquash * over * -height / 2f
        layer.scaleX = near * (1f - FlySquash * 0.5f * over)
        layer.scaleY = near * (1f + FlySquash * over)
        layer.rotationX = -FlyTilt * q.coerceAtLeast(0f)
        drawLayer(layer)
    }

    private fun DrawScope.drawGhost(ghost: FlyGhost, seconds: Float, blur: Boolean, pool: LayerPool) {
        val v = springStep(seconds, ExitOmega, ExitDamping)
        val alpha = 1f - smooth((v - FadeStart) / (FadeEnd - FadeStart))
        if (alpha <= 0.002f) return
        val motion = smooth(springSpeed(seconds, ExitOmega, ExitDamping) / BlurVelocity)
        val color = ghost.layout.layoutInput.style.color
        val layer = pool.glyph(this, ghost.layout, ghost.box, color, if (blur) FlyBlur.toPx() * motion.coerceAtMost(MaximumBlur) else 0f)
        layer.alpha = alpha
        layer.translationX = ghost.left - ghost.box.left
        layer.translationY = -ExitRise * ghost.box.height * v
        layer.scaleX = 1f / (1f + ExitFar * v)
        layer.scaleY = layer.scaleX
        layer.rotationX = 0f
        drawLayer(layer)
    }
}

/** 一组字（可能由几个字形拼成）占的整块。 */
private fun TextLayoutResult.boxOf(offset: Int, length: Int): Rect {
    var box = getBoundingBox(offset)
    for (i in offset + 1 until offset + length) {
        val next = getBoundingBox(i)
        if (next.width > 0f) box = Rect(minOf(box.left, next.left), box.top, maxOf(box.right, next.right), box.bottom)
    }
    return box
}

/** 飞着的字各用一层，落定就还回来；同时在飞的只有十几个。 */
internal class LayerPool(private val context: GraphicsContext) {
    private val layers = ArrayList<GraphicsLayer>()
    private var used = 0

    fun begin() { used = 0 }

    fun end() {
        while (layers.size > used) context.releaseGraphicsLayer(layers.removeAt(layers.lastIndex))
    }

    fun release() {
        used = 0
        end()
    }

    /** 录好 [box] 这一块字的图层，还没有加变换；[blurPx] 是模糊半径。 */
    fun glyph(scope: DrawScope, layout: TextLayoutResult, box: Rect, color: Color, blurPx: Float): GraphicsLayer {
        val layer = if (used < layers.size) layers[used] else context.createGraphicsLayer().also { layers += it }
        used++
        val pad = ceil(blurPx * 2f).toInt() + 1
        val left = floor(box.left).toInt() - pad
        with(scope) {
            layer.topLeft = IntOffset(left, -pad)
            layer.renderEffect = if (blurPx >= 0.5f) BlurEffect(blurPx, blurPx, TileMode.Decal) else null
            layer.record(IntSize(ceil(box.right).toInt() + pad - left, layout.size.height + pad * 2)) {
                translate(-left.toFloat(), pad.toFloat()) {
                    clipRect(box.left, 0f, box.right, layout.size.height.toFloat()) { drawText(layout, color) }
                }
            }
        }
        return layer
    }
}

/** 阻尼弹簧从 0 走向 1 的位置。 */
private fun springStep(t: Float, omega: Float, damping: Float): Float {
    if (t <= 0f) return 0f
    val root = sqrt(1f - damping * damping)
    val wd = omega * root
    return 1f - exp(-damping * omega * t) * (cos(wd * t) + damping / root * sin(wd * t))
}

private fun springSpeed(t: Float, omega: Float, damping: Float): Float {
    if (t <= 0f) return 0f
    val root = sqrt(1f - damping * damping)
    return abs(omega / root * exp(-damping * omega * t) * sin(omega * root * t))
}

/** 每隔这么久放出一个字。 */
private const val ReleaseSeconds = 0.045f
private const val MaxRunSeconds = 0.6f
private const val FlyOmega = 14.1f
private const val FlyDamping = 0.45f
private const val FlySquash = 0.5f

/** 起飞时离眼睛多近（焦距的比例，负的是更近）、在下面多远（行高）、朝人翘起多少度。 */
private const val FlyNear = -0.45f
private const val FlyDrop = 0.45f
private const val FlyTilt = 36f
private const val FadeStart = 0.5f
private const val FadeEnd = 0.85f
private const val BlurVelocity = 12f
private const val MotionFade = 0.45f
private val MaximumBlur = smooth(7f / BlurVelocity)
private val FlyBlur = 4.dp
private const val DrawReach = 3f
private val EdgeFade = 28.dp

private const val ExitOmega = 20.9f
private const val ExitDamping = 0.85f
private const val ExitRise = 0.55f
private const val ExitFar = 0.35f
private const val ScrollStiffness = 800f
private const val ScrollDamping = 0.9f

/** 弹簧余下的摆动看不出来了。 */
private val SettleSeconds = ln(1f / 0.003f) / (FlyDamping * FlyOmega)
private val GhostSeconds = ln(1f / 0.003f) / (ExitDamping * ExitOmega)
