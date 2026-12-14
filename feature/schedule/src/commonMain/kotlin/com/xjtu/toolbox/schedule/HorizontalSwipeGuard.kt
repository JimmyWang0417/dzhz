package com.xjtu.toolbox.schedule

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity

/**
 * 横向位移 [dx] 是不是已经越过了内层翻页器的边界（true = 外层得把它吃下来）。
 *
 * 约定与 Compose 的滚动量一致：`dx > 0` 是把内容往「起始边」方向推，`dx < 0` 是往「结束边」。
 * 哪一边算「还能往回翻」取决于排版方向，**不能按 LTR 写死**：
 *
 * - LTR：`dx > 0` 手指右滑、想看上一页 ⇒ 看 [canBackward]；`dx < 0` 看 [canForward]。
 * - RTL：左右是镜像的，`dx > 0` 已经把内容推过了起始边，那正是「往下一页去」的方向
 *   ⇒ 看 [canForward]；`dx < 0` 看 [canBackward]。
 *
 * 写反的后果不对等：LTR 下写错只是该放行时拦了一下（还能忍），
 * 但 RTL 下写死成 LTR 会让**首页/末页那一张永远划不动**（#724 的审查就抓到了这一条）。
 */
internal fun horizontalSwipeOverflows(
    dx: Float,
    canForward: Boolean,
    canBackward: Boolean,
    direction: LayoutDirection = LayoutDirection.Ltr,
): Boolean {
    val towardsStart = dx > 0f
    return when (direction) {
        LayoutDirection.Ltr -> if (towardsStart) !canBackward else !canForward
        LayoutDirection.Rtl -> if (towardsStart) !canForward else !canBackward
    }
}

/**
 * 只认横向的嵌套滚动连接：内层翻页器吃剩的横向位移由这一层收下，不再传给外面的翻页器。
 *
 * 为什么要它：周视图里一格塞着几门同时间的课时，那一格自己是一个横向翻页器（`FlippableCourseCell`），
 * 外面还套着横滑切周的翻页器。翻到这一格的最后一张还继续划，内层已经滚不动了，
 * 没被吃掉的位移就一路冒到外层——**划的是这一格的日程，动的却是整张课表**（#724）。
 *
 * 判据是「内层还能不能往这个方向翻」：还能翻就让开（pre 阶段返回 0，位移照常进内层，
 * 自己翻页一点不受影响）；已经到头就吞下来，外层一个像素都收不到。纵向一律不碰。
 *
 * 两个阶段都要拦：pre 阶段是外层先吃（不拦的话外层在拖动一开始就把量拿走了），
 * post 阶段是内层吃剩的余额。惯性（fling）同理，`onPostFling` 把剩下的全收掉，
 * 否则松手那一下仍会把课表甩到隔壁周。
 *
 * [direction] 由调用方从 `LocalLayoutDirection` 读进来（见 [layoutDirection]）。
 */
internal class HorizontalSwipeGuard(
    private val canForward: () -> Boolean,
    private val canBackward: () -> Boolean,
    private val layoutDirection: () -> LayoutDirection = { LayoutDirection.Ltr },
) : NestedScrollConnection {

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val dx = available.x
        if (dx == 0f) return Offset.Zero
        return if (horizontalSwipeOverflows(dx, canForward(), canBackward(), layoutDirection())) {
            Offset(dx, 0f)
        } else {
            Offset.Zero
        }
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.x == 0f) Offset.Zero else Offset(available.x, 0f)

    override suspend fun onPreFling(available: Velocity): Velocity {
        val vx = available.x
        if (vx == 0f) return Velocity.Zero
        return if (horizontalSwipeOverflows(vx, canForward(), canBackward(), layoutDirection())) {
            Velocity(vx, 0f)
        } else {
            Velocity.Zero
        }
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.x == 0f) Velocity.Zero else Velocity(available.x, 0f)
}
