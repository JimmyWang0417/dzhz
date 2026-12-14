package com.xjtu.toolbox.nav

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.overlay.ElementTransform
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomOriginGeometryTest {
    private val density = Density(2.75f)

    @Test
    fun cornerIsReadFromTheElementShape() {
        val size = Size(600f, 400f)
        assertEquals(12f * 2.75f, cornerRadiusOf(RoundedCornerShape(12.dp), size, LayoutDirection.Ltr, density), 0.001f)
        // 圆：短边的一半
        assertEquals(200f, cornerRadiusOf(CircleShape, size, LayoutDirection.Ltr, density), 0.001f)
        assertEquals(0f, cornerRadiusOf(RectangleShape, size, LayoutDirection.Ltr, density), 0.001f)
        assertEquals(0f, cornerRadiusOf(RoundedCornerShape(0.dp), size, LayoutDirection.Ltr, density), 0.001f)
        // 还没量过尺寸
        assertEquals(0f, cornerRadiusOf(RoundedCornerShape(12.dp), Size.Zero, LayoutDirection.Ltr, density), 0.001f)
    }

    /** 跟飞换成「绕中心缩放」后，元素上每一点画到的位置和「平移 + 绕左上角缩放」一模一样。 */
    @Test
    fun centerPivotDrawsEveryPointWhereTopLeftPivotDid() {
        val size = Size(240f, 160f)
        val center = Offset(size.width / 2f, size.height / 2f)
        val cases = listOf(
            Triple(Offset(30f, -12f), 0.9f, 1.07f),
            Triple(Offset(-200f, 480f), 2.4f, 1.8f),
            Triple(Offset.Zero, 1f, 1f),
            Triple(Offset(5f, 5f), 0.96f, 0.96f),
        )
        val points = listOf(Offset.Zero, Offset(size.width, size.height), Offset(37f, 121f), center)
        for ((shift, sx, sy) in cases) {
            val t = pivotAtCenter(shift, sx, sy, size)
            assertEquals(sx, t.scaleX)
            assertEquals(sy, t.scaleY)
            for (p in points) {
                val topLeft = Offset(shift.x + sx * p.x, shift.y + sy * p.y)
                val centered = Offset(
                    t.translation.x + center.x + sx * (p.x - center.x),
                    t.translation.y + center.y + sy * (p.y - center.y),
                )
                assertEquals(topLeft.x, centered.x, 0.001f)
                assertEquals(topLeft.y, centered.y, 0.001f)
            }
        }
        // 原位不动就是恒等形变：元素按「没在交还」画
        assertEquals(ElementTransform.Identity, pivotAtCenter(Offset.Zero, 1f, 1f, size))
    }
}
