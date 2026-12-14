package com.xjtu.toolbox.schedule

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 冲突课程格子的横划守卫（#724）：这一格的日程划到头，剩下的位移不许再冒到外层切周去。
 *
 * 判据都在纯函数 [horizontalSwipeOverflows] 上，守卫本身只负责按阶段转发——
 * 所以这里既验证判据的两个方向，也验证守卫在「还能翻 / 已到头」两态下真的让开或吞掉。
 */
class HorizontalSwipeGuardTest {

    @Test
    fun `LTR 下还能往这个方向翻时不越界`() {
        // 正位移 = 想看上一页：还能往回翻就不算越界
        assertFalse(horizontalSwipeOverflows(1f, canForward = false, canBackward = true))
        // 负位移 = 想看下一页
        assertFalse(horizontalSwipeOverflows(-1f, canForward = true, canBackward = false))
    }

    @Test
    fun `LTR 下翻到头就认定越界`() {
        assertTrue(horizontalSwipeOverflows(-1f, canForward = false, canBackward = true))
        assertTrue(horizontalSwipeOverflows(1f, canForward = true, canBackward = false))
        // 两头都到头（单张的格子）两个方向都算越界
        assertTrue(horizontalSwipeOverflows(1f, canForward = false, canBackward = false))
        assertTrue(horizontalSwipeOverflows(-1f, canForward = false, canBackward = false))
    }

    /**
     * RTL 不许按 LTR 写死：镜像排版下正位移指的是「往后一页」。
     * 写错的症状是首页 / 末页那一张永远划不动（审查在 #764 上抓到的那条）。
     */
    @Test
    fun `RTL 下方向是镜像的、首页和末页都不会卡住`() {
        val rtl = LayoutDirection.Rtl
        // 末页：不能往后翻，正位移（往结束边）就该判越界并吞下来
        assertTrue(horizontalSwipeOverflows(1f, canForward = false, canBackward = true, direction = rtl))
        // 末页：负位移是往回翻，还能翻 ⇒ 让开
        assertFalse(horizontalSwipeOverflows(-1f, canForward = false, canBackward = true, direction = rtl))
        // 首页：不能往回翻，负位移就该判越界
        assertTrue(horizontalSwipeOverflows(-1f, canForward = true, canBackward = false, direction = rtl))
        // 首页：正位移是往后翻，还能翻 ⇒ 让开
        assertFalse(horizontalSwipeOverflows(1f, canForward = true, canBackward = false, direction = rtl))
    }

    @Test
    fun `还能翻的时候 pre 阶段一个像素都不拿`() {
        val guard = HorizontalSwipeGuard(canForward = { true }, canBackward = { true })
        assertEquals(Offset.Zero, guard.onPreScroll(Offset(-30f, 0f), NestedScrollSource.UserInput))
        assertEquals(Offset.Zero, guard.onPreScroll(Offset(30f, 0f), NestedScrollSource.UserInput))
    }

    @Test
    fun `翻到头时 pre 阶段把横向位移收下来、纵向不碰`() {
        val guard = HorizontalSwipeGuard(canForward = { false }, canBackward = { false })
        // 只吞横向：同一事件里的纵向位移仍要往下走，页面还得能上下滚
        val consumed = guard.onPreScroll(Offset(-12f, 34f), NestedScrollSource.UserInput)
        assertEquals(-12f, consumed.x)
        assertEquals(0f, consumed.y)
    }

    @Test
    fun `RTL 下守卫也让末页的往后一划被吞掉`() {
        // 末页：canForward = false，RTL 里正位移就是「往后」
        val guard = HorizontalSwipeGuard(
            canForward = { false },
            canBackward = { true },
            layoutDirection = { LayoutDirection.Rtl },
        )
        assertEquals(20f, guard.onPreScroll(Offset(20f, 0f), NestedScrollSource.UserInput).x)
        // 反向还能翻 ⇒ 放行
        assertEquals(Offset.Zero, guard.onPreScroll(Offset(-20f, 0f), NestedScrollSource.UserInput))
    }

    @Test
    fun `内层吃剩的横向余额一律不往上冒`() = runTest {
        val guard = HorizontalSwipeGuard(canForward = { true }, canBackward = { true })
        // post 阶段不看还能不能翻：内层已经处理完，剩下的余额不该再落到外层
        val rest = guard.onPostScroll(Offset(-40f, 0f), Offset(-5f, 0f), NestedScrollSource.UserInput)
        assertEquals(-5f, rest.x)
        assertEquals(0f, rest.y)
    }

    @Test
    fun `松手那一下的惯性也被拦住`() = runTest {
        val guard = HorizontalSwipeGuard(canForward = { false }, canBackward = { true })
        // 还能往回翻：这一下的惯性让给内层，自己不抢
        assertEquals(0f, guard.onPreFling(Velocity(800f, 0f)).x)
        // 往前翻已经到底：这一下的惯性不许把课表甩到下一周
        assertEquals(-800f, guard.onPreFling(Velocity(-800f, 0f)).x)
        // 内层吃剩的余额一律不往上冒
        assertEquals(-900f, guard.onPostFling(Velocity.Zero, Velocity(-900f, 0f)).x)
    }
}
