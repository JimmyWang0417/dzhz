// 改写自 Mochi `effect/content/MochiBlurRevealText.kt`（c3a44e2，Apache-2.0，Copyright 2026 mochi-compose contributors，
// 见 THIRD_PARTY_NOTICES.md）。节奏、模糊半径、下沉距离和分桶画模糊的办法照原版。
//
// 改动：
//   1. 做成挂在普通文字上的 Modifier：原版自己排版自己画，选字、链接、行内公式都用不了。
//   2. 只动新来的那几个字：前面的已经定住，直接照常画；每帧的开销只跟还没定住的字数有关，回答再长也一样。
//   3. 一条回答里的各段排一个队，按阅读顺序放；字来得快就放得快，不越积越多。
package com.xjtu.toolbox.ui.effect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalEnterAnimations
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 一条回答的揭示进度，里面各段共用：按阅读顺序一个字一个字放出来，上一段放完才轮到下一段。
 * 攒得越多放得越快（见 [CatchUp]），所以来得多快都只差零点几秒，不会越落越远。
 *
 * 一段文字挂法：`Text(…, onTextLayout = state::onTextLayout, modifier = Modifier.blurReveal(state))`，
 * 两个都要给，而且 [blurReveal] 后面不能再跟 padding（按文字自己的坐标算）。代码块、表格这类整块出现的用 [revealBlock]。
 */
@Stable
class RevealQueue internal constructor() {
    /** 还在生成：新来的字要演。为 false 而且都放完了以后，再来的直接显示。 */
    internal var active = false
    internal var blur = true

    /** 第一次显示时就有的那几段，直接清楚。 */
    internal var settledBlocks = 0

    private val lines = ArrayList<RevealTimeline>()
    private var budget = 0f
    internal var clock by mutableFloatStateOf(0f)
        private set

    /** 还有字没放完或没定住。 */
    internal var busy by mutableStateOf(false)
        private set

    internal val animate: Boolean get() = active || busy

    internal fun line(index: Int): RevealTimeline {
        // 已经放到更后面去了（一段收尾时换成了表格、公式）：不回头重演
        val passed = index < settledBlocks || lines.any { it.index > index && it.started }
        return RevealTimeline(index, startSettled = passed)
    }

    internal fun attach(line: RevealTimeline) {
        if (line in lines) return
        val at = lines.indexOfFirst { it.index > line.index }
        if (at < 0) lines += line else lines.add(at, line)
        changed()
    }

    internal fun detach(line: RevealTimeline) {
        lines -= line
        changed()
    }

    internal fun changed() {
        busy = lines.any { !it.idle }
    }

    fun advance(seconds: Float) {
        clock += seconds
        val waiting = lines.sumOf { it.waiting }
        budget = if (waiting == 0) 0f else budget + seconds * (BaseRate + waiting / CatchUp)
        val batch = budget.toInt()
        var left = batch
        for (line in lines) {
            // 还没排版，不知道有多少字：先等它，不能越过去放后面的
            if (!line.measured) break
            while (left > 0 && line.waiting > 0) {
                // 同一帧放好几个字时在这一帧里匀开，不成块地冒
                line.release(clock - seconds * (left - 1) / batch)
                left--
            }
            if (line.waiting > 0) break
        }
        budget -= batch - left
        lines.forEach { it.settle(clock) }
        changed()
        // 歇下来归零，长时间开着也不丢精度
        if (!busy) { clock = 0f; budget = 0f }
    }

    internal fun finish() {
        lines.forEach(RevealTimeline::finish)
        clock = 0f
        budget = 0f
        changed()
    }

    private companion object {
        /** 每秒至少放这么多字；积压的那些大约在 [CatchUp] 秒里放完。 */
        const val BaseRate = 40f
        const val CatchUp = 0.22f
    }
}

/** [active]：新来的字要不要演（回答还在生成时传 true）。[settledBlocks]：第一次显示时已经在的前几段直接清楚，例如滚出屏幕又滚回来。 */
@Composable
fun rememberRevealQueue(active: Boolean, settledBlocks: Int = 0): RevealQueue {
    val queue = remember { RevealQueue().also { it.settledBlocks = settledBlocks } }
    // 排版在组合之后才来，这里先写好，不用等副作用
    queue.active = active
    queue.blur = lightEffectsSupported && !LocalReducedEffects.current
    LaunchedEffect(queue) {
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        while (true) {
            snapshotFlow { queue.busy }.first { it }
            if (still) queue.finish()
            var last = 0L
            while (queue.busy) withFrameNanos { now ->
                queue.advance(if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, MaximumFrame))
                last = now
            }
        }
    }
    return queue
}

/** 一段文字在 [RevealQueue] 里的那一份。 */
@Stable
class BlurRevealState internal constructor(internal val queue: RevealQueue, index: Int) {
    internal val timeline = queue.line(index)
    internal var layout: TextLayoutResult? = null

    fun onTextLayout(result: TextLayoutResult) {
        layout = result
        measured(result.layoutInput.text.length)
    }

    internal fun measured(length: Int) {
        timeline.update(length, queue.animate)
        queue.changed()
    }
}

/** 第 [index] 段。 */
@Composable
fun RevealQueue.rememberLine(index: Int): BlurRevealState {
    val state = remember(this, index) { BlurRevealState(this, index) }
    DisposableEffect(state) {
        attach(state.timeline)
        onDispose { detach(state.timeline) }
    }
    return state
}

/** 整块一起出现的（代码、表格、公式、列表的圆点）：排在它前面的字放完才淡入。 */
@Composable
fun Modifier.revealBlock(queue: RevealQueue, index: Int): Modifier {
    val state = queue.rememberLine(index)
    SideEffect { state.measured(1) }
    return this then Modifier.graphicsLayer { alpha = state.head }
}

/** 这一段的第一个字显到几成；同一段的圆点、引用的底跟着它出现。 */
internal val BlurRevealState.head: Float
    // 定住以后不再读进度，不跟着后面的段一帧帧重算
    get() = if (timeline.idle || timeline.settled > 0 || !queue.busy) 1f else timeline.progress(0, queue.clock)

fun Modifier.blurReveal(state: BlurRevealState): Modifier = this then BlurRevealElement(state)

/** 整段由糊变清地出现，适合问候、小结这类一两句的话；换了文字会重新来一遍。切页签回来时不演。 */
@Composable
fun BlurRevealText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = MiuixTheme.textStyles.main,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val enter = LocalEnterAnimations.current.peek()
    val state = key(text) { rememberRevealQueue(active = enter, settledBlocks = if (enter) 0 else 1).rememberLine(0) }
    Text(
        text, modifier = modifier.blurReveal(state), color = color, style = style, maxLines = maxLines, overflow = overflow,
        onTextLayout = state::onTextLayout,
    )
}

/** 一段里每个字什么时候开始显、显到几成。只记放出来了、还没定住的那一截；时间单位是秒，由 [RevealQueue] 推着走。 */
internal class RevealTimeline(val index: Int, private val startSettled: Boolean) {
    private val starts = ArrayDeque<Float>()

    /** 从这个字往后还没定住。 */
    var settled = 0
        private set
    private var length = -1

    val measured: Boolean get() = length >= 0

    /** 收到了、还没放出来的字数。 */
    val waiting: Int get() = (length - settled - starts.size).coerceAtLeast(0)
    val started: Boolean get() = settled > 0 || starts.isNotEmpty()
    val idle: Boolean get() = measured && waiting == 0 && starts.isEmpty()

    fun update(next: Int, animate: Boolean) {
        val first = !measured
        length = next
        // 变短了（Markdown 记号收尾后被吃掉）：剩下的字都见过，只丢掉多出来的
        while (starts.isNotEmpty() && settled + starts.size > next) starts.removeLast()
        settled = minOf(settled, next)
        if (first && startSettled || !animate) finish()
    }

    /** 放出下一个字，从 [at] 开始显。 */
    fun release(at: Float) { starts.addLast(maxOf(at, starts.lastOrNull() ?: at)) }

    /** 第 [index] 个字显到几成，0 看不见、1 完全清楚。 */
    fun progress(index: Int, clock: Float): Float {
        val slot = index - settled
        if (slot < 0) return 1f
        val t = clock - (starts.getOrNull(slot) ?: return 0f)
        if (t <= 0f) return 0f
        // 一阶逼近加一点定速，保证真的到 1
        return ((1f + Linear * Tau) * (1f - exp(-t / Tau))).coerceIn(0f, 1f).let { if (it > Done) 1f else it }
    }

    fun settle(clock: Float) {
        while (starts.isNotEmpty() && progress(settled, clock) >= 1f) { starts.removeFirst(); settled++ }
    }

    fun finish() {
        settled = length.coerceAtLeast(0)
        starts.clear()
    }

    private companion object {
        const val Tau = 0.075f
        const val Linear = 0.45f
        const val Done = 0.99f
    }
}

private data class BlurRevealElement(val state: BlurRevealState) : ModifierNodeElement<BlurRevealNode>() {
    override fun create() = BlurRevealNode(state)
    override fun update(node: BlurRevealNode) = node.replace(state)
    override fun InspectorInfo.inspectableProperties() { name = "blurReveal" }
}

private class BlurRevealNode(private var state: BlurRevealState) : Modifier.Node(), DrawModifierNode {
    private val layers = arrayOfNulls<GraphicsLayer>(Buckets)
    private val effects = arrayOfNulls<RenderEffect>(MaxHalfPixels + 1)
    private val outside = Path()

    override fun onDetach() = release()

    fun replace(next: BlurRevealState) {
        if (next === state) return
        state = next
        invalidateDraw()
    }

    private fun release() {
        if (layers.all { it == null }) return
        val context = requireGraphicsContext()
        for (i in layers.indices) {
            layers[i]?.let(context::releaseGraphicsLayer)
            layers[i] = null
        }
    }

    override fun ContentDrawScope.draw() {
        val timeline = state.timeline
        val layout = state.layout
        val length = layout?.layoutInput?.text?.length ?: 0
        // 定住的段不读进度，不跟着后面的段一起重画；没定住的读到 clock，下一帧自己重画
        val first = timeline.settled
        if (timeline.idle || layout == null || first >= length) {
            release()
            drawContent()
            return
        }
        val clock = state.queue.clock
        // 已经定住的照常画，把还在动的那一截挖掉
        outside.rewind()
        segments(layout, first, length) { outside.addRect(it) }
        clipPath(outside, ClipOp.Difference) { this@draw.drawContent() }

        var index = first
        var used = 0
        while (index < length && used < Buckets) {
            val head = timeline.progress(index, clock)
            // 后面的字只会更晚
            if (head <= Hidden) break
            val bucket = bucketOf(head)
            var end = index + 1
            var sum = head
            while (end < length) {
                val p = timeline.progress(end, clock)
                if (p <= Hidden || bucketOf(p) != bucket) break
                sum += p
                end++
            }
            drawBucket(layout, index, end, sum / (end - index), used++)
            index = end
        }
    }

    private fun ContentDrawScope.drawBucket(layout: TextLayoutResult, start: Int, end: Int, progress: Float, slot: Int) {
        val hidden = 1f - progress
        val radius = if (state.queue.blur) MaxBlur.toPx() * hidden.pow(1.1f) else 0f
        val pad = ceil(radius * 2f).toInt() + 2
        var bounds = Rect.Zero
        segments(layout, start, end) { bounds = if (bounds == Rect.Zero) it else bounds.union(it) }
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val left = floor(bounds.left).toInt() - pad
        val top = floor(bounds.top).toInt() - pad
        val layer = layers[slot] ?: requireGraphicsContext().createGraphicsLayer().also { layers[slot] = it }
        layer.topLeft = IntOffset(left, top)
        layer.translationY = Slide.toPx() * hidden
        layer.alpha = smooth(progress / 0.72f)
        layer.renderEffect = blurEffect(radius)
        layer.record(IntSize(ceil(bounds.right).toInt() + pad - left, ceil(bounds.bottom).toInt() + pad - top)) {
            translate(-left.toFloat(), -top.toFloat()) {
                val shape = Path()
                segments(layout, start, end) { shape.addRect(it) }
                clipPath(shape) { this@drawBucket.drawContent() }
            }
        }
        drawLayer(layer)
    }

    private fun blurEffect(radius: Float): RenderEffect? {
        val half = (radius * 2f).roundToInt().coerceAtMost(MaxHalfPixels)
        if (half < 2) return null
        return effects[half] ?: BlurEffect(half / 2f, half / 2f, TileMode.Decal).also { effects[half] = it }
    }

    /** [start] 到 [end] 的字占的几块矩形，一行一块。 */
    private inline fun segments(layout: TextLayoutResult, start: Int, end: Int, each: (Rect) -> Unit) {
        val firstLine = layout.getLineForOffset(start)
        val lastLine = layout.getLineForOffset(end - 1).coerceAtMost(layout.lineCount - 1)
        for (line in firstLine..lastLine) {
            val a = layout.getBoundingBox(maxOf(start, layout.getLineStart(line)))
            val lineEnd = layout.getLineEnd(line, visibleEnd = true).coerceAtLeast(layout.getLineStart(line) + 1)
            val b = layout.getBoundingBox(minOf(end, lineEnd) - 1)
            each(Rect(minOf(a.left, b.left), layout.getLineTop(line), maxOf(a.right, b.right) + 0.5f, layout.getLineBottom(line)))
        }
    }

    private fun Rect.union(other: Rect) =
        Rect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    private fun bucketOf(progress: Float) = ((1f - progress) * Buckets).toInt().coerceIn(0, Buckets - 1)

    private companion object {
        const val Buckets = 8
        const val Hidden = 0.005f
        const val MaxHalfPixels = 120
        val MaxBlur = 10.dp
        val Slide = 8.dp
    }
}

/** 卡了一下再回来，最多按这么久算。 */
private const val MaximumFrame = 0.05f

internal fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
