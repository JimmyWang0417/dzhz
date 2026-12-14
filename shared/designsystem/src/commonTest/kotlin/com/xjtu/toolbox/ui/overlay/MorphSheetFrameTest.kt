package com.xjtu.toolbox.ui.overlay

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** 课格长成详情弹层（MorphSheet）每一帧的几何：两头必须和元素 / 弹层终态逐像素重合。 */
class MorphSheetFrameTest {

    private val geometry = MorphSheetGeometry(
        sheet = Rect(0f, 900f, 1080f, 2400f),
        header = Rect(48f, 966f, 1032f, 1302f),
        host = Size(1080f, 2400f),
    )
    private val element = Rect(300f, 500f, 440f, 800f)
    private val elementCorner = 36f
    private val sheetCorner = 84f
    private val headerCorner = 66f

    private fun near(a: Float, b: Float) = abs(a - b) < 0.01f
    private fun near(a: Rect, b: Rect) = near(a.left, b.left) && near(a.top, b.top) && near(a.right, b.right) && near(a.bottom, b.bottom)

    private suspend fun motionAt(center: Float, size: Float, drag: Float = 0f) = MorphSheetMotion().apply {
        mode = MorphSheetMode.Morph
        this.center.snapTo(center)
        this.size.snapTo(size)
        this.drag = drag
    }

    @Test
    fun `进度为 0 时色块就是元素（带按压缩放），排版尺寸是元素原尺寸`() = runTest {
        val press = ElementTransform(scaleX = 0.96f, scaleY = 0.96f)
        val f = motionAt(0f, 0f).computeFrame(geometry, element, elementCorner, press, sheetCorner, headerCorner)
        assertTrue(near(f.block.center.x, element.center.x) && near(f.block.center.y, element.center.y))
        assertTrue(near(f.block.width, element.width * 0.96f) && near(f.block.height, element.height * 0.96f))
        assertTrue(near(f.boxWidth, element.width) && near(f.boxHeight, element.height))
        assertTrue(near(f.blockRadius, elementCorner))
    }

    @Test
    fun `进度为 1 时色块和弹层都在终态，按压不再起作用`() = runTest {
        val press = ElementTransform(scaleX = 0.96f, scaleY = 0.96f)
        val f = motionAt(1f, 1f).computeFrame(geometry, element, elementCorner, press, sheetCorner, headerCorner)
        assertTrue(near(f.block, geometry.header))
        assertTrue(near(f.sheet, geometry.sheet))
        assertTrue(near(f.boxWidth, geometry.header.width) && near(f.boxHeight, geometry.header.height))
        assertTrue(near(f.sheetTopRadius, sheetCorner) && near(f.sheetBottomRadius, 0f) && near(f.blockRadius, headerCorner))
    }

    @Test
    fun `收到元素时拖动的距离不再起作用`() = runTest {
        val f = motionAt(0f, 0f, drag = 400f).computeFrame(
            geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner,
        )
        assertTrue(near(f.block, element))
    }

    @Test
    fun `越过元素时排版尺寸保持元素原尺寸，靠缩放缩小（和元素回弹时一样）`() = runTest {
        val f = motionAt(-0.02f, -0.02f).computeFrame(
            geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner,
        )
        assertTrue(near(f.boxWidth, element.width) && near(f.boxHeight, element.height))
        assertTrue(f.block.width < element.width)
    }

    @Test
    fun `滑入模式：滑到 0 时整张弹层在屏幕下沿外面`() = runTest {
        val motion = MorphSheetMotion().apply { mode = MorphSheetMode.Slide }
        val f = motion.computeFrame(geometry, null, 0f, ElementTransform.Identity, sheetCorner, headerCorner)
        assertTrue(near(f.sheet.top, geometry.sheet.bottom))
        assertTrue(near(f.block.topLeft.y - f.sheet.top, geometry.header.top - geometry.sheet.top))
        assertTrue(f.block.topLeft.x == geometry.header.topLeft.x && f.progress == 1f)
    }
}
