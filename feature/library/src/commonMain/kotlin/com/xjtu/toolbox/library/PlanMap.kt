package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.platform.readBundledText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 一个区域的重绘标注（字段说明见 docs/library-plan.md）。坐标都是学校底图的原始像素，和 `qseatuist` 的座位矩形同一套。
 * 数据在 tools/library-plan/ 下每区一份 JSON，由 tools/gen-library-plan.py 打包进 `content/library-plans.json`，
 * 区域名单生成在 [PLAN_MAP_AREAS]。
 */
@Serializable
internal class PlanMap(
    val area: String,
    val w: Int,
    val h: Int,
    /** 全区插座规律：`all` 每张桌都有、`none` 没有；单张桌可在 [PlanShape.socket] 覆盖。 */
    val socket: String? = null,
    /** 多边形，平铺的 x,y 序列。 */
    val rooms: List<List<Float>> = emptyList(),
    /** 折线。 */
    val walls: List<List<Float>> = emptyList(),
    /** 线段 x1,y1,x2,y2。 */
    val windows: List<List<Float>> = emptyList(),
    /** 中庭、天井等不可走区域（多边形）。 */
    val voids: List<List<Float>> = emptyList(),
    val tables: List<PlanShape> = emptyList(),
    val objects: List<PlanShape> = emptyList(),
    val pois: List<PlanPoi> = emptyList(),
)

/** 形状三选一：`r` 旋转矩形 [cx,cy,w,h,角度]、`p` 多边形、`a` 圆环段 [cx,cy,内径,外径,起始角,扫过角]。 */
@Serializable
internal class PlanShape(
    val r: List<Float>? = null,
    val p: List<Float>? = null,
    val a: List<Float>? = null,
    /** 物件类别：shelf / pillar / sofa / stairs / toilet / water / room。桌子不填。 */
    val k: String? = null,
    val label: String? = null,
    val socket: String? = null,
) {
    fun outline(): List<Offset> {
        r?.let { (cx, cy, w, h) ->
            val rad = (r.getOrNull(4) ?: 0f) * PI.toFloat() / 180f
            val c = cos(rad)
            val s = sin(rad)
            return listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (sx, sy) ->
                val x = sx * w / 2
                val y = sy * h / 2
                Offset(cx + x * c - y * s, cy + x * s + y * c)
            }
        }
        p?.let { return it.chunked(2).filter { xy -> xy.size == 2 }.map { (x, y) -> Offset(x, y) } }
        a?.let { (cx, cy, r0, r1) ->
            val start = a.getOrNull(4) ?: 0f
            val sweep = a.getOrNull(5) ?: 360f
            val n = 24
            fun pt(r: Float, i: Int): Offset {
                val t = (start + sweep * i / n) * PI.toFloat() / 180f
                return Offset(cx + r * cos(t), cy + r * sin(t))
            }
            return (0..n).map { pt(r1, it) } + (n downTo 0).map { pt(r0, it) }
        }
        return emptyList()
    }

    val isRect: Boolean get() = r != null

    /** 坐标个数够画：`r`、`a` 至少 4 个数，`p` 至少 3 个完整的点。 */
    val isValid: Boolean
        get() = when {
            r != null -> r.size >= 4
            p != null -> p.size >= 6 && p.size % 2 == 0
            a != null -> a.size >= 4
            else -> false
        }
}

@Serializable
internal class PlanPoi(
    /** entrance / door / toilet / water / stairs / elevator。 */
    val k: String,
    val x: Float,
    val y: Float,
    /** 门朝向或图外设施所在方向：up / down / left / right。 */
    val dir: String? = null,
    /** 主入口：竖屏转 90° 时把它转到下方。 */
    val main: Boolean = false,
    /** 设施在本图外，[x],[y] 是指示箭头的位置。 */
    val off: Boolean = false,
    val label: String? = null,
)

private const val LIBRARY_PLANS_FILE = "library-plans.json"
private val planJson = Json { ignoreUnknownKeys = true }
private val planMutex = Mutex()
private var rawSources: JsonObject? = null
private val parsedMaps = HashMap<String, PlanMap>()

@Volatile
private var cachedMaps: Map<String, PlanMap> = emptyMap()

internal fun hasPlanMap(area: String): Boolean = area in PLAN_MAP_AREAS

internal fun cachedPlanMapOf(area: String): PlanMap? = cachedMaps[area]

/** 首次用到时从随包资源读 `library-plans.json`，按区域解析并缓存；读取失败不记，下次可重试。 */
internal suspend fun loadPlanMap(area: String): PlanMap? {
    if (area !in PLAN_MAP_AREAS) return null
    cachedMaps[area]?.let { return it }
    return planMutex.withLock {
        parsedMaps[area]?.let { return@withLock it }
        val sources = rawSources ?: (planJson.parseToJsonElement(readBundledText(LIBRARY_PLANS_FILE)) as JsonObject)
            .also { rawSources = it }
        val element = sources[area] ?: return@withLock null
        val map = runCatching { planJson.decodeFromJsonElement(PlanMap.serializer(), element) }.getOrNull()
            ?: return@withLock null
        parsedMaps[area] = map
        cachedMaps = parsedMaps.toMap()
        map
    }
}

/**
 * 区域有标注、且和学校当前的底图对得上才重绘；否则返回 null，调用方退回原图。
 * 对不上的情形：学校换了底图（尺寸变了），或座位落在标注房间外面太多（布局改了）。标注里有坐标不全的形状也退回原图。
 */
internal fun planSceneOf(map: PlanMap, layout: SeatLayout, images: PlanImages?): PlanScene? {
    if (!(map.tables + map.objects).all { it.isValid }) return null
    if (images != null && (images.origWidth != map.w || images.origHeight != map.h)) return null
    val seats = layout.seats.filter { it.width > 0f && it.height > 0f }
    if (seats.isEmpty()) return null
    val rooms = map.rooms.map { it.toPoints() }
    if (rooms.isNotEmpty()) {
        val outside = seats.count { s -> rooms.none { inPolygon(s.center, it) } }
        if (outside > seats.size / 10) return null
    }
    val aligned = PlanAlign.align(map, seats, seatUnit(seats))
    // 走廊、空地太宽的压窄（见 PlanCompact）：画出来和点选都按压过的坐标
    val compact = PlanCompact.compact(aligned.map, aligned.seats, seatUnit(aligned.seats))
    return PlanScene(compact.map, compact.seats)
}

internal suspend fun loadPlanScene(area: String, layout: SeatLayout, images: PlanImages?): PlanScene? =
    loadPlanMap(area)?.let { planSceneOf(it, layout, images) }

/** 座位的中位边长：各种尺寸（线宽、缩放分层、对齐容差）都以它为单位。 */
private fun seatUnit(seats: List<PlanSeat>): Float = seats.map { min(it.width, it.height) }.sorted()[seats.size / 2]

/**
 * 绘制前算好的几何：桌子轮廓、座位归属哪张桌、椅背朝向、内容外框。
 * [map] 和 [seats] 是排版规整（[PlanAlign]）之后的显示坐标，点选座位也按这份算，画在哪就点在哪。
 */
internal class PlanScene(val map: PlanMap, val seats: List<PlanSeat>) {
    val rooms: List<List<Offset>> = map.rooms.map { it.toPoints() }
    val unit: Float = seatUnit(seats)
    val tables: List<List<Offset>> = map.tables.map { it.outline() }
    val objects: List<List<Offset>> = map.objects.map { it.outline() }
    val voids: List<List<Offset>> = map.voids.map { it.toPoints() }
    private val tableSocket: List<Boolean> = map.tables.map { (it.socket ?: map.socket) == "all" }

    /** 座位 → 桌子下标；离得太远的（单人位、沙发）不归属。 */
    val tableOf: Map<String, Int>
    /** 座位 → 椅背方向（单位向量，背离桌子）。 */
    val backrest: Map<String, Offset>

    init {
        val owner = HashMap<String, Int>()
        val back = HashMap<String, Offset>()
        for (s in seats) {
            val c = s.center
            var best = -1
            var bestD = Float.MAX_VALUE
            var near = Offset.Zero
            tables.forEachIndexed { i, poly ->
                val (d, p) = nearestOnPolygon(c, poly)
                if (d < bestD) { bestD = d; best = i; near = p }
            }
            if (best < 0 || bestD > unit * PlanAlign.ATTACH) continue
            owner[s.seatId] = best
            // 座位和桌子重叠时用桌心定方向
            val from = if (bestD == 0f) centroid(tables[best]) else near
            val v = c - from
            val len = hypot(v.x, v.y)
            if (len > 0f) back[s.seatId] = Offset(v.x / len, v.y / len)
        }
        tableOf = owner
        backrest = back
    }

    val tableSeats: List<List<PlanSeat>> = tables.indices.map { i -> seats.filter { tableOf[it.seatId] == i } }

    /** 挂在斜放矩形桌上的座位跟着桌子转的角度（度），摆正的桌子不在表里。 */
    val seatAngle: Map<String, Float> = tableOf.mapNotNull { (id, t) ->
        map.tables[t].r?.getOrNull(4)?.takeIf { it != 0f }?.let { id to it }
    }.toMap()

    fun hasSocket(seat: PlanSeat): Boolean = tableOf[seat.seatId]?.let { tableSocket[it] } ?: false
    fun tableHasSocket(i: Int): Boolean = tableSocket[i]

    /** 一张桌子的上座率（暂离算半个）。 */
    fun occupancy(i: Int): Float {
        val ss = tableSeats[i]
        if (ss.isEmpty()) return 0f
        return ss.sumOf {
            when (it.status) {
                PlanSeat.BOOKED, PlanSeat.INSIDE -> 1.0
                PlanSeat.LEAVE -> 0.5
                else -> 0.0
            }
        }.toFloat() / ss.size
    }

    /** 默认视野：座位、桌子、物件、图内设施的外框，四周留一个多座位的边。学校底图的标题、图例、按钮全裁掉。 */
    val bounds: Rect = run {
        val pts = seats.flatMap { listOf(Offset(it.left, it.top), Offset(it.right, it.bottom)) } +
            tables.flatten() + objects.flatten() + map.pois.filter { !it.off }.map { Offset(it.x, it.y) }
        val pad = unit * 1.2f
        Rect(pts.minOf { it.x } - pad, pts.minOf { it.y } - pad, pts.maxOf { it.x } + pad, pts.maxOf { it.y } + pad)
    }

    val mainEntrance: PlanPoi? = map.pois.firstOrNull { it.main } ?: map.pois.firstOrNull { it.k == "entrance" }

    /**
     * 视口和内容方向明显不一致时转 90°：竖屏看横长图、横屏看竖长图。
     * 转的方向让主入口落到屏幕下方（入口在左就逆时针），没标入口就顺时针。
     */
    fun quarterTurnsFor(viewport: IntSize): Int {
        if (viewport.width <= 0 || viewport.height <= 0) return 0
        val content = bounds.width / bounds.height
        val view = viewport.width.toFloat() / viewport.height
        val mismatch = (view < 0.95f && content > 1.15f) || (view > 1.05f && content < 1f / 1.15f)
        if (!mismatch) return 0
        return if (mainEntrance?.dir == "left") -1 else 1
    }

    /** 同一区域座位号只有一种字母前缀时省掉它（Y038 → 038），字可以放大；D/E 混排的保留。 */
    val shortIds: Map<String, String> = run {
        val prefixes = seats.map { s -> s.seatId.takeWhile { it.isLetter() } }.toSet()
        if (prefixes.size == 1 && prefixes.first().isNotEmpty()) {
            val p = prefixes.first()
            seats.associate { it.seatId to it.seatId.removePrefix(p) }
        } else seats.associate { it.seatId to it.seatId }
    }
}

internal val PlanSeat.center: Offset get() = Offset(left + width / 2, top + height / 2)

private fun List<Float>.toPoints(): List<Offset> = chunked(2).filter { it.size == 2 }.map { (x, y) -> Offset(x, y) }

private fun centroid(poly: List<Offset>): Offset =
    Offset(poly.sumOf { it.x.toDouble() }.toFloat() / poly.size, poly.sumOf { it.y.toDouble() }.toFloat() / poly.size)

internal fun inPolygon(p: Offset, poly: List<Offset>): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[j]
        val aAbove = a.y > p.y
        val bAbove = b.y > p.y
        if (aAbove != bAbove && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        j = i
    }
    return inside
}

/** 点到多边形的距离和最近点；点在多边形里距离为 0。 */
internal fun nearestOnPolygon(p: Offset, poly: List<Offset>): Pair<Float, Offset> {
    if (poly.size < 2) return Float.MAX_VALUE to p
    var bestD = Float.MAX_VALUE
    var best = p
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l = dx * dx + dy * dy
        val u = if (l == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / l).coerceIn(0f, 1f)
        val q = Offset(a.x + u * dx, a.y + u * dy)
        val d = hypot(p.x - q.x, p.y - q.y)
        if (d < bestD) { bestD = d; best = q }
    }
    return (if (inPolygon(p, poly)) 0f else bestD) to best
}

/** 桌子两端外侧（插座角标的位置）：沿长边方向各出去半个座位。 */
internal fun PlanShape.socketAnchors(unit: Float): List<Offset> {
    val (cx, cy, w, h) = r ?: return emptyList()
    val rad = (r.getOrNull(4) ?: 0f) * PI.toFloat() / 180f
    val long = max(w, h) / 2 + unit * 0.55f
    val ux = if (w >= h) cos(rad) else -sin(rad)
    val uy = if (w >= h) sin(rad) else cos(rad)
    return listOf(Offset(cx + ux * long, cy + uy * long), Offset(cx - ux * long, cy - uy * long))
}
