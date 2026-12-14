package com.xjtu.toolbox.library

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanAlignTest {
    private fun seat(id: String, cx: Float, cy: Float) = PlanSeat(id, cx - 10f, cy - 10f, 20f, 20f, PlanSeat.FREE)

    private fun map(vararg tables: PlanShape) = PlanMap(area = "t", w = 1000, h = 1000, tables = tables.toList())

    @Test
    fun jitteredRowAlongTableBecomesOneEvenLine() {
        // 一张 120×30 的横桌（略歪 2°），上边四个座位高低差几像素、间距不均
        val table = PlanShape(r = listOf(200f, 200f, 120f, 30f, 2f))
        val seats = listOf(seat("A1", 152f, 171f), seat("A2", 181f, 174f), seat("A3", 213f, 169f), seat("A4", 247f, 172f))
        val out = PlanAlign.align(map(table), seats, 20f)
        val ys = out.seats.map { it.center.y }
        assertTrue(ys.all { abs(it - ys[0]) < 0.01f }, "同一条边的座位落在一条线上：$ys")
        val xs = out.seats.map { it.center.x }.sorted()
        val gaps = xs.zipWithNext { a, b -> b - a }
        assertTrue(gaps.all { abs(it - gaps[0]) < 0.01f }, "间距拉成等距：$gaps")
        assertEquals(0f, out.map.tables[0].r!![4], "接近水平的桌子摆正")
    }

    @Test
    fun sameSizedTablesShareSizeAndRow() {
        val a = PlanShape(r = listOf(100f, 300f, 60f, 30f, 0f))
        val b = PlanShape(r = listOf(200f, 303f, 63f, 29f, 0f))
        val out = PlanAlign.align(map(a, b), listOf(seat("S", 600f, 600f)), 20f)
        val (ra, rb) = out.map.tables.map { it.r!! }
        assertEquals(ra[1], rb[1], "同一行的桌子中心对齐")
        assertEquals(ra[2], rb[2], "尺寸相近的统一大小")
        assertEquals(ra[3], rb[3])
    }

    @Test
    fun seatsNeverMoveFar() {
        // 两个座位都在桌子同一边但离得很开，规整不该把谁拉走超过 0.75 个座位边长
        val table = PlanShape(r = listOf(200f, 200f, 200f, 30f, 0f))
        val seats = listOf(seat("A", 110f, 172f), seat("B", 290f, 168f))
        val out = PlanAlign.align(map(table), seats, 20f)
        seats.zip(out.seats).forEach { (before, after) ->
            val d = kotlin.math.hypot(after.center.x - before.center.x, after.center.y - before.center.y)
            assertTrue(d <= 15f + 0.01f, "${before.seatId} 挪了 $d")
        }
    }

    @Test
    fun nearAxisRoomEdgesAreSquared() {
        val room = PlanAlign.squarePolygon(listOf(0f, 0f, 500f, 4f, 503f, 300f, 2f, 298f))
        assertEquals(room[1], room[3], "上边拉平")
        assertEquals(room[2], room[4], "右边拉直")
    }
}
