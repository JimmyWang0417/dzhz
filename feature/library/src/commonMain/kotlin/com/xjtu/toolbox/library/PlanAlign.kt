package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/**
 * 重绘前的排版规整。学校给的座位矩形、从底图抠出来的桌子都带几像素抖动，原样画出来一排座位高低不齐、
 * 同款桌子大小不一。这里用同一套规则把它们排成行列：
 *
 * 1. 桌子：接近水平/竖直的摆正，斜放的同一批角度统一；尺寸相近的统一成一样大；轴向桌子的中心对齐到行列线上。
 * 2. 座位：挂在矩形桌上的，在桌子自己的坐标系里排——同一条边上的座位落在一条线上，离桌边的距离同款桌子一致，
 *    间距大体均匀的拉成等距，接近居中的摆正居中；不挂桌的单人位对齐到附近已有的行列。
 * 3. 房间、隔断、异形桌接近水平/竖直的边拉直。
 *
 * 只改显示位置，座位号、状态、大小不动。一个座位挪动超过 [MAX_SHIFT] 个座位边长时说明归属判断不可靠，保持原位。
 */
internal object PlanAlign {
    class Result(val map: PlanMap, val seats: List<PlanSeat>)

    /** 判定为「本来就该水平/竖直」的角度容差（度）。 */
    private const val SQUARE_DEG = 6f
    /** 斜放桌子之间角度统一的容差（度）。 */
    private const val ANGLE_TOL = 3f
    /** 行列对齐的容差（座位边长的倍数）。 */
    private const val LINE_TOL = 0.35f
    /** 座位最多挪多远（座位边长的倍数）。 */
    private const val MAX_SHIFT = 0.75f
    /** 座位挂桌的最远距离，和 [PlanScene.tableOf] 一致。 */
    internal const val ATTACH = 1.6f

    fun align(map: PlanMap, seats: List<PlanSeat>, unit: Float): Result {
        if (seats.isEmpty() || unit <= 0f) return Result(map, seats)
        val boxes = map.tables.map { it.r?.takeIf { r -> r.size >= 4 }?.let(::Box) }
        squareAngles(boxes)
        unifyAngles(boxes)
        unifySizes(boxes, unit)
        alignCenters(boxes, unit)
        val tables = map.tables.mapIndexed { i, t ->
            boxes[i]?.let { PlanShape(r = it.toList(), k = t.k, label = t.label, socket = t.socket) }
                ?: t.p?.let { p -> PlanShape(p = squarePolygon(p), k = t.k, label = t.label, socket = t.socket) }
                ?: t
        }
        val objects = map.objects.map { o ->
            when {
                o.r != null && o.r.size >= 4 -> Box(o.r).also { squareAngles(listOf(it)) }
                    .let { PlanShape(r = it.toList(), k = o.k, label = o.label, socket = o.socket) }
                o.p != null -> PlanShape(p = squarePolygon(o.p), k = o.k, label = o.label, socket = o.socket)
                else -> o
            }
        }
        val alignedMap = PlanMap(
            area = map.area, w = map.w, h = map.h, socket = map.socket,
            rooms = map.rooms.map(::squarePolygon), walls = map.walls, windows = map.windows,
            voids = map.voids.map(::squarePolygon), tables = tables, objects = objects, pois = map.pois,
        )
        val centers = seats.map { it.center }.toMutableList()
        val anchored = BooleanArray(seats.size)
        placeSeatsAtTables(tables, boxes, centers, anchored, unit)
        snapLooseSeats(centers, anchored, unit)
        val out = seats.mapIndexed { i, s ->
            val c = centers[i]
            if (hypot(c.x - s.center.x, c.y - s.center.y) > unit * MAX_SHIFT) s
            else s.copy(left = c.x - s.width / 2, top = c.y - s.height / 2)
        }
        return Result(alignedMap, out)
    }

    /** 旋转矩形 [cx,cy,w,h,角度]，可改。 */
    private class Box(r: List<Float>) {
        var cx = r[0]
        var cy = r[1]
        var w = r[2]
        var h = r[3]
        var ang = normalize(r.getOrNull(4) ?: 0f)
        val axis get() = ang == 0f
        fun toList() = listOf(cx, cy, w, h, ang)
    }

    private fun normalize(deg: Float): Float {
        var a = deg
        while (a > 90f) a -= 180f
        while (a <= -90f) a += 180f
        return a
    }

    private fun squareAngles(boxes: List<Box?>) {
        for (b in boxes) {
            if (b == null) continue
            when {
                abs(b.ang) < SQUARE_DEG -> b.ang = 0f
                abs(abs(b.ang) - 90f) < SQUARE_DEG -> { val w = b.w; b.w = b.h; b.h = w; b.ang = 0f }
            }
        }
    }

    private fun unifyAngles(boxes: List<Box?>) {
        val tilted = boxes.filterNotNull().filter { !it.axis }
        for (group in cluster(tilted.map { it.ang }) { ANGLE_TOL }) {
            val m = median(group.map { tilted[it].ang })
            group.forEach { tilted[it].ang = m }
        }
    }

    private fun unifySizes(boxes: List<Box?>, unit: Float) {
        val all = boxes.filterNotNull()
        val tol = { v: Float -> max(unit * 0.25f, v * 0.06f) }
        for (group in cluster(all.map { it.w }, tol)) {
            val m = median(group.map { all[it].w })
            group.forEach { all[it].w = m }
        }
        for (group in cluster(all.map { it.h }, tol)) {
            val m = median(group.map { all[it].h })
            group.forEach { all[it].h = m }
        }
    }

    private fun alignCenters(boxes: List<Box?>, unit: Float) {
        val axis = boxes.filterNotNull().filter { it.axis }
        val tol = { _: Float -> unit * LINE_TOL }
        for (group in cluster(axis.map { it.cx }, tol)) {
            val m = median(group.map { axis[it].cx })
            group.forEach { axis[it].cx = m }
        }
        for (group in cluster(axis.map { it.cy }, tol)) {
            val m = median(group.map { axis[it].cy })
            group.forEach { axis[it].cy = m }
        }
    }

    /**
     * 矩形桌边上的座位按桌子坐标系排。离桌边的距离按「同款桌子 + 同一方向的边」取中位数，同款桌子摆出来一模一样。
     */
    private fun placeSeatsAtTables(
        tables: List<PlanShape>, boxes: List<Box?>, centers: MutableList<Offset>, anchored: BooleanArray, unit: Float,
    ) {
        val outlines = tables.map { it.outline() }
        val owner = IntArray(centers.size) { -1 }
        centers.forEachIndexed { i, c ->
            var best = -1
            var bestD = Float.MAX_VALUE
            outlines.forEachIndexed { t, poly ->
                val d = nearestOnPolygon(c, poly).first
                if (d < bestD) { bestD = d; best = t }
            }
            if (best >= 0 && bestD <= unit * ATTACH) owner[i] = best
        }

        class Placed(val seat: Int, val table: Int, val side: Int, var along: Float, var gap: Float)
        val placed = ArrayList<Placed>()
        for (i in centers.indices) {
            val t = owner[i]
            val b = boxes.getOrNull(t) ?: continue
            val (u, v) = toLocal(b, centers[i])
            val ex = abs(u) - b.w / 2
            val ey = abs(v) - b.h / 2
            // side：0 上 1 下（沿 u 排）；2 左 3 右（沿 v 排）
            placed += if (ey >= ex) Placed(i, t, if (v < 0) 0 else 1, u, ey) else Placed(i, t, if (u < 0) 2 else 3, v, ex)
        }
        // 离桌边的距离：同尺寸桌子、同一条轴向的边取中位数
        val gapOf = placed.groupBy { p -> Triple(boxes[p.table]!!.w, boxes[p.table]!!.h, p.side / 2) }
            .mapValues { (_, ps) -> median(ps.map { it.gap }) }
        for ((key, ps) in placed.groupBy { it.table to it.side }) {
            val b = boxes[key.first]!!
            val side = key.second
            val gap = gapOf.getValue(Triple(b.w, b.h, side / 2))
            ps.forEach { it.gap = gap }
            evenOut(ps.map { it.along }, unit)?.let { even -> ps.sortedBy { it.along }.forEachIndexed { k, p -> p.along = even[k] } }
            for (p in ps) {
                val (u, v) = when (side) {
                    0 -> p.along to -(b.h / 2 + p.gap)
                    1 -> p.along to (b.h / 2 + p.gap)
                    2 -> -(b.w / 2 + p.gap) to p.along
                    else -> (b.w / 2 + p.gap) to p.along
                }
                centers[p.seat] = toWorld(b, u, v)
                anchored[p.seat] = true
            }
        }
    }

    /**
     * 一条边上的座位沿边的坐标：间距大体均匀的拉成等距，整体接近居中的摆正居中。
     * 返回按升序排好的新坐标；间距差得多（中间有空档、分成两组）时返回 null，保持原样。
     */
    private fun evenOut(along: List<Float>, unit: Float): List<Float>? {
        val xs = along.sorted()
        if (xs.isEmpty()) return null
        val mid = (xs.first() + xs.last()) / 2
        val shift = if (abs(mid) < unit * LINE_TOL) -mid else 0f
        if (xs.size == 1) return listOf(xs[0] + shift)
        val gaps = xs.zipWithNext { a, b -> b - a }
        val mean = gaps.average().toFloat()
        if (mean < unit * 0.5f || gaps.any { abs(it - mean) > mean * 0.3f }) return xs.map { it + shift }
        val first = xs.first() + shift
        return xs.indices.map { first + mean * it }
    }

    /** 不挂桌的座位对齐到附近的行列：同一行列里有排好的座位就向它们看齐，否则取中位数。 */
    private fun snapLooseSeats(centers: MutableList<Offset>, anchored: BooleanArray, unit: Float) {
        val tol = { _: Float -> unit * LINE_TOL }
        for (group in cluster(centers.map { it.x }, tol)) {
            val loose = group.filter { !anchored[it] }
            if (loose.isEmpty() || group.size < 2) continue
            val ref = group.filter { anchored[it] }.ifEmpty { group }
            val m = median(ref.map { centers[it].x })
            loose.forEach { centers[it] = centers[it].copy(x = m) }
        }
        for (group in cluster(centers.map { it.y }, tol)) {
            val loose = group.filter { !anchored[it] }
            if (loose.isEmpty() || group.size < 2) continue
            val ref = group.filter { anchored[it] }.ifEmpty { group }
            val m = median(ref.map { centers[it].y })
            loose.forEach { centers[it] = centers[it].copy(y = m) }
        }
    }

    private fun toLocal(b: Box, p: Offset): Pair<Float, Float> {
        val rad = b.ang * PI.toFloat() / 180f
        val c = cos(rad)
        val s = sin(rad)
        val dx = p.x - b.cx
        val dy = p.y - b.cy
        return (dx * c + dy * s) to (-dx * s + dy * c)
    }

    private fun toWorld(b: Box, u: Float, v: Float): Offset {
        val rad = b.ang * PI.toFloat() / 180f
        val c = cos(rad)
        val s = sin(rad)
        return Offset(b.cx + u * c - v * s, b.cy + u * s + v * c)
    }

    /** 接近水平/竖直的边拉直：两端点取同一个 y（或 x）。 */
    internal fun squarePolygon(flat: List<Float>): List<Float> {
        if (flat.size < 6 || flat.size % 2 != 0) return flat
        val xs = flat.filterIndexed { i, _ -> i % 2 == 0 }.toMutableList()
        val ys = flat.filterIndexed { i, _ -> i % 2 == 1 }.toMutableList()
        val k = tan(SQUARE_DEG * PI / 180).toFloat()
        val n = xs.size
        for (i in 0 until n) {
            val j = (i + 1) % n
            val dx = xs[j] - xs[i]
            val dy = ys[j] - ys[i]
            if (dx == 0f && dy == 0f) continue
            if (abs(dy) <= abs(dx) * k) { val m = (ys[i] + ys[j]) / 2; ys[i] = m; ys[j] = m }
            else if (abs(dx) <= abs(dy) * k) { val m = (xs[i] + xs[j]) / 2; xs[i] = m; xs[j] = m }
        }
        return (0 until n).flatMap { listOf(xs[it], ys[it]) }
    }

    /**
     * 一维聚类：排序后相邻差不超过容差的归一组；一组的总跨度不超过两倍容差，免得一串渐变的值被连成一组。
     * 返回每组在 [values] 里的下标。
     */
    internal fun cluster(values: List<Float>, tol: (Float) -> Float): List<List<Int>> {
        val order = values.indices.sortedBy { values[it] }
        val out = ArrayList<List<Int>>()
        var cur = ArrayList<Int>()
        for (i in order) {
            if (cur.isNotEmpty()) {
                val prev = values[cur.last()]
                val first = values[cur.first()]
                if (values[i] - prev > tol(prev) || values[i] - first > 2 * tol(first)) {
                    out += cur
                    cur = ArrayList()
                }
            }
            cur += i
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    private fun median(xs: List<Float>): Float {
        val s = xs.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
