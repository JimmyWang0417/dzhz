package com.xjtu.toolbox.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeFlowReorderTest {
    private fun tile(id: String, x: Int, y: Int, w: Int = 1, h: Int = 1) =
        HomeTile(id = id, routeId = id, x = x.toFloat(), y = y.toFloat(), w = w.toFloat(), h = h.toFloat())

    private fun List<HomeTile>.at() = associate { it.id to (it.x.toInt() to it.y.toInt()) }

    @Test
    fun 按次序排满一行再换行() {
        val packed = packInOrder(listOf(tile("a", 0, 0, 2), tile("b", 0, 0), tile("c", 0, 0), tile("d", 0, 0, 2)))
        assertEquals(mapOf("a" to (0 to 0), "b" to (2 to 0), "c" to (3 to 0), "d" to (0 to 1)), packed.at())
    }

    @Test
    fun 后面的小卡片补进前面留下的空当() {
        // 2×2 占掉左上，接着的 2×1 排右上，再来的 1×1 补到 2×1 下面而不是另起一行
        val packed = packInOrder(listOf(tile("big", 0, 0, 2, 2), tile("wide", 0, 0, 2), tile("s", 0, 0)))
        assertEquals(mapOf("big" to (0 to 0), "wide" to (2 to 0), "s" to (2 to 1)), packed.at())
    }

    @Test
    fun 同组拖到前面_其余依次后挪_不留空格() {
        val group = HomeGroup(id = "g", tiles = listOf(tile("a", 0, 0), tile("b", 1, 0), tile("c", 2, 0), tile("d", 3, 0)))
        // 把 d 拖到 a 的位置上
        val moved = HomeLayout(listOf(group)).flowMove("d", "g", centerX = 0.5f, centerY = 0.5f)!!
        assertEquals(
            mapOf("d" to (0 to 0), "a" to (1 to 0), "b" to (2 to 0), "c" to (3 to 0)),
            moved.group("g")!!.tiles.at(),
        )
    }

    @Test
    fun 跨组拖走_原组补位_目标组插入() {
        val top = HomeGroup(id = "top", tiles = listOf(tile("a", 0, 0, 2), tile("b", 2, 0, 2)))
        val bottom = HomeGroup(id = "bottom", tiles = listOf(tile("x", 0, 0, 2), tile("y", 2, 0), tile("z", 3, 0)))
        // x 拖到上面一组的第二行左侧：上面一组本来满了，它排到下一行，不把别人挤出洞来
        val moved = HomeLayout(listOf(top, bottom)).flowMove("x", "top", centerX = 1f, centerY = 1.5f)!!
        assertEquals(mapOf("a" to (0 to 0), "b" to (2 to 0), "x" to (0 to 1)), moved.group("top")!!.tiles.at())
        assertEquals(mapOf("y" to (0 to 0), "z" to (1 to 0)), moved.group("bottom")!!.tiles.at())
    }

    @Test
    fun 有非整格尺寸时不接手() {
        val group = HomeGroup(
            id = "g",
            tiles = listOf(tile("a", 0, 0), HomeTile(id = "f", routeId = "f", x = 1f, y = 0f, w = 1.5f, h = 1f)),
        )
        assertNull(HomeLayout(listOf(group)).flowMove("a", "g", 2.5f, 0.5f))
    }
}
