package com.xjtu.toolbox.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campusmap.CampusMapData
import com.xjtu.toolbox.campusmap.CampusPlace
import com.xjtu.toolbox.campusmap.PlaceKind
import com.xjtu.toolbox.campusmap.decodePolyline
import io.github.dzhz.ui.input.onWheelZoom
import io.github.dzhz.ui.theme.AppFontFamily
import io.github.dzhz.ui.theme.DzhzColors
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.TextSizes
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** 校区铺成一张平面：左上角是原点，单位米，往下为正。 */
internal class MapPlane(private val map: CampusMapData) {
    private val metersPerLon = METERS_PER_DEGREE * cos((map.minLat + map.maxLat) / 2 * PI / 180)
    val size = Size(((map.maxLon - map.minLon) * metersPerLon).toFloat(), ((map.maxLat - map.minLat) * METERS_PER_DEGREE).toFloat())

    fun at(lat: Double, lon: Double) = Offset(((lon - map.minLon) * metersPerLon).toFloat(), ((map.maxLat - lat) * METERS_PER_DEGREE).toFloat())
    fun at(place: CampusPlace) = at(place.lat, place.lon)

    fun line(points: List<Pair<Double, Double>>, close: Boolean = false) = Path().apply {
        points.forEachIndexed { i, (lat, lon) -> at(lat, lon).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        if (close) close()
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_320.0
    }
}

/** 地图看到哪儿、放多大。换校区时另建一份。 */
@Stable
class CampusMapState internal constructor(map: CampusMapData) {
    internal val plane = MapPlane(map)

    /** 画面中心对着平面上的哪一点。 */
    internal var center by mutableStateOf(Offset(plane.size.width / 2, plane.size.height / 2))

    /** 相对「整个校区刚好放下」的倍数。 */
    internal var zoom by mutableFloatStateOf(1f)

    /** 画面大小；量好之前是 [Size.Zero]。 */
    var view by mutableStateOf(Size.Zero)
        internal set

    /** 底部面板盖住了多高：定位、框住路线时往上让。 */
    var bottomCover by mutableFloatStateOf(0f)

    /** 每米多少像素。 */
    internal val scale: Float
        get() = if (view == Size.Zero) 1f else min(view.width / plane.size.width, view.height / plane.size.height) * zoom

    internal fun toScreen(p: Offset) = (p - center) * scale + Offset(view.width / 2, view.height / 2)
    internal fun toPlane(p: Offset) = (p - Offset(view.width / 2, view.height / 2)) / scale + center

    /** 正在移过去的动画；手一碰就停，新的顶掉旧的。 */
    private var motion: Job? = null

    /** 画面中心能到的范围：校区，加上校区外的地点和看过的位置。 */
    private var reach = map.places.fold(Rect(Offset.Zero, plane.size)) { all, place -> all.with(plane.at(place)) }

    internal fun moveBy(pan: Offset) {
        motion?.cancel()
        center = bounded(center - pan / scale)
    }

    internal fun zoomAround(at: Offset, factor: Float) {
        motion?.cancel()
        val fixed = toPlane(at)
        zoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        center = bounded(center + fixed - toPlane(at))
    }

    private fun bounded(p: Offset) = Offset(p.x.coerceIn(reach.left, reach.right), p.y.coerceIn(reach.top, reach.bottom))

    private fun Rect.with(p: Offset) = Rect(min(left, p.x), min(top, p.y), max(right, p.x), max(bottom, p.y))

    /** 放大或缩小一档。 */
    suspend fun zoomBy(factor: Float) = glide(center, (zoom * factor).coerceIn(1f, MAX_ZOOM))

    /** 移到能把这些点都看见的位置；只有一个点时放大到看得清楼。 */
    suspend fun show(points: List<Pair<Double, Double>>) {
        if (points.isEmpty() || view == Size.Zero) return
        val spots = points.map { (lat, lon) -> plane.at(lat, lon) }
        reach = spots.fold(reach) { all, p -> all.with(p) }
        val box = Rect(spots.minOf { it.x }, spots.minOf { it.y }, spots.maxOf { it.x }, spots.maxOf { it.y })
        val base = scale / zoom
        val room = Size(view.width * 0.8f, max(view.height - bottomCover, view.height * 0.3f) * 0.7f)
        val fit = min(room.width / max(box.width, MIN_SPAN), room.height / max(box.height, MIN_SPAN))
        val next = (fit / base).coerceIn(1f, MAX_ZOOM)
        glide(bounded(box.center + Offset(0f, bottomCover / 2 / (base * next))), next)
    }

    private suspend fun glide(to: Offset, zoomTo: Float): Unit = coroutineScope {
        motion?.cancel()
        val from = center
        val zoomFrom = zoom
        motion = launch {
            animate(0f, 1f, animationSpec = spring(1f, 260f)) { t, _ ->
                center = from + (to - from) * t
                zoom = zoomFrom + (zoomTo - zoomFrom) * t
            }
        }
    }

    internal companion object {
        const val MAX_ZOOM = 10f

        /** 一个点四周至少露出这么多米。 */
        const val MIN_SPAN = 220f
    }
}

@Composable
fun rememberCampusMapState(map: CampusMapData): CampusMapState = remember(map) { CampusMapState(map) }

/**
 * 能拖、能缩放、能点地点的校区地图。[selected] 填成主色；[route] 是要画的路线；[start]、[end]、[here] 各画一个点。
 * [kind] 不为空时只突出那一类。
 */
@Composable
fun CampusMapExplorer(
    map: CampusMapData,
    state: CampusMapState,
    onPick: (CampusPlace) -> Unit,
    modifier: Modifier = Modifier,
    selected: CampusPlace? = null,
    kind: PlaceKind? = null,
    route: List<Pair<Double, Double>> = emptyList(),
    start: CampusPlace? = null,
    end: CampusPlace? = null,
    here: Pair<Double, Double>? = null,
) {
    val plane = state.plane
    val ground = remember(map) { Ground(map, plane) }
    val routePath = remember(map, route) { route.takeIf { it.size > 1 }?.let { plane.line(it) } }
    val colors = DzhzTheme.colors
    val measurer = rememberTextMeasurer()
    val labels = remember(map, measurer, colors.ink) { HashMap<String, TextLayoutResult>() }
    val density = LocalDensity.current
    val pick by rememberUpdatedState(onPick)
    val marks by rememberUpdatedState(Marks(selected, kind, start, end))
    // 换校区时 state 换了、画面大小没变，要把大小交给新的那份
    var size by remember { mutableStateOf(Size.Zero) }
    SideEffect { state.view = size }

    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .onWheelZoom { at, factor -> state.zoomAround(at, factor) }
            .pointerInput(state) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    state.moveBy(pan)
                    if (zoom != 1f) state.zoomAround(centroid, zoom)
                }
            }
            .pointerInput(state, ground) {
                detectTapGestures { at ->
                    val dp = with(density) { 1.dp.toPx() } / state.scale
                    ground.placeAt(state.toPlane(at), dot = 12 * dp, reach = 24 * dp, shown = marks::shows)?.let(pick)
                }
            },
    ) {
        drawRect(colors.page)
        drawGround(state, ground, routePath, marks, colors)
        drawSpots(state, ground, marks, here, colors.accent)
        drawLabels(state, ground, marks, colors.card) { text ->
            labels.getOrPut(text) {
                measurer.measure(text, TextStyle(fontFamily = AppFontFamily, color = colors.ink, fontSize = TextSizes.Note, fontWeight = FontWeight.Medium))
            }
        }
    }
}

/** 一个校区画在平面上的底图：边界、道路、楼。 */
private class Ground(val map: CampusMapData, private val plane: MapPlane) {
    val boundary = map.boundary.map { plane.line(decodePolyline(it), close = true) }
    val roads = map.paths.map { plane.line(decodePolyline(it)) }
    val shapes = map.places.filter { it.outline.isNotEmpty() }.map { place ->
        val line = decodePolyline(place.outline)
        Shape(place, plane.line(line, close = true), line.map { (lat, lon) -> plane.at(lat, lon) })
    }

    /** 先认画在楼上面的点（[dot] 米内），再看点在哪栋楼里（套着的取小的），都不是就找 [reach] 米内最近的一个。 */
    fun placeAt(p: Offset, dot: Float, reach: Float, shown: (CampusPlace) -> Boolean): CampusPlace? =
        nearest(p, dot) { it.outline.isEmpty() && shown(it) } ?: shapes.filter { p in it }.minByOrNull { it.area }?.place ?: nearest(p, reach) { true }

    private fun nearest(p: Offset, within: Float, of: (CampusPlace) -> Boolean): CampusPlace? =
        map.places.filter { of(it) && distance(it, p) <= within }.minByOrNull { distance(it, p) }

    private fun distance(place: CampusPlace, p: Offset) = (plane.at(place) - p).getDistance()
}

/** 地图上要突出的地点。 */
private class Marks(val selected: CampusPlace?, val kind: PlaceKind?, val start: CampusPlace?, val end: CampusPlace?) {
    val pinned = setOfNotNull(selected, start, end)

    fun shows(place: CampusPlace) = kind == null || place.kind == kind || place === selected

    /** 名字先写哪个：钉住的、要紧的、其余的。 */
    fun rank(place: CampusPlace) = when {
        place in pinned -> 0
        place.kind in MAIN_KINDS -> 1
        else -> 2
    }

    /** 每米 [perMeter] 个 dp 时，这个地点写不写名字。 */
    fun names(place: CampusPlace, perMeter: Float) = when {
        place in pinned -> true
        kind != null -> place.kind == kind
        else -> perMeter >= ALL_LABELS || place.kind in MAIN_KINDS
    }
}

private fun DrawScope.drawGround(state: CampusMapState, ground: Ground, route: Path?, marks: Marks, colors: DzhzColors) {
    val s = state.scale
    val origin = state.toScreen(Offset.Zero)
    fun line(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    withTransform({ translate(origin.x, origin.y); scale(s, s, Offset.Zero) }) {
        ground.boundary.forEach { drawPath(it, colors.card) }
        val road = line(max(1.4.dp.toPx() / s, ROAD_METERS))
        ground.roads.forEach { drawPath(it, colors.outline.copy(alpha = 0.45f), style = road) }
        ground.shapes.forEach { shape ->
            val fill = when {
                shape.place === marks.selected -> colors.accent.copy(alpha = 0.85f)
                marks.shows(shape.place) -> placeColor(shape.place.kind).copy(alpha = 0.6f)
                else -> placeColor(shape.place.kind).copy(alpha = 0.16f)
            }
            drawPath(shape.path, fill)
        }
        route?.let {
            drawPath(it, colors.card, style = line(7.dp.toPx() / s))
            drawPath(it, colors.accent, style = line(4.5.dp.toPx() / s))
        }
    }
}

/** 没有轮廓的地点（校门这类）、我的位置和起终点，各画一个点。 */
private fun DrawScope.drawSpots(state: CampusMapState, ground: Ground, marks: Marks, here: Pair<Double, Double>?, accent: Color) {
    fun dot(at: Offset, color: Color, radius: Float) {
        val p = state.toScreen(at)
        drawCircle(Color.White, radius + 2.dp.toPx(), p)
        drawCircle(color, radius, p)
    }
    val plane = state.plane
    ground.map.places.filter { it.outline.isEmpty() && marks.shows(it) }.forEach { place ->
        dot(plane.at(place), if (place === marks.selected) accent else placeColor(place.kind), 3.dp.toPx())
    }
    here?.let { (lat, lon) -> dot(plane.at(lat, lon), HereBlue, 6.dp.toPx()) }
    marks.start?.let { dot(plane.at(it), StartGreen, 6.dp.toPx()) }
    marks.end?.let { dot(plane.at(it), accent, 7.dp.toPx()) }
}

/** 名字：要紧的先占位置，挤不下的不写。 */
private fun DrawScope.drawLabels(state: CampusMapState, ground: Ground, marks: Marks, halo: Color, layout: (String) -> TextLayoutResult) {
    val screen = Rect(Offset.Zero, size)
    val taken = ArrayList<Rect>()
    ground.map.places.filter { marks.names(it, state.scale / density) }.sortedBy(marks::rank).forEach { place ->
        val at = state.toScreen(state.plane.at(place))
        if (at !in screen) return@forEach
        val text = layout(place.name)
        // 画着点的，名字写在点下面
        val dotted = place.outline.isEmpty() || place === marks.start || place === marks.end
        val top = if (dotted) at.y + 8.dp.toPx() else at.y - text.size.height / 2f
        val box = Rect(Offset(at.x - text.size.width / 2f, top), Size(text.size.width.toFloat(), text.size.height.toFloat()))
        if (place !in marks.pinned && taken.any { it.overlaps(box) }) return@forEach
        taken += box.inflate(3.dp.toPx())
        // 垫一圈底色，压在路和楼上也看得清
        drawText(text, halo, box.topLeft, drawStyle = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
        drawText(text, topLeft = box.topLeft)
    }
}

private class Shape(val place: CampusPlace, val path: Path, private val corners: List<Offset>) {
    private val box = Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
    val area = box.width * box.height

    operator fun contains(p: Offset): Boolean {
        if (!box.contains(p)) return false
        var inside = false
        var j = corners.lastIndex
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[j]
            val crosses = a.y > p.y != b.y > p.y
            if (crosses && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }
}

/** 各类地点的颜色，和 [CampusMapView] 一致。 */
internal fun placeColor(kind: PlaceKind): Color = when (kind) {
    PlaceKind.CANTEEN -> Color(0xFFF2A65A)
    PlaceKind.LIBRARY -> Color(0xFF7C8CF8)
    PlaceKind.DORM -> Color(0xFF9CC5A1)
    PlaceKind.SPORT -> Color(0xFF6CC3B5)
    PlaceKind.BUILDING -> Color(0xFFB8B8C8)
    else -> Color(0xFFCFCFCF)
}

/** 校内道路大约这么宽（米），放大以后按它画。 */
private const val ROAD_METERS = 3.5f

/** 每米到这么多 dp 时，所有地点都写名字；再小只写食堂、图书馆和校门。 */
private const val ALL_LABELS = 0.75f
private val MAIN_KINDS = setOf(PlaceKind.CANTEEN, PlaceKind.LIBRARY, PlaceKind.GATE)
private val HereBlue = Color(0xFF3482FF)
private val StartGreen = Color(0xFF2FA866)
