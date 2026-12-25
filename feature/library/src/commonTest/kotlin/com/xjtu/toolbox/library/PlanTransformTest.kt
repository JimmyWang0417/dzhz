package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanTransformTest {

    private fun assertNear(expected: Float, actual: Float, eps: Float = 0.5f) {
        assertTrue(abs(expected - actual) <= eps, "期望 $expected，实际 $actual（允许误差 $eps）")
    }

    @Test
    fun unzoomedRotationRefitsHomeToNewViewport() {
        val t = PlanTransform()
        val home = Rect(0f, 0f, 1000f, 600f)
        t.bind("area-1", 1000, 600, home)
        t.updateViewport(IntSize(400, 300))

        assertTrue(t.ready)
        assertFalse(t.zoomedIn)
        assertNear(0.4f, t.scale, 1e-4f)
        assertNear(500f, t.viewCenterInImage.x)
        assertNear(300f, t.viewCenterInImage.y)

        // 切到横屏更大视口：未放大过，应该自动按新视口重新铺满居中
        t.updateViewport(IntSize(800, 480))
        assertFalse(t.zoomedIn)
        assertNear(0.8f, t.scale, 1e-4f)
        assertNear(500f, t.viewCenterInImage.x)
        assertNear(300f, t.viewCenterInImage.y)
    }

    @Test
    fun zoomedRotationPreservesImageCenterAndPhysicalScale() {
        val t = PlanTransform()
        val home = Rect(0f, 0f, 1000f, 600f)
        t.bind("area-1", 1000, 600, home)
        t.updateViewport(IntSize(400, 300))

        // 在竖屏下放大 3 倍，并平移到图像中心点 (620, 260)
        t.zoomAround(t.homeScale * 3f, Offset(200f, 150f))
        val targetCenter = Offset(620f, 260f)
        t.offsetX = 200f - targetCenter.x * t.scale
        t.offsetY = 150f - targetCenter.y * t.scale
        t.clamp()

        val beforeScale = t.scale
        val beforeCenter = t.viewCenterInImage
        assertTrue(t.zoomedIn)

        // 切到横屏视口（仍放不下 1.2f 缩放后的整图）：物理缩放比和视野中心都应保持不变
        t.updateViewport(IntSize(760, 400))
        assertTrue(t.zoomedIn)
        assertNear(beforeScale, t.scale, 1e-4f)
        assertNear(beforeCenter.x, t.viewCenterInImage.x)
        assertNear(beforeCenter.y, t.viewCenterInImage.y)

        // 再切回竖屏：同样保持视野不变
        t.updateViewport(IntSize(400, 300))
        assertNear(beforeScale, t.scale, 1e-4f)
        assertNear(beforeCenter.x, t.viewCenterInImage.x)
        assertNear(beforeCenter.y, t.viewCenterInImage.y)
    }

    @Test
    fun slightlyZoomedPortraitSettlesToHomeWhenLandscapeFitsWholeImage() {
        val t = PlanTransform()
        val home = Rect(0f, 0f, 1000f, 600f)
        t.bind("area-1", 1000, 600, home)
        t.updateViewport(IntSize(400, 300)) // homeScale = 0.4

        // 竖屏轻微放大到 0.6
        t.zoomAround(0.6f, Offset(200f, 150f))
        assertTrue(t.zoomedIn)

        // 横屏后新 homeScale = 0.8 >= 0.6，整图已经直接放得下，应平滑归位到全览居中
        t.updateViewport(IntSize(800, 480))
        assertFalse(t.zoomedIn)
        assertNear(0.8f, t.scale, 1e-4f)
        assertNear(500f, t.viewCenterInImage.x)
        assertNear(300f, t.viewCenterInImage.y)
    }

    @Test
    fun bindSameImageDoesNotResetButNewImageResets() {
        val t = PlanTransform()
        val home = Rect(0f, 0f, 1000f, 600f)
        val imgA = Any()
        val imgB = Any()

        t.updateViewport(IntSize(400, 300))
        t.bind(imgA, 1000, 600, home)
        t.zoomAround(t.homeScale * 2.5f, Offset(200f, 150f))
        val zoomedScale = t.scale

        // 同一张图重复 bind（例如横竖屏组件重组）不重置视野
        t.bind(imgA, 1000, 600, home)
        assertEquals(zoomedScale, t.scale)

        // 切换新区域图片时重置为默认全览
        t.bind(imgB, 1000, 600, home)
        assertFalse(t.zoomedIn)
        assertNear(0.4f, t.scale, 1e-4f)
    }

    @Test
    fun bottomOverlayShrinksFitAndLetsLastRowBeDraggedAboveIt() {
        val t = PlanTransform()
        // 竖长的一片：400 × 1000，视口 400 × 800，底下浮层盖住 200
        val home = Rect(0f, 0f, 400f, 1000f)
        t.bind("area-1", 400, 1000, home)
        t.updateViewport(IntSize(400, 800))
        t.updateInsets(top = 0, bottom = 200)

        // 未放大：整片框在可见区（600 高）里，下沿不进浮层
        assertNear(0.6f, t.scale, 1e-4f)
        assertTrue(t.toScreen(Offset(200f, 1000f)).y <= 600.5f, "图的下沿应在浮层上沿之上")

        // 放大后拖到最底：最后一排（y=990）要能露在浮层上面
        t.zoomAround(t.homeScale * 3f, Offset(200f, 300f))
        t.offsetY = -1e6f
        t.clamp()
        assertNear(600f, t.toScreen(Offset(200f, 1000f)).y)
        assertTrue(t.toScreen(Offset(200f, 990f)).y < 600f)
    }

    @Test
    fun overlayAppearingAtHomeRefitsButKeepsZoomedView() {
        val t = PlanTransform()
        t.bind("area-1", 1000, 600, Rect(0f, 0f, 1000f, 600f))
        t.updateViewport(IntSize(400, 800))
        val before = t.scale
        t.updateInsets(top = 0, bottom = 300)
        assertFalse(t.zoomedIn)
        assertNear(before, t.scale, 1e-4f) // 宽度受限，缩放不变，只是在可见区里居中
        assertNear(250f, t.toScreen(Offset(500f, 300f)).y)

        t.zoomAround(t.homeScale * 3f, Offset(200f, 250f))
        val zoomed = t.scale
        val center = t.viewCenterInImage
        t.updateInsets(top = 0, bottom = 100)
        assertNear(zoomed, t.scale, 1e-4f)
        assertTrue(abs(center.x - t.viewCenterInImage.x) < 1f, "放大时浮层变化不挪横向视野")
    }

    @Test
    fun gapKeepsLastRowOffTheOverlayEdge() {
        val t = PlanTransform()
        t.bind("area-1", 400, 1000, Rect(0f, 0f, 400f, 1000f))
        t.updateViewport(IntSize(400, 800))
        t.updateInsets(top = 0, bottom = 200, gap = 30)
        t.zoomAround(t.homeScale * 3f, Offset(200f, 300f))
        t.offsetY = -1e6f
        t.clamp()
        // 图的下沿停在浮层上沿再往上 30 处
        assertNear(570f, t.toScreen(Offset(200f, 1000f)).y)
    }

    @Test
    fun quarterTurnSpinsContinuouslyAroundViewCenter() {
        val t = PlanTransform()
        val home = Rect(0f, 0f, 1000f, 400f)
        t.bind("a", 1000, 400, home, quarterTurns = 0)
        t.updateViewport(IntSize(400, 800))
        t.zoomAround(t.homeScale * 3f, Offset(200f, 400f))
        val center = t.viewCenterInImage
        val probe = Offset(center.x + 50f, center.y)
        val before = t.toScreen(probe)

        // 换朝向：离散态立刻是终点，画面从起点开始连续转
        t.bind("a", 1000, 400, home, quarterTurns = 1)
        val sp = t.spin!!
        t.spinProgress = 0f
        assertNear(before.x, t.toScreen(probe).x)
        assertNear(before.y, t.toScreen(probe).y)

        // 一半：转了 45°，中心那一点钉在轴心上不动
        t.spinProgress = 0.5f
        val pivot = t.toScreen(t.viewCenterInImage)
        assertNear(200f, pivot.x, 1f)
        val mid = t.toScreen(probe) - pivot
        assertNear(mid.x, mid.y, 1f) // 45° 方向上 x、y 等长
        // 映射可逆：点哪里就是哪里
        val back = t.toImage(t.toScreen(probe))
        assertNear(probe.x, back.x)
        assertNear(probe.y, back.y)

        // 结束：交还离散态，和过渡终点一致
        t.spinProgress = 1f
        val end = t.toScreen(probe)
        t.endSpin(sp)
        assertNear(end.x, t.toScreen(probe).x)
        assertNear(end.y, t.toScreen(probe).y)
    }

    private fun freeTurn(degrees: Float): Pair<PlanTransform, Int> {
        val t = PlanTransform()
        t.bind("a", 1000, 400, Rect(0f, 0f, 1000f, 400f))
        t.updateViewport(IntSize(400, 800))
        t.zoomAround(t.homeScale * 2f, Offset(200f, 400f))
        t.beginFreeRotation()
        // 分几帧转，跟手指一样
        repeat(4) { t.freeGesture(Offset(200f, 400f), 1f, degrees / 4, Offset.Zero) }
        return t to t.endFreeRotation()
    }

    @Test
    fun freeRotationSnapsToNearestQuarter() {
        assertEquals(1, freeTurn(100f).second)
        assertEquals(2, freeTurn(200f).second)
        assertEquals(-1, freeTurn(-80f).second)
        assertEquals(0, freeTurn(30f).second)
        assertEquals(0, freeTurn(-40f).second)
    }

    @Test
    fun freeRotationKeepsWhatIsUnderTheFingersThenSpinsHome() {
        val t = PlanTransform()
        t.bind("a", 1000, 400, Rect(0f, 0f, 1000f, 400f))
        t.updateViewport(IntSize(400, 800))
        t.zoomAround(t.homeScale * 2f, Offset(200f, 400f))
        val c = Offset(150f, 300f)
        val under = t.toImage(c)
        t.beginFreeRotation()
        t.freeGesture(c, 1f, 37f, Offset.Zero)
        // 绕质心转：手指下的那一点不动
        assertNear(c.x, t.toScreen(under).x)
        assertNear(c.y, t.toScreen(under).y)
        val atRelease = t.toScreen(Offset(500f, 200f))
        t.endFreeRotation()
        // 松手那一帧和自由旋转的最后一帧一致，之后由过渡转到 90° 的整数倍
        t.spinProgress = 0f
        assertNear(atRelease.x, t.toScreen(Offset(500f, 200f)).x)
        assertNear(atRelease.y, t.toScreen(Offset(500f, 200f)).y)
        assertEquals(0, t.quarterTurns)
    }

    /** #1252：图刚好铺满可见区时，拖动的上下限因为舍入颠倒，缩放、拖动都会闪退。 */
    @Test
    fun exactFitDoesNotCrashOnRounding() {
        val t = PlanTransform()
        t.bind("area", 1080, 2400, Rect(47f, 57f, 560f, 1963f), clipToHome = true)
        t.updateViewport(IntSize(1080, 2400))
        t.updateInsets(top = 120, bottom = 160, gap = 48)
        t.zoomAround(t.homeScale * 0.5f, Offset(540f, 1200f))
        assertNear(107.4712f, t.offsetY, 0.01f)
    }
}
