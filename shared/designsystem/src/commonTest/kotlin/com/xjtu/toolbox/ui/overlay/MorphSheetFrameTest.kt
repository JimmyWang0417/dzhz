package com.xjtu.toolbox.ui.overlay

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
    // ── 元素有一截压在顶栏 / 底栏下面：覆盖层只画露着的那块，随长大按几何放开 ──

    /** 顶栏底边在 600，底栏上沿在 2200：元素上沿 500 有 100 像素压在顶栏下面。 */
    private val viewport = Rect(0f, 600f, 1080f, 2200f)

    private fun contains(outer: Rect, inner: Rect) =
        outer.left <= inner.left + 0.01f && outer.top <= inner.top + 0.01f &&
            outer.right >= inner.right - 0.01f && outer.bottom >= inner.bottom - 0.01f

    @Test
    fun `打开那一帧只画露在外面的那块，正好是可见区域`() = runTest {
        val f = motionAt(0f, 0f).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
        val clip = morphSheetClip(viewport, element, f)
        assertEquals(viewport, clip)
    }

    @Test
    fun `裁剪框随尺寸进度只放大不缩小，放开到底以后不再裁`() = runTest {
        var previous: Rect = viewport
        for (i in 1..40) {
            val p = i / 40f
            val f = motionAt(p, p).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
            val clip = morphSheetClip(viewport, element, f) ?: run {
                // 不裁了：之后的每一帧都不裁
                for (j in i..40) {
                    val q = j / 40f
                    val g = motionAt(q, q).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
                    assertNull(morphSheetClip(viewport, element, g))
                }
                return@runTest
            }
            assertTrue(contains(clip, viewport), "裁剪框总包住可见区域")
            assertTrue(contains(clip, previous), "裁剪框不往回缩（第 $i 步）")
            previous = clip
        }
        error("尺寸进度到 1 还在裁")
    }

    @Test
    fun `放开途中框的边只在可见区域和要包住的东西之间`() = runTest {
        val f = motionAt(0.1f, 0.1f).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
        val clip = assertNotNull(morphSheetClip(viewport, element, f))
        val needTop = minOf(element.top, f.block.top, f.sheet.top) - 1f
        assertTrue(clip.top <= viewport.top && clip.top >= needTop)
        // 元素压在顶栏下面的那截（500..600）正在被框扫过：框的上沿在两者之间
        assertTrue(clip.top < viewport.top && clip.top > element.top - 1f)
    }

    @Test
    fun `元素整块都露着时框一开始就包住元素`() = runTest {
        val inside = Rect(300f, 900f, 440f, 1200f)
        val f = motionAt(0f, 0f).computeFrame(geometry, inside, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
        val clip = assertNotNull(morphSheetClip(viewport, inside, f))
        assertTrue(contains(clip, inside))
    }

    // ── 圆角曲线：元素是圆弧时从圆弧起步，终态是 miuix 平滑圆角 ──

    @Test
    fun `圆角曲线从元素那一端过渡到平滑圆角`() = runTest {
        val start = motionAt(0f, 0f).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner, elementSmooth = 0f)
        assertTrue(near(start.smoothness, 0f))
        val smoothStart = motionAt(0f, 0f).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner, elementSmooth = 1f)
        assertTrue(near(smoothStart.smoothness, 1f))
        val end = motionAt(1f, 1f).computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner, elementSmooth = 0f)
        assertTrue(near(end.smoothness, 1f))
    }

    // ── 共享的课名：两份换手时透明度之和恒为 1 ──

    @Test
    fun `课名两份换手，开头全是元素那份，结尾全是标题那份`() {
        assertTrue(near(sharedTitleSwap(0f), 0f))
        assertTrue(near(sharedTitleSwap(1f), 1f))
        var last = 0f
        for (i in 0..100) {
            val w = sharedTitleSwap(i / 100f)
            assertTrue(w in 0f..1f && w >= last)
            last = w
        }
    }

    /** 起点 / 终点那一帧（缩放 1、中心就是这一行在 root 里的墨迹中心）：画出来的字必须正好盖在真 Text 上。 */
    @Test
    fun sharedTextLandsOnTheRealTextAtRest() {
        // 这一行字在课格 / 色块里的位置（root 坐标），以及墨迹在排版自己坐标里的范围
        val nodeInRoot = Offset(72f, 40f)
        val inkLocal = Rect(0f, 4f, 180f, 52f)
        val inkInRoot = inkLocal.translate(nodeInRoot)
        val origin = sharedTextOrigin(inkLocal.center, inkInRoot.center, 1f, 1f)
        // drawText 从排版原点画起：原点就该是这一行在 root 里的位置
        assertEquals(nodeInRoot.x, origin.x, 0.001f)
        assertEquals(nodeInRoot.y, origin.y, 0.001f)
    }

    /** 缩放途中：墨迹中心始终落在指定的中心上，不随缩放漂移。 */
    @Test
    fun sharedTextInkCenterStaysPinnedWhileScaling() {
        val inkLocal = Rect(2f, 6f, 120f, 40f)
        val at = Offset(300f, 500f)
        for (k in listOf(0.5f, 1f, 1.7f)) {
            val origin = sharedTextOrigin(inkLocal.center, at, k, k * 0.9f)
            assertEquals(at.x, origin.x + inkLocal.center.x * k, 0.001f)
            assertEquals(at.y, origin.y + inkLocal.center.y * k * 0.9f, 0.001f)
        }
    }

    // ── 跟手返回：手势拖动时沿收起的路往元素那边走一截 ──

    @Test
    fun `跟手返回拖到底时进度退到 1 − Reach，色块在元素和终态之间`() = runTest {
        val motion = motionAt(1f, 1f).apply { back = 1f }
        val f = motion.computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
        assertTrue(near(f.progress, 1f - PredictiveBackReach))
        assertTrue(f.block.width < geometry.header.width && f.block.width > element.width)
        // 松手取消（back 回 0）就回到终态
        motion.back = 0f
        val g = motion.computeFrame(geometry, element, elementCorner, ElementTransform.Identity, sheetCorner, headerCorner)
        assertTrue(near(g.block, geometry.header))
    }

    @Test
    fun `滑入的弹层跟手返回时往下滑一截`() = runTest {
        val motion = MorphSheetMotion().apply {
            mode = MorphSheetMode.Slide
            slide.snapTo(1f)
            back = 0.5f
        }
        val f = motion.computeFrame(geometry, null, 0f, ElementTransform.Identity, sheetCorner, headerCorner)
        val expected = geometry.sheet.top + PredictiveBackReach * 0.5f * geometry.sheet.height
        assertTrue(near(f.sheet.top, expected))
    }

    // ── 没有色块：元素长成整张弹层 ──

    private val plain = MorphSheetGeometry(
        sheet = Rect(0f, 1500f, 1080f, 2400f),
        header = Rect(0f, 1500f, 1080f, 2400f),
        host = Size(1080f, 2400f),
    )

    @Test
    fun `没有色块时起点是元素（上下圆角各按元素的），终点是整张弹层（下沿直角）`() = runTest {
        val top = 36f
        val bottom = 0f
        val start = motionAt(0f, 0f).computeFrame(
            plain, element, top, ElementTransform.Identity, sheetCorner, sheetCorner,
            elementBottomCorner = bottom, headerBottomCorner = 0f,
        )
        assertTrue(near(start.block, element))
        assertTrue(near(start.blockRadius, top) && near(start.blockBottomRadius, bottom))
        assertTrue(near(start.sheetTopRadius, top) && near(start.sheetBottomRadius, bottom))
        val end = motionAt(1f, 1f).computeFrame(
            plain, element, top, ElementTransform.Identity, sheetCorner, sheetCorner,
            elementBottomCorner = bottom, headerBottomCorner = 0f,
        )
        assertTrue(near(end.block, plain.sheet) && near(end.sheet, plain.sheet))
        assertTrue(near(end.blockRadius, sheetCorner) && near(end.blockBottomRadius, 0f))
    }
}
