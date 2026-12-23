package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 图里的一笔：SVG 的 path 数据，填色或描边。[dx] [dy] [scale] 把一组笔画整个挪到别的图里复用。 */
@Immutable
class SkinShape(
    val d: String,
    val fill: Color? = null,
    val stroke: Color? = null,
    val width: Float = 0f,
    val alpha: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
) {
    internal val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

/**
 * 主题里的一张小图，全用路径画：不带位图，多端一致，以后也能直接从主题包里读。
 * [box] 是画布范围（SVG 的 viewBox）。
 */
@Immutable
class SkinArt(val box: Rect, val shapes: List<SkinShape>) {
    val aspect: Float get() = box.width / box.height
}

/** 把一组笔画整体缩放、平移，拼进另一张图。 */
fun List<SkinShape>.placed(dx: Float, dy: Float, scale: Float = 1f): List<SkinShape> = map {
    SkinShape(it.d, it.fill, it.stroke, it.width, it.alpha, dx + it.dx * scale, dy + it.dy * scale, it.scale * scale)
}

/**
 * 画在以 [topLeft] 为左上角、宽 [width] 的框里，高按比例。[dim] 非空时每一笔都往这个颜色靠一点，
 * 深色档用它压暗——整体调透明的话，叠在一起的笔画会互相透出来。[dimBy] 是靠过去几成。
 */
fun DrawScope.drawSkinArt(art: SkinArt, topLeft: Offset, width: Float, alpha: Float = 1f, dim: Color? = null, dimBy: Float = 0.12f) {
    fun Color.shown() = if (dim == null) this else lerp(this, dim.copy(alpha = this.alpha), dimBy)
    val s = width / art.box.width
    withTransform({
        translate(topLeft.x, topLeft.y)
        scale(s, s, pivot = Offset.Zero)
        translate(-art.box.left, -art.box.top)
    }) {
        art.shapes.forEach { shape ->
            withTransform({
                translate(shape.dx, shape.dy)
                scale(shape.scale, shape.scale, pivot = Offset.Zero)
            }) {
                shape.fill?.let { drawPath(shape.path, it.shown(), alpha = shape.alpha * alpha) }
                shape.stroke?.let {
                    drawPath(shape.path, it.shown(), alpha = shape.alpha * alpha, style = Stroke(shape.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

/** 24×24 的线条图标：[line] 描边，[solid] 填实（小圆点、爪垫）。颜色由用它的地方染。 */
fun skinIcon(name: String, line: String, solid: String = "", width: Float = 1.7f): ImageVector =
    ImageVector.Builder(name = "Skin.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        if (line.isNotEmpty()) addPath(
            pathData = PathParser().parsePathString(line).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        if (solid.isNotEmpty()) addPath(pathData = PathParser().parsePathString(solid).toNodes(), fill = SolidColor(Color.Black))
    }.build()
