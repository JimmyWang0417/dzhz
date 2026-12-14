package com.xjtu.toolbox.home

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * 拖动卡片时的「流式重排」：一组里的卡片有先后顺序，被拖的那张插到哪个次序上，其余的就按顺序
 * 依次补位——拖过去时旁边的卡片一张接一张挪开，原来的位置也立刻被后面的填上，不留空格、不凭空
 * 多出空行（系统桌面排图标就是这个逻辑）。
 *
 * 模型层原有的 `moveTile` 是「把撞上的卡片整行往下推」：手指掠过时要么没人动，要么整行跳下去
 * 一格、原地留一个洞，所以看着是死的。这里只在网格模式、且两组里都是整格尺寸时接手；
 * 自由摆放模式仍走原来的 `moveTile`。
 */

/**
 * 按给定次序把卡片排进网格：每张放到「从上到下、从左到右」第一个放得下的空位。
 * 前面留下的小空当后面的小卡片会补进去，所以排出来没有能填而没填的洞。
 */
internal fun packInOrder(tiles: List<HomeTile>): List<HomeTile> {
    val taken = ArrayList<BooleanArray>()
    fun free(x: Int, y: Int, w: Int, h: Int): Boolean {
        for (row in y until y + h) {
            val cells = taken.getOrNull(row) ?: continue
            for (col in x until x + w) if (cells[col]) return false
        }
        return true
    }
    return tiles.map { tile ->
        val w = tile.w.roundToInt().coerceIn(1, HomeGridMath.COLUMNS)
        val h = tile.h.roundToInt().coerceAtLeast(1)
        var y = 0
        var x = -1
        while (x < 0) {
            x = (0..HomeGridMath.COLUMNS - w).firstOrNull { free(it, y, w, h) } ?: -1
            if (x < 0) y++
        }
        while (taken.size < y + h) taken += BooleanArray(HomeGridMath.COLUMNS)
        for (row in y until y + h) for (col in x until x + w) taken[row][col] = true
        tile.copy(x = x.toFloat(), y = y.toFloat())
    }
}

private fun List<HomeTile>.inReadingOrder(): List<HomeTile> = sortedWith(compareBy({ it.y }, { it.x }))

private fun HomeTile.wholeCells(): Boolean =
    abs(w - w.roundToInt()) < 0.01f && abs(h - h.roundToInt()) < 0.01f

/**
 * 把 [tileId] 插进 [toGroupId] 里离 ([centerX], [centerY])（被拖卡片的中心，格坐标）最近的那个次序，
 * 两组都按次序重排。逐个试每个插入位、看排完后这张卡落在哪，取离手指最近的——所以手指每越过
 * 一张卡片，次序就变一位，后面的卡片跟着挪一位。
 *
 * 有非整格尺寸的卡片（自由摆放留下的）时返回 null，调用方退回原来的摆法。
 */
internal fun HomeLayout.flowMove(tileId: String, toGroupId: String, centerX: Float, centerY: Float): HomeLayout? {
    val (from, tile) = locate(tileId) ?: return null
    val target = group(toGroupId) ?: return null
    if (!(from.tiles + target.tiles).all { it.wholeCells() }) return null

    val others = target.tiles.filter { it.id != tileId }.inReadingOrder()
    var best: List<HomeTile>? = null
    var bestDistance = Float.MAX_VALUE
    for (index in 0..others.size) {
        val packed = packInOrder(others.subList(0, index) + tile + others.subList(index, others.size))
        val placed = packed[index]
        val dx = placed.x + placed.w / 2f - centerX
        val dy = placed.y + placed.h / 2f - centerY
        val distance = dx * dx + dy * dy
        if (distance < bestDistance) {
            bestDistance = distance
            best = packed
        }
    }
    val placedTarget = best ?: return null
    return copy(
        groups = groups.map { group ->
            when (group.id) {
                target.id -> group.copy(tiles = placedTarget)
                // 跨组：原来那一组少了它，后面的照样依次补上
                from.id -> group.copy(tiles = packInOrder(group.tiles.filter { it.id != tileId }.inReadingOrder()))
                else -> group
            }
        },
    )
}

/**
 * 拖动中 / 松手时把被拖的卡片摆进 [toGroupId]：网格模式优先流式重排，不适用时退回模型层的 `moveTile`。
 * [cell] 是被拖卡片左上角的格坐标，[size] 是它的尺寸（格）。
 */
internal fun HomeLayout.placeDragged(
    tileId: String,
    toGroupId: String,
    cell: Offset,
    size: Offset,
    grid: Boolean,
    snapTolerance: Float,
    rowBudget: Map<String, Float>?,
): HomeLayout =
    (if (grid) flowMove(tileId, toGroupId, cell.x + size.x / 2f, cell.y + size.y / 2f) else null)
        ?: moveTile(tileId, toGroupId, cell.x, cell.y, grid, snapTolerance, rowBudget)
