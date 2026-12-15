package com.xjtu.toolbox.jiaocai1

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 教材批注的手写笔迹：全部用 Compose Path 画，三端同一套。
 * 以前安卓端走 androidx.ink，为几十行渲染背了 ~2MB 原生库（libink.so × 两个 ABI），这里换成纯矢量。
 *
 * - 带压感的钢笔：每个采样点一个圆、相邻两点之间一段梯形，拼进同一条 Path 一次填满。
 *   所有子路径同一绕向 + NonZero 填充 = 取并集，重叠处不会叠色，也不会抵消成洞。
 * - 荧光笔 / 没有压感的旧笔迹：中点二次贝塞尔平滑成一条线，圆头圆角描边。
 *
 * 缩放由外层 graphicsLayer 整体放大，矢量会按放大后的分辨率重画，不需要另外知道缩放倍数。
 */

private const val DOT_SIDES = 16
private val dotCos = FloatArray(DOT_SIDES) { cos(2 * PI * it / DOT_SIDES).toFloat() }
private val dotSin = FloatArray(DOT_SIDES) { sin(2 * PI * it / DOT_SIDES).toFloat() }

/** 拐角小于约 30° 时两段梯形之间的缝不到半径的 4%，看不出来，省掉那颗圆。 */
private const val JOINT_COS = 0.866f

/** 压感钢笔的轮廓（渲染坐标）。[radii] 与 [points] 一一对应，是该点的半笔宽。 */
internal fun pressureStrokeOutline(points: List<Offset>, radii: List<Float>): Path {
    require(points.size == radii.size)
    val path = Path()
    if (points.isEmpty()) return path
    path.addDot(points[0], radii[0])
    var previous = 0
    var lastDx = 0f
    var lastDy = 0f
    for (index in 1 until points.size) {
        val a = points[previous]
        val b = points[index]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = sqrt(dx * dx + dy * dy)
        if (length < 0.01f) continue
        val ux = dx / length
        val uy = dy / length
        if (previous > 0 && ux * lastDx + uy * lastDy < JOINT_COS) path.addDot(a, radii[previous])
        // 法线 (-uy, ux)；顶点顺序与 addDot 的绕向一致（有向面积同号）
        val ra = radii[previous]
        val rb = radii[index]
        path.moveTo(a.x + uy * ra, a.y - ux * ra)
        path.lineTo(b.x + uy * rb, b.y - ux * rb)
        path.lineTo(b.x - uy * rb, b.y + ux * rb)
        path.lineTo(a.x - uy * ra, a.y + ux * ra)
        path.close()
        lastDx = ux
        lastDy = uy
        previous = index
    }
    if (previous > 0) path.addDot(points[previous], radii[previous])
    return path
}

/** 正多边形近似的圆，角度递增方向，和梯形同绕向，NonZero 下才是并集。 */
private fun Path.addDot(center: Offset, radius: Float) {
    moveTo(center.x + radius * dotCos[0], center.y + radius * dotSin[0])
    for (side in 1 until DOT_SIDES) lineTo(center.x + radius * dotCos[side], center.y + radius * dotSin[side])
    close()
}

/**
 * 这条笔迹画成平滑中线描边（而不是压感轮廓）：荧光笔，以及没有逐点压感的钢笔。
 * 绘制和擦除命中都按它分流，两边必须一致，否则擦得到的地方和看得见的地方会错开。
 */
internal fun usesSmoothCenterline(kind: Jiaocai1AnnotationKind, pointCount: Int, pressureCount: Int): Boolean =
    kind == Jiaocai1AnnotationKind.Highlighter ||
        (kind == Jiaocai1AnnotationKind.Ink && pressureCount != pointCount)

/**
 * 沿 [smoothStrokePath] 画出的同一条曲线逐段回调折线近似；[block] 返回 true 即停。
 * 每段二次曲线按弯曲程度细分（弦高误差 = |P0−2P1+P2| / 4n² ≤ [tolerance]），采样密的笔迹基本一段一刀，不分配内存。
 * [tolerance] 与 [transform] 之后的坐标同单位：命中检测有按像素的，也有按 1×1 归一化页面的，容差要跟着命中阈值走。
 */
internal inline fun forEachSmoothSegment(
    points: List<Offset>,
    tolerance: Float,
    transform: (Offset) -> Offset,
    block: (from: Offset, to: Offset) -> Boolean,
): Boolean {
    if (points.size < 2) return false
    var from = transform(points[0])
    for (index in 1 until points.lastIndex) {
        val control = transform(points[index])
        val to = (control + transform(points[index + 1])) / 2f
        val bend = (from - control * 2f + to).getDistance()
        val steps = ceil(sqrt(bend / (4f * tolerance))).toInt().coerceIn(1, 16)
        var previous = from
        for (step in 1..steps) {
            val t = step.toFloat() / steps
            val u = 1f - t
            val next = from * (u * u) + control * (2f * u * t) + to * (t * t)
            if (block(previous, next)) return true
            previous = next
        }
        from = to
    }
    return block(from, transform(points.last()))
}

/** 过各点的平滑中线（渲染坐标），用于圆头描边。 */
internal fun smoothStrokePath(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (index in 1 until points.lastIndex) {
        val control = points[index]
        val next = points[index + 1]
        path.quadraticTo(control.x, control.y, (control.x + next.x) / 2f, (control.y + next.y) / 2f)
    }
    path.lineTo(points.last().x, points.last().y)
    return path
}

/**
 * 已落盘笔迹的 Path 缓存：画草稿时整块 Canvas 每帧重画，256 条 × 768 点逐段重建扛不住。
 * 以批注 id 为键，点列或页面尺寸一变就重建；不在当前页的条目顺手清掉。
 */
internal class TextbookStrokeCache {
    private class Entry(val points: List<Offset>, val pressures: List<Float>, val width: Float, val path: Path)

    private val entries = HashMap<String, Entry>()
    private var size = Size.Zero

    fun retain(size: Size, ids: Collection<String>) {
        if (size != this.size) {
            this.size = size
            entries.clear()
        } else if (entries.size > ids.size) {
            entries.keys.retainAll(ids.toSet())
        }
    }

    fun path(id: String, points: List<Offset>, pressures: List<Float>, width: Float, build: () -> Path): Path {
        val cached = entries[id]
        if (cached != null && cached.points === points && cached.pressures === pressures && cached.width == width) {
            return cached.path
        }
        return build().also { entries[id] = Entry(points, pressures, width, it) }
    }
}
