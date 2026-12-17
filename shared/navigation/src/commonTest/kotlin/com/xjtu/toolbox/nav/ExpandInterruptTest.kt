package com.xjtu.toolbox.nav

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 卡片的收起还没落地就被别的去处顶掉：这次转场当场收尾，返回途中那一页不再画，也不重演。 */
class ExpandInterruptTest {
    private val full = Size(1080f, 2400f)
    private val detail = AppRoute.PluginDetail("demo")

    @BeforeTest
    @AfterTest
    fun reset() = ExpandOrigins.clear()

    /** 从插件列表的卡片打开详情（卡片 → 整页），返回它的起点。 */
    private fun openDetailFromCard(): ExpandOrigins.Origin {
        val origin = ExpandOrigins.Origin(Rect(48f, 600f, 1032f, 840f), 48f, snapshot = {})
        ExpandOrigins.arm(detail.id, origin)
        ExpandOrigins.onPush(detail, aboveRoot = false)
        assertSame(origin, ExpandOrigins.originOf(AppRoute.PluginDetail::class))
        return origin
    }

    private fun reportPop(origin: ExpandOrigins.Origin, progress: Float) =
        ExpandOrigins.report(origin, progress, full, popping = true, running = true, held = false)

    @Test
    fun anotherPageTakingOverEndsTheCollapseInFlight() {
        val origin = openDetailFromCard()
        assertEquals(ExpandOrigins.Frame.Draw, reportPop(origin, 0.5f))

        // 收起还没落地，另一页（它自己也是从卡片打开的）开始退场，顶掉了这次转场
        val other = ExpandOrigins.Origin(Rect(0f, 0f, 300f, 300f), 24f, snapshot = {})
        reportPop(other, 0.9f)
        assertSame(other, ExpandOrigins.contentTransition.value?.origin)

        // 详情页剩下的几帧不再画，也不会顶回来从全屏再缩一遍
        assertEquals(ExpandOrigins.Frame.Hide, reportPop(origin, 0.4f))
        assertSame(other, ExpandOrigins.contentTransition.value?.origin)
    }

    @Test
    fun switchingTabEndsTheCollapseInFlight() {
        val origin = openDetailFromCard()
        reportPop(origin, 0.3f)

        ExpandOrigins.clear()

        assertNull(ExpandOrigins.contentTransition.value)
        assertEquals(ExpandOrigins.Frame.Hide, reportPop(origin, 0.2f))
    }

    @Test
    fun poppingThePageThatIsOpeningReversesIt() {
        val origin = openDetailFromCard()
        ExpandOrigins.report(origin, 0.4f, full, popping = false, running = true, held = false)
        val opening = assertNotNull(ExpandOrigins.contentTransition.value)

        // 打开到一半就返回：同一个起点倒着走，弹簧接着用
        assertEquals(ExpandOrigins.Frame.Draw, reportPop(origin, 0.4f))
        val popping = assertNotNull(ExpandOrigins.contentTransition.value)
        assertSame(opening.motion, popping.motion)
    }

    @Test
    fun pageTakingOverStartsFromWhereItWasReceding() {
        // 详情页刚开始往卡片上收，底下那页（自己也是从卡片打开的）正被它压着往后退
        val origin = openDetailFromCard()
        reportPop(origin, 0.9f)

        // 这时又返回：底下那页开始缩回它的卡片，起步就是退着的大小，不先跳回全屏再收
        val below = ExpandOrigins.Origin(Rect(0f, 0f, 300f, 300f), 24f, snapshot = {})
        reportPop(below, 0.99f)
        val window = assertNotNull(ExpandOrigins.contentTransition.value).window
        assertTrue(window.width < full.width - 1f, "起步宽度 ${window.width} 应小于全屏 ${full.width}")
    }
}
