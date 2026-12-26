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
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.MutableCubic
import androidx.graphics.shapes.RoundedPolygon
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val StoppedPhase: State<Float> = mutableFloatStateOf(0f)

/**
 * 整页加载用的形状形变动画：三角 → 方 → 圆，各端同一份。
 *
 * 节奏刻意放慢：每段形变 [morphDurationMs]，中间停在当前形状上 [pauseDurationMs]，
 * 不要变成「屏幕上有个东西一直在扭」。
 */
@Composable
fun MorphingLoader(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = MiuixTheme.colorScheme.primary,
    morphDurationMs: Int = 280,
    pauseDurationMs: Int = 520,
) {
    // 相邻形状两两一个 Morph：0→1、1→2、2→0（三段循环回到起点）。
    // normalized() 把包围盒对齐，形变时不漂；之后形状落在 (0,0)→(1,1) 的单位正方形里，不是以原点为中心。
    val morphs = remember {
        val shapes = listOf(
            RoundedPolygon(numVertices = 3, rounding = CornerRounding(0.22f)),
            RoundedPolygon(numVertices = 4, rounding = CornerRounding(0.32f)),
            RoundedPolygon(numVertices = 10, rounding = CornerRounding(1f)),
        ).map { it.normalized() }
        shapes.indices.map { i -> Morph(shapes[i], shapes[(i + 1) % shapes.size]) }
    }
    val segmentMs = morphDurationMs + pauseDurationMs
    val morphFraction = (morphDurationMs.toFloat() / segmentMs).coerceIn(0f, 1f)

    // 页面不可见（被盖住、后台页签）时不转：无限动画会一直要新帧，界面就永远不算空闲
    val phase = if (LocalPageVisible.current.value) {
        // 拿 State 本身，只在下面 Canvas 的绘制阶段读：加载期间只重画这块画布，不每帧重组
        rememberInfiniteTransition(label = "morphing_loader").animateFloat(
            initialValue = 0f,
            targetValue = morphs.size.toFloat(),
            animationSpec = infiniteRepeatable(tween(durationMillis = segmentMs * morphs.size, easing = LinearEasing)),
            label = "morphing_loader_phase",
        )
    } else {
        StoppedPhase
    }

    val path = remember { Path() }
    val cubic = remember { MutableCubic() }
    // 慢速形变 60Hz 足够，屏幕可据此降刷新率
    Canvas(modifier = modifier.size(size).preferredFrameRate(FrameRateCategory.Normal)) {
        val (segment, progress) = morphPhaseToSegment(phase.value, morphs.size, morphFraction)
        path.setTo(morphs[segment], progress, cubic)
        // 把单位正方形铺到画布中央、边长留一点边距
        val side = this.size.minDimension * 0.82f
        withTransform({
            translate(left = (this.size.width - side) / 2f, top = (this.size.height - side) / 2f)
            scale(scaleX = side, scaleY = side, pivot = Offset.Zero)
        }) {
            drawPath(path = path, color = color)
        }
    }
}

private fun Path.setTo(morph: Morph, progress: Float, cubic: MutableCubic) {
    rewind()
    var first = true
    morph.forEachCubic(progress, cubic) {
        if (first) moveTo(it.anchor0X, it.anchor0Y)
        first = false
        cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y)
    }
    close()
}

/** 把连续 phase 换算成「停在哪一段」「这一段里的形变进度」。 */
internal fun morphPhaseToSegment(phase: Float, segmentCount: Int, morphFraction: Float): Pair<Int, Float> {
    val segment = phase.toInt().coerceIn(0, segmentCount - 1)
    val withinSegment = phase - segment
    val safeFraction = morphFraction.coerceAtLeast(0.0001f)
    val progress = (withinSegment / safeFraction).coerceIn(0f, 1f)
    return segment to progress
}
