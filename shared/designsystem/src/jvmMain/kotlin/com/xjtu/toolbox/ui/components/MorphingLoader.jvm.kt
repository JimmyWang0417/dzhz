package com.xjtu.toolbox.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val StoppedPhase: State<Float> = mutableFloatStateOf(0f)
private const val CUBIC_COUNT = 12

private class CubicShape(val startX: Float, val startY: Float, val cubics: FloatArray)

private data class Vec2(val x: Float, val y: Float)

private fun sampleRoundedPolygon(vertices: Int, rounding: Float, denseSamples: Int = 240): List<Vec2> {
    val corners = List(vertices) { i ->
        val angle = -PI / 2.0 + i * 2.0 * PI / vertices
        Vec2(cos(angle).toFloat(), sin(angle).toFloat())
    }
    val edgeLen = hypot(corners[1].x - corners[0].x, corners[1].y - corners[0].y)
    val cut = (rounding.coerceIn(0f, 1f) * edgeLen * 0.5f).coerceAtMost(edgeLen * 0.49f)
    val raw = ArrayList<Vec2>(denseSamples)
    val stepsPerCorner = maxOf(8, denseSamples / (vertices * 2))
    val stepsPerEdge = maxOf(4, denseSamples / (vertices * 2))
    for (i in 0 until vertices) {
        val prev = corners[(i + vertices - 1) % vertices]
        val cur = corners[i]
        val next = corners[(i + 1) % vertices]
        val toPrev = Vec2((prev.x - cur.x) / edgeLen, (prev.y - cur.y) / edgeLen)
        val toNext = Vec2((next.x - cur.x) / edgeLen, (next.y - cur.y) / edgeLen)
        val p1 = Vec2(cur.x + toPrev.x * cut, cur.y + toPrev.y * cut)
        val p2 = Vec2(cur.x + toNext.x * cut, cur.y + toNext.y * cut)
        for (s in 0..stepsPerCorner) {
            val t = s.toFloat() / stepsPerCorner
            val u = 1f - t
            raw += Vec2(
                u * u * p1.x + 2f * u * t * cur.x + t * t * p2.x,
                u * u * p1.y + 2f * u * t * cur.y + t * t * p2.y,
            )
        }
        val nextP1 = Vec2(next.x - toNext.x * cut, next.y - toNext.y * cut)
        for (s in 1 until stepsPerEdge) {
            val t = s.toFloat() / stepsPerEdge
            raw += Vec2(
                p2.x + (nextP1.x - p2.x) * t,
                p2.y + (nextP1.y - p2.y) * t,
            )
        }
    }
    // Resample uniformly by arc length starting at index 0 (-pi/2, clockwise).
    val cumulative = FloatArray(raw.size + 1)
    for (i in raw.indices) {
        val a = raw[i]
        val b = raw[(i + 1) % raw.size]
        cumulative[i + 1] = cumulative[i] + hypot(b.x - a.x, b.y - a.y)
    }
    val perimeter = cumulative.last().coerceAtLeast(1e-5f)
    val points = ArrayList<Vec2>(CUBIC_COUNT)
    var cursor = 0
    for (k in 0 until CUBIC_COUNT) {
        val target = perimeter * k / CUBIC_COUNT
        while (cursor < raw.size - 1 && cumulative[cursor + 1] < target) cursor++
        val segStart = cumulative[cursor]
        val segLen = (cumulative[cursor + 1] - segStart).coerceAtLeast(1e-6f)
        val frac = ((target - segStart) / segLen).coerceIn(0f, 1f)
        val a = raw[cursor]
        val b = raw[(cursor + 1) % raw.size]
        points += Vec2(a.x + (b.x - a.x) * frac, a.y + (b.y - a.y) * frac)
    }
    return points
}

private fun buildNormalizedCubicShape(vertices: Int, rounding: Float): CubicShape {
    val pts = sampleRoundedPolygon(vertices, rounding)
    var minX = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (p in pts) {
        if (p.x < minX) minX = p.x
        if (p.x > maxX) maxX = p.x
        if (p.y < minY) minY = p.y
        if (p.y > maxY) maxY = p.y
    }
    val span = maxOf(maxX - minX, maxY - minY).coerceAtLeast(1e-5f)
    val offsetX = (span - (maxX - minX)) * 0.5f - minX
    val offsetY = (span - (maxY - minY)) * 0.5f - minY
    val norm = pts.map { Vec2((it.x + offsetX) / span, (it.y + offsetY) / span) }
    val cubics = FloatArray(CUBIC_COUNT * 6)
    for (i in 0 until CUBIC_COUNT) {
        val p0 = norm[(i + CUBIC_COUNT - 1) % CUBIC_COUNT]
        val p1 = norm[i]
        val p2 = norm[(i + 1) % CUBIC_COUNT]
        val p3 = norm[(i + 2) % CUBIC_COUNT]
        val base = i * 6
        cubics[base] = p1.x + (p2.x - p0.x) / 6f
        cubics[base + 1] = p1.y + (p2.y - p0.y) / 6f
        cubics[base + 2] = p2.x - (p3.x - p1.x) / 6f
        cubics[base + 3] = p2.y - (p3.y - p1.y) / 6f
        cubics[base + 4] = p2.x
        cubics[base + 5] = p2.y
    }
    return CubicShape(norm[0].x, norm[0].y, cubics)
}

private val DefaultMorphShapes: List<CubicShape> by lazy {
    listOf(
        buildNormalizedCubicShape(vertices = 3, rounding = 0.22f),
        buildNormalizedCubicShape(vertices = 4, rounding = 0.32f),
        buildNormalizedCubicShape(vertices = 10, rounding = 1.0f),
    )
}

/** Pure-Kotlin 12-cubic Bézier morphing loader shared by JVM and HarmonyOS/Skiko targets. */
@Composable
internal actual fun PlatformMorphingLoader(
    modifier: Modifier,
    size: Dp,
    color: Color,
    morphDurationMs: Int,
    pauseDurationMs: Int,
) {
    val shapes = DefaultMorphShapes
    val segmentMs = (morphDurationMs + pauseDurationMs).coerceAtLeast(1)
    val totalMs = segmentMs * shapes.size
    val morphFraction = (morphDurationMs.toFloat() / segmentMs).coerceIn(0f, 1f)

    val phaseState = if (LocalPageVisible.current.value) {
        rememberInfiniteTransition(label = "morphing_loader").animateFloat(
            initialValue = 0f,
            targetValue = shapes.size.toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = totalMs, easing = LinearEasing),
            ),
            label = "morphing_loader_phase",
        )
    } else {
        StoppedPhase
    }

    val path = remember { Path() }
    Canvas(modifier = modifier.size(size)) {
        val (segment, t) = morphPhaseToSegment(phaseState.value, shapes.size, morphFraction)
        val from = shapes[segment]
        val to = shapes[(segment + 1) % shapes.size]
        path.reset()
        path.moveTo(
            from.startX + (to.startX - from.startX) * t,
            from.startY + (to.startY - from.startY) * t,
        )
        for (i in 0 until CUBIC_COUNT) {
            val base = i * 6
            path.cubicTo(
                from.cubics[base] + (to.cubics[base] - from.cubics[base]) * t,
                from.cubics[base + 1] + (to.cubics[base + 1] - from.cubics[base + 1]) * t,
                from.cubics[base + 2] + (to.cubics[base + 2] - from.cubics[base + 2]) * t,
                from.cubics[base + 3] + (to.cubics[base + 3] - from.cubics[base + 3]) * t,
                from.cubics[base + 4] + (to.cubics[base + 4] - from.cubics[base + 4]) * t,
                from.cubics[base + 5] + (to.cubics[base + 5] - from.cubics[base + 5]) * t,
            )
        }
        path.close()
        val side = this.size.minDimension * 0.82f
        withTransform({
            translate(left = (this.size.width - side) / 2f, top = (this.size.height - side) / 2f)
            scale(scaleX = side, scaleY = side, pivot = Offset.Zero)
        }) {
            drawPath(path = path, color = color)
        }
    }
}
