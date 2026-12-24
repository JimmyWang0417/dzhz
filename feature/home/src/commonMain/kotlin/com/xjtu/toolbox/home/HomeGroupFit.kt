package com.xjtu.toolbox.home

/** 入口过滤后再补位。按格计算，单列与双列共用，实际像素尺寸由看板随窗口宽度换算。 */
internal fun HomeLayout.fitVisibleGroups(): HomeLayout = copy(groups = groups.map { group ->
    if (group.tiles.isEmpty()) group else group.copy(tiles = fitTiles(group.tiles))
})

private fun fitTiles(tiles: List<HomeTile>): List<HomeTile> {
    // 旧版自由摆放允许小数坐标，不能按整格重新解释。
    if (tiles.any { it != HomeGridMath.clampToBoard(it, grid = true) }) return tiles
    val columns = HomeGridMath.COLUMNS
    val fitted = HomeGridMath.compactEmptyRows(tiles).toMutableList()
    val bottom = HomeGridMath.contentBottom(fitted)
    fun full() = fitted.sumOf { it.area.toInt() } == columns * bottom.toInt()
    if (full()) return fitted

    // 先补同一行，再向下延伸。这样图书馆旁的教师主页可以同时补宽、补高，
    // 学业进度两侧的窄卡则只会长高，不会挤走已有卡片。
    for (horizontal in listOf(true, false)) {
        for (i in fitted.indices) {
            var tile = fitted[i]
            while (true) {
                val next = if (horizontal) tile.copy(w = tile.w + 1) else tile.copy(h = tile.h + 1)
                if (next.x + next.w > columns || next.y + next.h > bottom ||
                    next.h > HomeGridMath.MAX_SPAN || !HomeGridMath.isFree(next, fitted)
                ) break
                tile = next
            }
            fitted[i] = tile
        }
    }
    if (full()) return fitted

    // 左侧缺块或有不规则空洞时，按阅读顺序换行。保留每张卡的最小宽高，
    // 避免把显示二维码的付款码等大卡压成一格。
    val ordered = tiles.sortedWith(compareBy({ it.y }, { it.x }))
    val result = mutableListOf<HomeTile>()
    var y = 0f
    var start = 0
    while (start < ordered.size) {
        var end = start
        var remaining = columns
        while (end < ordered.size && ordered[end].w <= remaining) {
            remaining -= ordered[end++].w.toInt()
        }
        val row = ordered.subList(start, end)
        val height = row.maxOf { it.h }
        var x = 0f
        row.forEachIndexed { i, tile ->
            val extra = remaining / row.size + if (i < remaining % row.size) 1 else 0
            result += tile.copy(x = x, y = y, w = tile.w + extra, h = height)
            x += tile.w + extra
        }
        y += height
        start = end
    }
    return result
}
