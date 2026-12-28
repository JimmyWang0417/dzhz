package com.xjtu.toolbox.campusmap

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 沿校内道路走的一条路线。[points] 从起点到终点（纬度、经度）。 */
class CampusRoute(val points: List<Pair<Double, Double>>, val meters: Int) {
    /** 按每分钟 75 米算，至少 1 分钟。 */
    val minutes: Int get() = (meters / 75.0).roundToInt().coerceAtLeast(1)
}

/**
 * 校内道路网上的最短路。
 *
 * 打包的道路是一条条折线，生成时化简掉了大部分路口的公共点，直接连起来是断的：
 * 这里把相距 [JOIN_METERS] 米以内的点和路接上，再补上两条路真正相交的地方。
 */
object CampusRoads {

    internal const val JOIN_METERS = 5.0

    /** 地点离最近的路超过这么远，就当没有路可走。 */
    private const val MAX_ACCESS_METERS = 200.0

    /** 不走路、直着穿过去的一米顶几米：愿意多走几步上近道，但不拿穿楼当捷径。 */
    internal const val OFF_ROAD_COST = 3.0

    private val networks: Map<String, Lazy<RoadNetwork>> by lazy { CampusMaps.all.associate { map -> map.campus to lazy { RoadNetwork(map) } } }

    /** [from] 走到 [to]；附近没有路，或两头的路连不到一起时返回 null。 */
    fun route(map: CampusMapData, from: CampusPlace, to: CampusPlace): CampusRoute? =
        networks[map.campus]?.value?.route(from, to, MAX_ACCESS_METERS)
}

/** 平面上的一点，单位米。 */
private data class Spot(val x: Double, val y: Double) {
    fun to(o: Spot) = hypot(x - o.x, y - o.y)
}

internal class RoadNetwork(map: CampusMapData) {
    private val lat0 = map.minLat
    private val lon0 = map.minLon
    private val metersPerLon = METERS_PER_DEGREE * cos((map.minLat + map.maxLat) / 2 * PI / 180)

    private fun spot(lat: Double, lon: Double) = Spot((lon - lon0) * metersPerLon, (lat - lat0) * METERS_PER_DEGREE)
    private fun Spot.latLon() = Pair(lat0 + y / METERS_PER_DEGREE, lon0 + x / metersPerLon)

    private val nodes = ArrayList<Spot>()
    private val ids = HashMap<Spot, Int>()
    private val links = ArrayList<ArrayList<Pair<Int, Double>>>()

    /** 每条边只记一次。 */
    private val edges = ArrayList<Pair<Int, Int>>()

    init {
        val segments = map.paths.flatMap { line -> decodePolyline(line).map { (la, lo) -> spot(la, lo) }.zipWithNext() }.filter { (a, b) -> a != b }
        val spots = segments.flatMap { listOf(it.first, it.second) }.distinct()
        // 每一段路上要断开的位置：0..1 的比例和那一点
        val cuts = List(segments.size) { ArrayList<Pair<Double, Spot>>() }
        segments.forEachIndexed { i, (a, b) ->
            for (p in spots) {
                if (p == a || p == b) continue
                val (t, foot) = foot(p, a, b)
                if (p.to(foot) <= CampusRoads.JOIN_METERS) cuts[i] += t to p
            }
            for (j in 0 until i) crossing(a, b, segments[j].first, segments[j].second)?.let { (t, u, at) ->
                cuts[i] += t to at
                cuts[j] += u to at
            }
        }
        segments.forEachIndexed { i, (a, b) ->
            (listOf(a) + cuts[i].sortedBy { it.first }.map { it.second } + b).zipWithNext().forEach { (p, q) -> connect(p, q) }
        }
    }

    private fun idOf(p: Spot) = ids.getOrPut(p) { nodes += p; links += ArrayList<Pair<Int, Double>>(); nodes.lastIndex }

    private fun connect(p: Spot, q: Spot) {
        if (p == q) return
        val a = idOf(p)
        val b = idOf(q)
        if (links[a].any { it.first == b }) return
        val d = p.to(q)
        links[a] += b to d
        links[b] += a to d
        edges += a to b
    }

    /** [p] 到线段 ab 最近的一点，和它在 ab 上的比例。 */
    private fun foot(p: Spot, a: Spot, b: Spot): Pair<Double, Spot> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return t to Spot(a.x + t * dx, a.y + t * dy)
    }

    /** ab、cd 在中间相交时：各自的比例和交点。 */
    private fun crossing(a: Spot, b: Spot, c: Spot, d: Spot): Triple<Double, Double, Spot>? {
        val den = (b.x - a.x) * (d.y - c.y) - (b.y - a.y) * (d.x - c.x)
        if (abs(den) < 1e-9) return null
        val t = ((c.x - a.x) * (d.y - c.y) - (c.y - a.y) * (d.x - c.x)) / den
        val u = ((c.x - a.x) * (b.y - a.y) - (c.y - a.y) * (b.x - a.x)) / den
        if (t <= 0 || t >= 1 || u <= 0 || u >= 1) return null
        return Triple(t, u, Spot(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y)))
    }

    /** 上路的地方：从地点直着走到 [at]，它在第 [edge] 条边上。[cost] 是走到这里的代价。 */
    private class Access(val at: Spot, val edge: Int, val cost: Double)

    /** [p] 周围 [limit] 米内每条边各一个上路点。最近的那条不一定顺路，所以都留着，由 [route] 比总代价。 */
    private fun accessOf(p: Spot, limit: Double): List<Access> = edges.mapIndexedNotNull { i, (a, b) ->
        val at = foot(p, nodes[a], nodes[b]).second
        val d = p.to(at)
        if (d <= limit) Access(at, i, d * CampusRoads.OFF_ROAD_COST) else null
    }

    fun route(from: CampusPlace, to: CampusPlace, maxAccess: Double): CampusRoute? {
        val start = spot(from.lat, from.lon)
        val end = spot(to.lat, to.lon)
        val starts = accessOf(start, maxAccess)
        val ends = accessOf(end, maxAccess)
        val inner = listOfNotNull(sameEdge(starts, ends), walk(starts, ends)).minByOrNull { it.first }?.second ?: return null
        val line = listOf(start) + inner + end
        return CampusRoute(line.map { it.latLon() }, lengthOf(line).roundToInt())
    }

    private fun lengthOf(line: List<Spot>) = line.zipWithNext { a, b -> a.to(b) }.sum()

    /** 两头上的是同一条边：沿着它走过去，不必绕到路口。 */
    private fun sameEdge(starts: List<Access>, ends: List<Access>): Pair<Double, List<Spot>>? {
        val byEdge = starts.associateBy { it.edge }
        return ends.mapNotNull { e -> byEdge[e.edge]?.let { s -> s.cost + s.at.to(e.at) + e.cost to listOf(s.at, e.at) } }.minByOrNull { it.first }
    }

    /** 从任一上路点走到任一下路点，总代价最小的走法（Dijkstra；一个校区几百个点，逐个找最近的就够快）。 */
    private fun walk(starts: List<Access>, ends: List<Access>): Pair<Double, List<Spot>>? {
        val cost = DoubleArray(nodes.size) { Double.MAX_VALUE }
        val from = IntArray(nodes.size) { -1 }
        val entry = arrayOfNulls<Access>(nodes.size)
        val done = BooleanArray(nodes.size)
        for (s in starts) for (node in edges[s.edge].toList()) {
            val c = s.cost + s.at.to(nodes[node])
            if (c < cost[node]) { cost[node] = c; entry[node] = s }
        }
        while (true) {
            var at = -1
            for (i in nodes.indices) if (!done[i] && cost[i] < Double.MAX_VALUE && (at < 0 || cost[i] < cost[at])) at = i
            if (at < 0) break
            done[at] = true
            for ((next, d) in links[at]) if (cost[at] + d < cost[next]) {
                cost[next] = cost[at] + d
                from[next] = at
            }
        }
        val (total, last, exit) = ends.flatMap { e -> edges[e.edge].toList().map { Triple(cost[it] + nodes[it].to(e.at) + e.cost, it, e) } }
            .filter { cost[it.second] < Double.MAX_VALUE }.minByOrNull { it.first } ?: return null
        val back = generateSequence(last) { from[it].takeIf { i -> i >= 0 } }.toList()
        val enter = entry[back.last()] ?: return null
        return total to listOf(enter.at) + back.reversed().map { nodes[it] } + exit.at
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_320.0
    }
}
