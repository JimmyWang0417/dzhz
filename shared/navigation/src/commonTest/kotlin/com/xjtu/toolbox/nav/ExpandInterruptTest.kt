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

/** 卡片的收起还没落地时栈又变了：这次转场当场收尾，不追着离场的那一页，也不重演。 */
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
    fun poppingTheCardsPageEndsTheCollapseInFlight() {
        val origin = openDetailFromCard()
        // 详情页退出，收起演到一半
        ExpandOrigins.onPop(detail)
        assertEquals(ExpandOrigins.Frame.Draw, reportPop(origin, 0.5f))
        assertNotNull(ExpandOrigins.contentTransition.value)

        // 再按一次返回：卡片所在的插件页也退了
        ExpandOrigins.onPop(AppRoute.Plugins)

        assertNull(ExpandOrigins.contentTransition.value)
        // 详情页剩下的几帧不再画，也不会从全屏再缩一遍
        assertEquals(ExpandOrigins.Frame.Hide, reportPop(origin, 0.4f))
        assertNull(ExpandOrigins.contentTransition.value)
    }

    @Test
    fun switchingTabEndsTheCollapseInFlight() {
        val origin = openDetailFromCard()
        ExpandOrigins.onPop(detail)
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

        // 打开到一半就返回：退的就是这一页，不收尾，弹簧接着倒着走
        ExpandOrigins.onPop(detail)
        assertSame(opening, ExpandOrigins.contentTransition.value)
        assertEquals(ExpandOrigins.Frame.Draw, reportPop(origin, 0.4f))
        val popping = assertNotNull(ExpandOrigins.contentTransition.value)
        assertSame(opening.motion, popping.motion)
    }
}
