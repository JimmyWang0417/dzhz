package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/**
 * 重绘图的排布压缩：照学校底图转过来的走廊、房间里的空地往往太宽，一屏装不下几张桌子。
 *
 * 沿横、纵两个方向各算一条分段线性的坐标映射：家具（桌、物件、座位、天井）占住的区间斜率为 1 原样平移，
 * 空带按两端是什么压窄——家具和家具之间、墙和墙之间最多 [GAP] 个座位宽，家具和墙之间最多 [WALL] 个座位宽
 * ，至少 [WALL_MIN] 个（底图里贴墙的撑开一点）。除此之外只压不撑；房间、墙、窗、桌、物件、座位、设施点全过同一套映射，相对位置和挨着谁都不变。
 *
 * 局限：一条空带只有横穿整张图都空着才压得动（左边房间这一行空、右边房间同一行有桌子，就压不了）。
 */
internal object PlanCompact {

    /** 家具与家具、墙与墙之间的空带最多留几个座位宽。 */
    const val GAP = 2f

    /** 家具离墙最多留几个座位宽。 */
    const val WALL = 1.2f

    /** 家具离墙至少留几个座位宽：底图里本来就贴着墙的撑开到这么宽。 */
    const val WALL_MIN = 0.5f

    class Result(val map: PlanMap, val seats: List<PlanSeat>)

    fun compact(map: PlanMap, seats: List<PlanSeat>, unit: Float): Result {
        if (unit <= 0f || seats.isEmpty()) return Result(map, seats)
        val solids = buildList {
            map.tables.forEach { add(it.outline()) }
            map.objects.forEach { add(it.outline()) }
            map.voids.forEach { v -> add(v.points()) }
            seats.forEach { s -> add(listOf(Offset(s.left, s.top), Offset(s.right, s.bottom))) }
        }.filter { it.isNotEmpty() }
        val walls = (map.rooms + map.walls).map { it.points() }
        val fx = axis(
            solids.map { pts -> pts.minOf { it.x } to pts.maxOf { it.x } },
            lines(walls, vertical = true),
            map.w.toFloat(), unit,
        )
        val fy = axis(
            solids.map { pts -> pts.minOf { it.y } to pts.maxOf { it.y } },
            lines(walls, vertical = false),
            map.h.toFloat(), unit,
        )
        fun pt(x: Float, y: Float) = listOf(fx(x), fy(y))
        fun flat(list: List<Float>) = list.chunked(2).filter { it.size == 2 }.flatMap { (x, y) -> pt(x, y) }
        fun shape(s: PlanShape) = when {
            s.r != null && s.r.size >= 2 -> PlanShape(r = listOf(fx(s.r[0]), fy(s.r[1])) + s.r.drop(2), k = s.k, label = s.label, socket = s.socket)
            s.p != null -> PlanShape(p = flat(s.p), k = s.k, label = s.label, socket = s.socket)
            s.a != null && s.a.size >= 2 -> PlanShape(a = listOf(fx(s.a[0]), fy(s.a[1])) + s.a.drop(2), k = s.k, label = s.label, socket = s.socket)
            else -> s
        }
        val out = PlanMap(
            area = map.area,
            w = ceil(fx(map.w.toFloat())).toInt(),
            h = ceil(fy(map.h.toFloat())).toInt(),
            socket = map.socket,
            rooms = map.rooms.map(::flat),
            walls = map.walls.map(::flat),
            windows = map.windows.map(::flat),
            voids = map.voids.map(::flat),
            tables = map.tables.map(::shape),
            objects = map.objects.map(::shape),
            pois = map.pois.map { p -> PlanPoi(p.k, fx(p.x), fy(p.y), p.dir, p.main, p.off, p.label) },
        )
        val movedSeats = seats.map { s ->
            val c = s.center
            s.copy(left = fx(c.x) - s.width / 2, top = fy(c.y) - s.height / 2)
        }
        return Result(out, movedSeats)
    }

    /** 垂直于这个轴的墙线位置（竖墙给横轴、横墙给纵轴）：房间轮廓和墙的直边。 */
    private fun lines(polys: List<List<Offset>>, vertical: Boolean): List<Float> = buildList {
        for (pts in polys) for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            if (vertical && abs(a.x - b.x) < 2f) add((a.x + b.x) / 2)
            if (!vertical && abs(a.y - b.y) < 2f) add((a.y + b.y) / 2)
        }
        // 房间多边形首尾那条边
        for (pts in polys) if (pts.size > 2) {
            val a = pts.last()
            val b = pts.first()
            if (vertical && abs(a.x - b.x) < 2f) add((a.x + b.x) / 2)
            if (!vertical && abs(a.y - b.y) < 2f) add((a.y + b.y) / 2)
        }
    }

    private enum class Edge { SOLID, LINE, BOUND }

    /**
     * 一个轴上的映射：[solids] 是家具在这个轴上的投影区间，[lines] 是墙线位置，[size] 是原图在这个轴上的长度。
     * 返回旧坐标 → 新坐标（单调、连续）。
     */
    internal fun axis(solids: List<Pair<Float, Float>>, lines: List<Float>, size: Float, unit: Float): (Float) -> Float {
        // 合并重叠的家具区间
        val merged = mutableListOf<Pair<Float, Float>>()
        for ((a, b) in solids.filter { it.second > it.first }.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && a <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, b)
            else merged += a to b
        }
        val lo = minOf(0f, merged.firstOrNull()?.first ?: 0f, lines.minOrNull() ?: 0f)
        val hi = maxOf(size, merged.lastOrNull()?.second ?: size, lines.maxOrNull() ?: size)
        // 沿轴走一遍：边界点（家具两端、墙线、两头），相邻两点之间要么是家具（原样）要么是空带（按两端定上限）
        val marks = mutableListOf<Pair<Float, Edge>>()
        marks += lo to Edge.BOUND
        val inSolid = { v: Float -> merged.any { v > it.first && v < it.second } }
        for ((a, b) in merged) { marks += a to Edge.SOLID; marks += b to Edge.SOLID }
        lines.filterNot(inSolid).distinct().forEach { marks += it to Edge.LINE }
        marks += hi to Edge.BOUND
        marks.sortBy { it.first }
        val oldKnots = ArrayList<Float>()
        val newKnots = ArrayList<Float>()
        oldKnots += marks.first().first
        newKnots += marks.first().first
        for (i in 0 until marks.size - 1) {
            val (a, ta) = marks[i]
            val (b, tb) = marks[i + 1]
            val len = b - a
            if (len <= 0f) continue
            val mid = (a + b) / 2
            val newLen = if (merged.any { mid > it.first && mid < it.second }) len else when {
                ta == Edge.SOLID && tb == Edge.SOLID -> min(len, GAP * unit)
                ta == Edge.LINE && tb == Edge.LINE -> min(len, GAP * unit)
                // 家具和墙之间：不太宽，也不贴墙
                (ta == Edge.SOLID && tb == Edge.LINE) || (ta == Edge.LINE && tb == Edge.SOLID) ->
                    len.coerceIn(WALL_MIN * unit, maxOf(WALL * unit, WALL_MIN * unit))
                else -> min(len, WALL * unit)
            }
            oldKnots += b
            newKnots += newKnots.last() + newLen
        }
        // 原点不动：整张图往左上收，不往外飘
        val shift = newKnots.first()
        return { v ->
            val i = oldKnots.binarySearch(v).let { if (it >= 0) it else -it - 2 }.coerceIn(0, oldKnots.size - 2)
            val o0 = oldKnots[i]
            val o1 = oldKnots[i + 1]
            val t = if (o1 > o0) ((v - o0) / (o1 - o0)) else 0f
            (newKnots[i] + (newKnots[i + 1] - newKnots[i]) * t) - shift + oldKnots.first()
        }
    }

    private fun List<Float>.points(): List<Offset> = chunked(2).filter { it.size == 2 }.map { (x, y) -> Offset(x, y) }
}
