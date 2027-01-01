package com.xjtu.toolbox.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campusmap.CampusMapData
import com.xjtu.toolbox.campusmap.CampusPlace
import com.xjtu.toolbox.campusmap.PlaceKind
import com.xjtu.toolbox.campusmap.decodePolyline
import io.github.dzhz.ui.input.onWheelZoom
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth
import io.github.dzhz.ui.theme.AppFontFamily
import io.github.dzhz.ui.theme.DzhzColors
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.TextSizes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** 匿名 WGS-84 栅格瓦片加载接口（由上层可选注入；为空或失败时平滑退回离线矢量底图）。 */
fun interface MapTileLoader {
    suspend fun load(z: Int, x: Int, y: Int, dark: Boolean): ByteArray?
}

internal data class TileBounds(
    val northLat: Double,
    val westLon: Double,
    val southLat: Double,
    val eastLon: Double,
)

internal data class TileCoord(val z: Int, val x: Int, val y: Int, val dark: Boolean) {
    val key: String get() = "${if (dark) 'd' else 'l'}:$z:$x:$y"
}

/** 校区铺成一张平面：左上角是原点，单位米，往下为正；同时提供 Web Mercator 瓦片换算。 */
internal class MapPlane(private val map: CampusMapData) {
    val midLatRad: Double = (map.minLat + map.maxLat) / 2.0 * PI / 180.0
    private val metersPerLon = METERS_PER_DEGREE * cos(midLatRad)
    val size = Size(
        ((map.maxLon - map.minLon) * metersPerLon).toFloat(),
        ((map.maxLat - map.minLat) * METERS_PER_DEGREE).toFloat(),
    )

    fun at(lat: Double, lon: Double) = Offset(
        ((lon - map.minLon) * metersPerLon).toFloat(),
        ((map.maxLat - lat) * METERS_PER_DEGREE).toFloat(),
    )

    fun at(place: CampusPlace) = at(place.lat, place.lon)

    fun latLon(p: Offset): Pair<Double, Double> =
        Pair(map.maxLat - p.y / METERS_PER_DEGREE, map.minLon + p.x / metersPerLon)

    // 取景、绘制和命中测试共用投影后的楼宇轮廓。
    val outlines = map.places.filter { it.outline.isNotEmpty() }.associateWith { place ->
        decodePolyline(place.outline).map { (lat, lon) -> at(lat, lon) }
    }

    fun line(points: List<Pair<Double, Double>>, close: Boolean = false) =
        mapPath(points, close) { (lat, lon) -> at(lat, lon) }

    companion object {
        const val METERS_PER_DEGREE = 111_320.0
        private const val EARTH_CIRCUMFERENCE_M = 40_075_016.686

        fun slippyTileX(lon: Double, z: Int): Int {
            val n = 1 shl z
            return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        }

        fun slippyTileY(lat: Double, z: Int): Int {
            val n = 1 shl z
            val clampedLat = lat.coerceIn(-85.05112878, 85.05112878)
            val rad = clampedLat * PI / 180.0
            val y = (1.0 - asinh(tan(rad)) / PI) / 2.0 * n
            return floor(y).toInt().coerceIn(0, n - 1)
        }

        fun tileBoundsLatLon(z: Int, x: Int, y: Int): TileBounds {
            val n = (1 shl z).toDouble()
            val westLon = x / n * 360.0 - 180.0
            val eastLon = (x + 1) / n * 360.0 - 180.0
            val northLat = atan(sinh(PI * (1.0 - 2.0 * y / n))) * 180.0 / PI
            val southLat = atan(sinh(PI * (1.0 - 2.0 * (y + 1) / n))) * 180.0 / PI
            return TileBounds(northLat, westLon, southLat, eastLon)
        }

        fun tileZoomFor(midLatRad: Double, pxPerMeter: Float, density: Float): Int {
            val dpPerMeter = max(0.001f, pxPerMeter / max(0.5f, density))
            val z = floor(log2(EARTH_CIRCUMFERENCE_M * cos(midLatRad) * dpPerMeter / 256.0)).toInt()
            return z.coerceIn(13, 18)
        }
    }
}

private inline fun <T> mapPath(points: List<T>, closed: Boolean, project: (T) -> Offset) = Path().apply {
    points.forEachIndexed { i, point ->
        val p = project(point)
        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
    }
    if (closed) close()
}

/** 地图看到哪儿、放多大。换校区时另建一份。 */
@Stable
class CampusMapState internal constructor(map: CampusMapData) {
    internal val plane = MapPlane(map)

    /** 初始取景框：优先按校区边界内的主要建筑群居中，避免空置飞地把主校区挤偏。 */
    internal val initialFrame: Rect = run {
        val full = Rect(Offset.Zero, plane.size)
        val inside = map.places.filter { it.lon in map.minLon..map.maxLon && it.lat in map.minLat..map.maxLat }
        if (inside.size < 2) return@run full
        val first = plane.at(inside.first())
        val box = inside.fold(Rect(first, first)) { bounds, place ->
            // 按标注点筛选校内地点，但要保留楼体跨过边界的部分。
            plane.outlines[place].orEmpty().fold(bounds.with(plane.at(place))) { rect, corner -> rect.with(corner) }
        }
        if (box.width < plane.size.width * 0.3f && box.height < plane.size.height * 0.3f) return@run full
        val padX = box.width * 0.04f
        val padY = box.height * 0.04f
        Rect(box.left - padX, box.top - padY, box.right + padX, box.bottom + padY)
    }

    /** 画面中心对着平面上的哪一点。 */
    internal var center by mutableStateOf(initialFrame.center)

    /** 缩放倍数。1 倍时 [initialFrame] 刚好放进未遮挡区域。 */
    internal var zoom by mutableFloatStateOf(1f)

    /** 画面大小；量好之前是 [Size.Zero]。 */
    var view by mutableStateOf(Size.Zero)
        internal set

    /** 从画面顶端算起，顶栏、搜索栏和校区切换条一共盖住了多高。 */
    var topCover by mutableFloatStateOf(0f)

    /** 其中顶栏占的高度，这一截里一定看不见地图。 */
    var topInset by mutableFloatStateOf(0f)

    /** 底部面板盖住了多高：定位、框住路线与拖拽边界计算时往上让。 */
    var bottomCover by mutableFloatStateOf(0f)

    private var userMoved = false

    private val visibleTop: Float
        get() = topInset + (topCover - topInset).coerceIn(0f, belowBar * 0.45f)

    /** 顶栏以下的高度。 */
    private val belowBar: Float
        get() = (view.height - topInset).coerceAtLeast(0f)

    private val visibleBottom: Float
        get() = min(view.height - bottomCover, view.height).coerceAtLeast(visibleTop + belowBar * 0.2f)

    internal val visibleHeight: Float
        get() = max(1f, visibleBottom - visibleTop)

    private val baseScale: Float
        get() = if (view == Size.Zero) 1f else min(
            view.width / max(1f, initialFrame.width),
            visibleHeight / max(1f, initialFrame.height),
        )

    /** 每米多少像素。 */
    internal val scale: Float
        get() = baseScale * zoom

    internal fun toScreen(p: Offset) = (p - center) * scale + Offset(view.width / 2f, view.height / 2f)
    internal fun toPlane(p: Offset) = (p - Offset(view.width / 2f, view.height / 2f)) / scale + center

    /** 将未被顶部/底部遮挡的视口中心对齐到某个平面点时，[center] 需要额外偏移的向量。 */
    internal fun centerOffsetFromVisible(atScale: Float = scale): Offset {
        if (view == Size.Zero || atScale <= 0f || !atScale.isFinite()) return Offset.Zero
        val visibleCenterY = (visibleTop + visibleBottom) / 2f
        return Offset(0f, (view.height / 2f - visibleCenterY) / atScale)
    }

    /** 正在移过去的动画；手一碰就停，新的顶掉旧的。 */
    private var motion: Job? = null

    /** 校区核心范围（加上校区外地点和看过的位置）。 */
    internal var reach = map.places.fold(Rect(Offset.Zero, plane.size)) { all, place -> all.with(plane.at(place)) }
        private set

    /** 动态缩放下限：默认可缩小到 [MIN_ZOOM]，若当前路线/地点范围超出校区则继续放宽至能完整框住。 */
    internal val minZoom: Float
        get() {
            if (view == Size.Zero) return MIN_ZOOM
            val base = baseScale
            if (base <= 0f || !base.isFinite()) return MIN_ZOOM
            val fitReach = min(
                view.width * 0.8f / max(reach.width, MIN_SPAN),
                visibleHeight * 0.72f / max(reach.height, MIN_SPAN),
            )
            return (fitReach / base).coerceIn(ABSOLUTE_MIN_ZOOM, MIN_ZOOM)
        }

    internal fun syncLayout(nextView: Size, nextTop: Float = topCover, nextBottom: Float = bottomCover) {
        view = nextView
        topCover = nextTop
        bottomCover = nextBottom
        if (nextView != Size.Zero && !userMoved && motion == null) {
            center = initialFrame.center + centerOffsetFromVisible()
        }
    }

    internal fun moveBy(pan: Offset) {
        if (!pan.x.isFinite() || !pan.y.isFinite() || scale <= 0f) return
        userMoved = true
        motion?.cancel()
        center = bounded(center - pan / scale)
    }

    internal fun zoomAround(at: Offset, factor: Float) {
        if (!at.x.isFinite() || !at.y.isFinite() || !factor.isFinite() || factor <= 0f) return
        userMoved = true
        motion?.cancel()
        val fixed = toPlane(at)
        zoom = (zoom * factor).coerceIn(minZoom, MAX_ZOOM)
        center = bounded(center + fixed - toPlane(at))
    }

    /** 动态边界：以未遮挡区域中心为准，四周允许 25% 留白，确保边缘校门也能拖到视野中央而不致拖飞整个校区。 */
    internal fun bounded(candidateCenter: Offset, atScale: Float = scale): Offset {
        if (view == Size.Zero || atScale <= 0f || !atScale.isFinite()) {
            return Offset(
                candidateCenter.x.coerceIn(reach.left, reach.right),
                candidateCenter.y.coerceIn(reach.top, reach.bottom),
            )
        }
        val offset = centerOffsetFromVisible(atScale)
        val focus = candidateCenter - offset
        val padX = view.width * EDGE_MARGIN_FRACTION / atScale
        val padY = visibleHeight * EDGE_MARGIN_FRACTION / atScale
        val clampedFocus = Offset(
            focus.x.coerceIn(reach.left - padX, reach.right + padX),
            focus.y.coerceIn(reach.top - padY, reach.bottom + padY),
        )
        return clampedFocus + offset
    }

    private fun Rect.with(p: Offset) = Rect(min(left, p.x), min(top, p.y), max(right, p.x), max(bottom, p.y))

    /** 放大或缩小一档。 */
    suspend fun zoomBy(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        userMoved = true
        val nextZoom = (zoom * factor).coerceIn(minZoom, MAX_ZOOM)
        glide(bounded(center, baseScale * nextZoom), nextZoom)
    }

    /** 移到能把这些点都看见的位置；只有一个点时放大到看得清楼。 */
    suspend fun show(points: List<Pair<Double, Double>>) {
        if (points.isEmpty() || view == Size.Zero) return
        userMoved = true
        val spots = points.map { (lat, lon) -> plane.at(lat, lon) }
        reach = spots.fold(reach) { all, p -> all.with(p) }
        val box = Rect(spots.minOf { it.x }, spots.minOf { it.y }, spots.maxOf { it.x }, spots.maxOf { it.y })
        val base = baseScale
        val room = Size(view.width * 0.8f, visibleHeight * 0.72f)
        val fit = min(room.width / max(box.width, MIN_SPAN), room.height / max(box.height, MIN_SPAN))
        val next = (fit / base).coerceIn(minZoom, MAX_ZOOM)
        val targetScale = base * next
        glide(bounded(box.center + centerOffsetFromVisible(targetScale), targetScale), next)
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
        const val ABSOLUTE_MIN_ZOOM = 0.2f
        const val MIN_ZOOM = 0.35f
        const val MAX_ZOOM = 12f
        const val EDGE_MARGIN_FRACTION = 0.25f

        /** 一个点四周至少露出这么多米。 */
        const val MIN_SPAN = 220f
    }
}

@Composable
fun rememberCampusMapState(map: CampusMapData): CampusMapState = remember(map) { CampusMapState(map) }

private class Flight<V>(val deferred: Deferred<V?>, var waiters: Int = 0)

/** 本地单飞请求协调器：相同键并发请求只发一次，最后一个等待者取消时立即取消底层请求。 */
internal class TileSingleFlight<V>(private val scope: CoroutineScope) {
    private val mutex = Mutex()
    private val inFlight = HashMap<String, Flight<V>>()

    suspend fun load(key: String, producer: suspend () -> V?): V? {
        val flight = acquireFlight(key, producer)
        flight.deferred.start()
        return try {
            flight.deferred.await()
        } finally {
            releaseFlight(key, flight)
        }
    }

    private suspend fun acquireFlight(key: String, producer: suspend () -> V?): Flight<V> =
        mutex.withLock {
            val existing = inFlight[key]
            if (existing != null && !existing.deferred.isCancelled) {
                existing.waiters++
                return@withLock existing
            }
            lateinit var created: Flight<V>
            val deferred = scope.async(start = CoroutineStart.LAZY) {
                runProducer(key, producer) { created }
            }
            created = Flight(deferred, waiters = 1)
            inFlight[key] = created
            created
        }

    private suspend fun runProducer(key: String, producer: suspend () -> V?, self: () -> Flight<V>): V? =
        try {
            producer()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (inFlight[key] === self()) inFlight.remove(key)
                }
            }
        }

    private suspend fun releaseFlight(key: String, flight: Flight<V>) {
        val toCancel = withContext(NonCancellable) {
            mutex.withLock {
                flight.waiters--
                if (flight.waiters <= 0 && inFlight[key] === flight) {
                    inFlight.remove(key)
                    flight.deferred
                } else null
            }
        }
        toCancel?.cancel()
    }
}

private data class TileRange(val x0: Int, val x1: Int, val y0: Int, val y1: Int) {
    val count: Long get() = (x1 - x0 + 1L) * (y1 - y0 + 1L)
}

private fun tileRangeForZoom(west: Double, east: Double, north: Double, south: Double, z: Int): TileRange = TileRange(
    x0 = MapPlane.slippyTileX(west, z),
    x1 = MapPlane.slippyTileX(east, z),
    y0 = MapPlane.slippyTileY(north, z),
    y1 = MapPlane.slippyTileY(south, z),
)

internal fun hasCompleteTileCoverage(tiles: List<TileCoord>, hasExactTile: (String) -> Boolean): Boolean =
    tiles.isNotEmpty() && tiles.all { hasExactTile(it.key) }

internal fun computeVisibleTiles(
    showUnderlay: Boolean,
    hasLoader: Boolean,
    state: CampusMapState,
    isDark: Boolean,
    density: Float,
): List<TileCoord> {
    if (!showUnderlay || !hasLoader || state.view == Size.Zero) return emptyList()
    val plane = state.plane
    var z = MapPlane.tileZoomFor(plane.midLatRad, state.scale, density)
    val nw = plane.latLon(state.toPlane(Offset.Zero))
    val se = plane.latLon(state.toPlane(Offset(state.view.width, state.view.height)))
    val west = min(nw.second, se.second)
    val east = max(nw.second, se.second)
    val north = max(nw.first, se.first)
    val south = min(nw.first, se.first)
    var range = tileRangeForZoom(west, east, north, south, z)
    while (z > MIN_FALLBACK_TILE_ZOOM && range.count > MAX_VISIBLE_TILES) {
        z--
        range = tileRangeForZoom(west, east, north, south, z)
    }
    return buildList {
        for (tx in range.x0..range.x1) {
            for (ty in range.y0..range.y1) {
                add(TileCoord(z, tx, ty, isDark))
            }
        }
    }
}

/**
 * 能拖、能缩放、能点地点的校区地图。[selected] 填成主色；[route] 是要画的路线；[start]、[end]、[here] 各画一个点。
 * [kind] 不为空时只突出那一类。传入 [tileLoader] 且 [showUnderlay] 为 true（默认 false）时，底部叠加匿名 WGS-84 联网瓦片，
 * 离线或关闭时自动退回打包的周边绿地、水体、建筑与路网矢量骨架。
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
    tileLoader: MapTileLoader? = null,
    showUnderlay: Boolean = DEFAULT_SHOW_UNDERLAY,
) {
    val plane = state.plane
    val ground = remember(map) { Ground(map, plane) }
    val routePath = remember(map, route) { route.takeIf { it.size > 1 }?.let { plane.line(it) } }
    val colors = DzhzTheme.colors
    val isDark = colors.page.luminance() < 0.5f
    val measurer = rememberTextMeasurer()
    val labels = remember(map, measurer, colors.ink) { HashMap<String, TextLayoutResult>() }
    val roadLabels = remember(map, measurer, colors.muted) { HashMap<String, TextLayoutResult>() }
    val subwayLabels = remember(map, measurer, isDark) { HashMap<String, TextLayoutResult>() }
    val density = LocalDensity.current
    val pick by rememberUpdatedState(onPick)
    val marks by rememberUpdatedState(Marks(selected, kind, start, end))
    val activeLoader by rememberUpdatedState(tileLoader)
    val tileScope = rememberCoroutineScope()

    val tileCache = remember { BitmapLruCache(budgetBytes = 24L * 1024 * 1024) }
    val tileLoads = remember(tileScope) { TileSingleFlight<ImageBitmap>(tileScope) }
    var tileTick by remember { mutableIntStateOf(0) }

    // 换校区时 state 换了、画面大小没变，要把大小交给新的那份，并在快照中读取以保证触发重组
    var size by remember { mutableStateOf(Size.Zero) }
    val viewSize = size
    SideEffect { if (viewSize != Size.Zero) state.syncLayout(viewSize) }

    // 计算当前视口可见瓦片并异步加载（网络失败静默降级为离线矢量底图）
    val visibleTiles = remember(
        showUnderlay, tileLoader != null, state.view, state.center, state.zoom, state.scale, isDark, density.density,
    ) {
        computeVisibleTiles(showUnderlay, tileLoader != null, state, isDark, density.density)
    }

    LaunchedEffect(visibleTiles) {
        if (!showUnderlay) return@LaunchedEffect
        val loader = activeLoader ?: return@LaunchedEffect
        val missing = visibleTiles.filter { tileCache[it.key] == null }
        if (missing.isEmpty()) return@LaunchedEffect
        coroutineScope {
            missing.forEach { coord ->
                launch {
                    try {
                        val bmp = tileLoads.load(coord.key) {
                            val bytes = loader.load(coord.z, coord.x, coord.y, coord.dark) ?: return@load null
                            decodeImageForWidth(bytes, 512)
                        }
                        if (bmp != null) {
                            tileCache[coord.key] = bmp
                            tileTick++
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Offline or rate-limited; gracefully remain on vector base map.
                    }
                }
            }
        }
    }

    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .onSizeChanged {
                val next = Size(it.width.toFloat(), it.height.toFloat())
                size = next
                state.syncLayout(next)
            }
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
        // 读取 tileTick 确保瓦片解码完成后触发重绘
        @Suppress("UNUSED_EXPRESSION")
        tileTick
        drawRect(colors.page)
        val hasTiles = visibleTiles.isNotEmpty() && drawTiles(state, visibleTiles, tileCache)
        drawGround(state, ground, routePath, marks, colors, isDark, hasTiles)
        drawSpots(state, ground, marks, here, colors.accent, isDark, hasTiles)
        drawLabels(
            state = state,
            ground = ground,
            marks = marks,
            halo = colors.card,
            underlayDrawn = hasTiles,
            layout = { text ->
                labels.getOrPut(text) {
                    measurer.measure(
                        text,
                        TextStyle(fontFamily = AppFontFamily, color = colors.ink, fontSize = TextSizes.Note, fontWeight = FontWeight.Medium),
                    )
                }
            },
            roadLayout = { text ->
                roadLabels.getOrPut(text) {
                    measurer.measure(
                        text,
                        TextStyle(fontFamily = AppFontFamily, color = colors.muted, fontSize = TextSizes.Note * 0.88f, fontWeight = FontWeight.Normal),
                    )
                }
            },
            subwayLayout = { text ->
                subwayLabels.getOrPut(text) {
                    measurer.measure(
                        text,
                        TextStyle(
                            fontFamily = AppFontFamily,
                            color = if (isDark) SubwayTextDark else SubwayTextLight,
                            fontSize = TextSizes.Note * 0.84f,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            },
        )
    }
}

private fun DrawScope.drawTiles(
    state: CampusMapState,
    tiles: List<TileCoord>,
    cache: BitmapLruCache,
): Boolean {
    var allExact = hasCompleteTileCoverage(tiles) { cache[it] != null }
    for (tile in tiles) {
        val bounds = MapPlane.tileBoundsLatLon(tile.z, tile.x, tile.y)
        val tl = state.toScreen(state.plane.at(bounds.northLat, bounds.westLon))
        val br = state.toScreen(state.plane.at(bounds.southLat, bounds.eastLon))
        val dstLeft = tl.x.roundToInt()
        val dstTop = tl.y.roundToInt()
        val dstW = max(1, br.x.roundToInt() - dstLeft)
        val dstH = max(1, br.y.roundToInt() - dstTop)

        val exact = cache[tile.key]
        if (exact != null) {
            drawImage(
                image = exact,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(exact.width, exact.height),
                dstOffset = IntOffset(dstLeft, dstTop),
                dstSize = IntSize(dstW, dstH),
            )
            continue
        }
        allExact = false
        drawParentTilePlaceholder(tile, cache, dstLeft, dstTop, dstW, dstH)
    }
    return allExact
}

/** 父级瓦片象限占位，减少缩放时闪烁（不视为当前缩放级的完整覆盖）。 */
private fun DrawScope.drawParentTilePlaceholder(
    tile: TileCoord,
    cache: BitmapLruCache,
    dstLeft: Int,
    dstTop: Int,
    dstW: Int,
    dstH: Int,
) {
    if (tile.z <= MIN_FALLBACK_TILE_ZOOM) return
    val parent = TileCoord(tile.z - 1, tile.x shr 1, tile.y shr 1, tile.dark)
    val parentBmp = cache[parent.key] ?: return
    val halfW = max(1, parentBmp.width / 2)
    val halfH = max(1, parentBmp.height / 2)
    val srcX = if (tile.x % 2 == 0) 0 else halfW
    val srcY = if (tile.y % 2 == 0) 0 else halfH
    drawImage(
        image = parentBmp,
        srcOffset = IntOffset(srcX, srcY),
        srcSize = IntSize(halfW, halfH),
        dstOffset = IntOffset(dstLeft, dstTop),
        dstSize = IntSize(dstW, dstH),
    )
}

/** 一个校区画在平面上的底图：边界、主次道路、周边绿地/水体/建筑/路网、未命名建筑轮廓与命名建筑。 */
private class Ground(val map: CampusMapData, private val plane: MapPlane) {
    val boundary = map.boundary.map { plane.line(decodePolyline(it), close = true) }
    val outerParks = map.outerParks.map { plane.line(decodePolyline(it), close = true) }
    val outerWater = map.outerWater.map { plane.line(decodePolyline(it), close = true) }
    val outerBuildingShapes = map.outerBuildings.map { plane.line(decodePolyline(it), close = true) }
    val outerRoads = map.outerPaths.map { plane.line(decodePolyline(it)) }
    val outerMainRoads = map.outerMainPaths.map { plane.line(decodePolyline(it)) }
    val mainRoads = map.mainPaths.map { plane.line(decodePolyline(it)) }
    private val mainPathSet = map.mainPaths.toHashSet()
    val footRoads = map.paths.filterNot { it in mainPathSet }.map { plane.line(decodePolyline(it)) }
    val unnamedShapes = map.unnamedBuildings.map { plane.line(decodePolyline(it), close = true) }
    val shapes = plane.outlines.map { (place, corners) ->
        Shape(place, mapPath(corners, closed = true) { it }, corners)
    }
    val shapeAreas: Map<CampusPlace, Float> = shapes.associate { it.place to it.area }

    /** 先认画在楼上面的点（[dot] 米内），再看点在哪栋楼里（套着的取小的），都不是就找 [reach] 米内最近的一个。 */
    fun placeAt(p: Offset, dot: Float, reach: Float, shown: (CampusPlace) -> Boolean): CampusPlace? =
        nearest(p, dot) { it.outline.isEmpty() && shown(it) } ?: shapes.filter { p in it }.minByOrNull { it.area }?.place ?: nearest(p, reach) { true }

    private fun nearest(p: Offset, within: Float, of: (CampusPlace) -> Boolean): CampusPlace? =
        map.places.filter { of(it) && distance(it, p) <= within }.minByOrNull { distance(it, p) }

    private fun distance(place: CampusPlace, p: Offset) = (plane.at(place) - p).getDistance()
}

/** 地图上要突出的地点与 4 级渐进标注策略。 */
private class Marks(val selected: CampusPlace?, val kind: PlaceKind?, val start: CampusPlace?, val end: CampusPlace?) {
    val pinned = setOfNotNull(selected, start, end)

    fun shows(place: CampusPlace) = kind == null || place.kind == kind || place === selected

    /** 名字先写哪个：钉住的、主干地标、一般楼栋/运动场、宿舍/商户/分区。 */
    fun rank(place: CampusPlace, area: Float = 0f) = when {
        place in pinned -> 0
        place.kind in MAIN_KINDS || place.name in KEY_LANDMARKS || area >= MAJOR_BUILDING_AREA_M2 -> 1
        place.kind in MID_KINDS && !isSubWing(place.name) -> 2
        else -> 3
    }

    /** 每米 [perMeter] 个 dp 时，这个地点写不写名字。 */
    fun names(place: CampusPlace, perMeter: Float, area: Float = 0f) = when {
        place in pinned -> true
        kind != null -> place.kind == kind
        else -> when (rank(place, area)) {
            0, 1 -> true
            2 -> perMeter >= MID_LABELS
            else -> perMeter >= ALL_LABELS
        }
    }

    private fun isSubWing(name: String): Boolean =
        name.endsWith("东翼") || name.endsWith("西翼") || name.contains("待核") // l10n-ignore
}

private fun mapStroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.drawGround(
    state: CampusMapState,
    ground: Ground,
    route: Path?,
    marks: Marks,
    colors: DzhzColors,
    isDark: Boolean,
    underlayDrawn: Boolean,
) {
    val s = state.scale
    val origin = state.toScreen(Offset.Zero)
    withTransform({ translate(origin.x, origin.y); scale(s, s, Offset.Zero) }) {
        // 无瓦片时用离线周边底图（绿地、水体、建筑、次级道路与主干道）填充校区外区域
        if (!underlayDrawn) drawOuterSurroundings(ground, s, colors, isDark)
        drawCampusPolygons(ground, s, colors, isDark, underlayDrawn)
        drawCampusRoads(ground, s, colors, isDark)
        drawRouteAndMarkers(ground, route, s, marks, colors)
    }
}

private fun DrawScope.drawOuterSurroundings(
    ground: Ground,
    s: Float,
    colors: DzhzColors,
    isDark: Boolean,
) {
    val parkFill = if (isDark) OuterParkDark else OuterParkLight
    ground.outerParks.forEach { drawPath(it, parkFill) }
    val waterFill = if (isDark) OuterWaterDark else OuterWaterLight
    ground.outerWater.forEach { drawPath(it, waterFill) }
    drawOuterBuildings(ground.outerBuildingShapes, s, colors, isDark)
    drawOuterRoads(ground, s, colors, isDark)
}

private fun DrawScope.drawOuterBuildings(
    shapes: List<Path>,
    s: Float,
    colors: DzhzColors,
    isDark: Boolean,
) {
    if (shapes.isEmpty()) return
    val obFill = colors.outline.copy(alpha = if (isDark) 0.14f else 0.10f)
    val obStroke = mapStroke(max(0.5.dp.toPx() / s, 0.7f))
    val obStrokeColor = colors.outline.copy(alpha = if (isDark) 0.22f else 0.15f)
    shapes.forEach {
        drawPath(it, obFill)
        drawPath(it, obStrokeColor, style = obStroke)
    }
}

private fun DrawScope.drawOuterRoads(
    ground: Ground,
    s: Float,
    colors: DzhzColors,
    isDark: Boolean,
) {
    val outerStroke = mapStroke(max(1.0.dp.toPx() / s, OUTER_ROAD_METERS))
    val outerColor = colors.outline.copy(alpha = if (isDark) 0.26f else 0.20f)
    ground.outerRoads.forEach { drawPath(it, outerColor, style = outerStroke) }
    if (ground.outerMainRoads.isEmpty()) return
    val outerCasing = mapStroke(max(2.3.dp.toPx() / s, OUTER_MAIN_CASING_METERS))
    val outerInner = mapStroke(max(1.4.dp.toPx() / s, OUTER_MAIN_INNER_METERS))
    val casingColor = colors.outline.copy(alpha = if (isDark) 0.42f else 0.34f)
    val outerInnerColor = if (isDark) colors.card.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.72f)
    ground.outerMainRoads.forEach { drawPath(it, casingColor, style = outerCasing) }
    ground.outerMainRoads.forEach { drawPath(it, outerInnerColor, style = outerInner) }
}

private fun DrawScope.drawCampusPolygons(
    ground: Ground,
    s: Float,
    colors: DzhzColors,
    isDark: Boolean,
    underlayDrawn: Boolean,
) {
    // 校界高亮：有在线底图时半透明叠加，离线时实色高亮
    val boundaryFill = if (underlayDrawn) {
        colors.card.copy(alpha = if (isDark) 0.56f else 0.68f)
    } else {
        colors.card
    }
    val boundaryStroke = mapStroke(
        if (underlayDrawn) max(2.dp.toPx() / s, 3f) else max(1.5.dp.toPx() / s, 2f),
    )
    val boundaryStrokeColor = if (underlayDrawn) colors.accent.copy(alpha = 0.42f) else colors.outline.copy(alpha = 0.36f)
    ground.boundary.forEach {
        drawPath(it, boundaryFill)
        drawPath(it, boundaryStrokeColor, style = boundaryStroke)
    }
}

private fun DrawScope.drawCampusRoads(
    ground: Ground,
    s: Float,
    colors: DzhzColors,
    isDark: Boolean,
) {
    // 支路/步道
    val footStroke = mapStroke(max(1.1.dp.toPx() / s, FOOT_ROAD_METERS))
    ground.footRoads.forEach { drawPath(it, colors.outline.copy(alpha = 0.36f), style = footStroke) }
    // 主干道（外描边 + 内填充双层层次）
    if (ground.mainRoads.isEmpty()) return
    val casing = mapStroke(max(2.8.dp.toPx() / s, MAIN_ROAD_CASING_METERS))
    val inner = mapStroke(max(1.8.dp.toPx() / s, MAIN_ROAD_INNER_METERS))
    val innerColor = (if (isDark) colors.card else Color.White).copy(alpha = 0.90f)
    ground.mainRoads.forEach { drawPath(it, colors.outline.copy(alpha = 0.58f), style = casing) }
    ground.mainRoads.forEach { drawPath(it, innerColor, style = inner) }
}

private fun DrawScope.drawRouteAndMarkers(
    ground: Ground,
    route: Path?,
    s: Float,
    marks: Marks,
    colors: DzhzColors,
) {
    // 未命名建筑底图轮廓
    val uFill = colors.outline.copy(alpha = 0.14f)
    val uStroke = mapStroke(max(0.7.dp.toPx() / s, 0.8f))
    val uStrokeColor = colors.outline.copy(alpha = 0.24f)
    ground.unnamedShapes.forEach {
        drawPath(it, uFill)
        drawPath(it, uStrokeColor, style = uStroke)
    }

    // 命名建筑轮廓（含边界描边提高对比度）
    val normalStroke = mapStroke(max(0.9.dp.toPx() / s, 1.0f))
    val selectedStroke = mapStroke(max(2.dp.toPx() / s, 2.2f))
    ground.shapes.forEach { shape ->
        val isSelected = shape.place === marks.selected
        val isShown = marks.shows(shape.place)
        val fill = when {
            isSelected -> colors.accent.copy(alpha = 0.90f)
            isShown -> placeColor(shape.place.kind).copy(alpha = 0.68f)
            else -> placeColor(shape.place.kind).copy(alpha = 0.18f)
        }
        drawPath(shape.path, fill)
        if (isSelected) {
            drawPath(shape.path, colors.accent, style = selectedStroke)
        } else if (isShown) {
            drawPath(shape.path, colors.ink.copy(alpha = 0.22f), style = normalStroke)
        }
    }

    route?.let {
        drawPath(it, colors.card, style = mapStroke(7.dp.toPx() / s))
        drawPath(it, colors.accent, style = mapStroke(4.5.dp.toPx() / s))
    }
}

/** 没有轮廓的地点（校门、分区这类）、周边地铁站、我的位置和起终点，各画一个点。 */
private fun DrawScope.drawSpots(
    state: CampusMapState,
    ground: Ground,
    marks: Marks,
    here: Pair<Double, Double>?,
    accent: Color,
    isDark: Boolean,
    underlayDrawn: Boolean,
) {
    fun dot(at: Offset, color: Color, radius: Float) {
        val p = state.toScreen(at)
        drawCircle(Color.White, radius + 2.dp.toPx(), p)
        drawCircle(color, radius, p)
    }
    val plane = state.plane
    if (!underlayDrawn && ground.map.subwayStops.isNotEmpty()) {
        val stopColor = if (isDark) SubwayDark else SubwayLight
        val r = 4.dp.toPx()
        val ring = 1.5.dp.toPx()
        ground.map.subwayStops.forEach { stop ->
            val p = state.toScreen(plane.at(stop))
            drawCircle(Color.White.copy(alpha = if (isDark) 0.85f else 0.95f), r + ring, p)
            drawCircle(stopColor, r, p)
        }
    }
    ground.map.places.filter { it.outline.isEmpty() && marks.shows(it) }.forEach { place ->
        dot(plane.at(place), if (place === marks.selected) accent else placeColor(place.kind), 3.dp.toPx())
    }
    here?.let { (lat, lon) -> dot(plane.at(lat, lon), HereBlue, 6.dp.toPx()) }
    marks.start?.let { dot(plane.at(it), StartGreen, 6.dp.toPx()) }
    marks.end?.let { dot(plane.at(it), accent, 7.dp.toPx()) }
}

/** 名字：按 4 级优先级依次占位置，挤不下的不写；中等缩放以上附主干道路名；无瓦片时补充周边道路名与地铁站名。 */
private fun DrawScope.drawLabels(
    state: CampusMapState,
    ground: Ground,
    marks: Marks,
    halo: Color,
    underlayDrawn: Boolean,
    layout: (String) -> TextLayoutResult,
    roadLayout: (String) -> TextLayoutResult,
    subwayLayout: (String) -> TextLayoutResult,
) {
    val screen = Rect(Offset.Zero, size)
    val perMeter = state.scale / density
    val taken = ArrayList<Rect>()
    drawCampusPlaceLabels(state, ground, marks, halo, perMeter, screen, taken, layout)
    // 中等缩放起绘制校内主干道名称
    if (marks.kind == null && perMeter >= MID_LABELS) {
        drawOuterLabels(state, ground.map.roadNames, halo, screen, taken, roadLayout)
    }
    // 无瓦片时绘制周边地铁站与周边主干道名称（避让校内标注）
    if (!underlayDrawn && marks.kind == null) {
        drawSubwayStopLabels(state, ground.map.subwayStops, halo, screen, taken, subwayLayout)
        drawOuterLabels(state, ground.map.outerRoadNames, halo, screen, taken, roadLayout)
    }
}

private fun DrawScope.drawHaloLabel(text: TextLayoutResult, topLeft: Offset, halo: Color, strokeDp: Float) {
    drawText(text, halo, topLeft, drawStyle = Stroke(strokeDp.dp.toPx(), join = StrokeJoin.Round))
    // 安卓的文字画笔不给画法就沿用上一次的，正文会被当成描边再描粗一遍，要写明是填充
    drawText(text, topLeft = topLeft, drawStyle = Fill)
}

private fun DrawScope.placeLabelTop(place: CampusPlace, marks: Marks, y: Float, textHeight: Float): Float {
    val dotted = place.outline.isEmpty() || place === marks.start || place === marks.end
    return if (dotted) y + 8.dp.toPx() else y - textHeight / 2f
}

private fun DrawScope.drawCampusPlaceLabels(
    state: CampusMapState,
    ground: Ground,
    marks: Marks,
    halo: Color,
    perMeter: Float,
    screen: Rect,
    taken: MutableList<Rect>,
    layout: (String) -> TextLayoutResult,
) {
    val ranked = ground.map.places
        .map { it to (ground.shapeAreas[it] ?: 0f) }
        .filter { (place, area) -> marks.names(place, perMeter, area) }
        .sortedBy { (place, area) -> marks.rank(place, area) }
    ranked.forEach { (place, _) ->
        val at = state.toScreen(state.plane.at(place))
        if (at !in screen) return@forEach
        val text = layout(place.name)
        val top = placeLabelTop(place, marks, at.y, text.size.height.toFloat())
        val box = Rect(Offset(at.x - text.size.width / 2f, top), Size(text.size.width.toFloat(), text.size.height.toFloat()))
        if (place !in marks.pinned && taken.any { it.overlaps(box) }) return@forEach
        taken += box.inflate(3.dp.toPx())
        drawHaloLabel(text, box.topLeft, halo, 2.5f)
    }
}

private fun DrawScope.drawSubwayStopLabels(
    state: CampusMapState,
    stops: List<CampusPlace>,
    halo: Color,
    screen: Rect,
    taken: MutableList<Rect>,
    subwayLayout: (String) -> TextLayoutResult,
) {
    stops.forEach { stop ->
        val at = state.toScreen(state.plane.at(stop))
        if (at !in screen) return@forEach
        val text = subwayLayout(stop.name)
        val box = Rect(
            Offset(at.x - text.size.width / 2f, at.y + 6.dp.toPx()),
            Size(text.size.width.toFloat(), text.size.height.toFloat()),
        )
        if (taken.any { it.overlaps(box) }) return@forEach
        taken += box.inflate(2.dp.toPx())
        drawHaloLabel(text, box.topLeft, halo, 2.5f)
    }
}

private fun DrawScope.drawOuterLabels(
    state: CampusMapState,
    roads: List<CampusPlace>,
    halo: Color,
    screen: Rect,
    taken: MutableList<Rect>,
    roadLayout: (String) -> TextLayoutResult,
) {
    roads.forEach { road ->
        val at = state.toScreen(state.plane.at(road))
        if (at !in screen) return@forEach
        val text = roadLayout(road.name)
        val box = Rect(
            Offset(at.x - text.size.width / 2f, at.y - text.size.height / 2f),
            Size(text.size.width.toFloat(), text.size.height.toFloat()),
        )
        if (taken.any { it.overlaps(box) }) return@forEach
        taken += box.inflate(2.dp.toPx())
        drawHaloLabel(text, box.topLeft, halo, 2.5f)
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

internal const val DEFAULT_SHOW_UNDERLAY = false
internal const val MAX_VISIBLE_TILES = 42
internal const val MIN_FALLBACK_TILE_ZOOM = 10
private const val OUTER_ROAD_METERS = 2.8f
private const val OUTER_MAIN_CASING_METERS = 5.4f
private const val OUTER_MAIN_INNER_METERS = 3.4f
private const val FOOT_ROAD_METERS = 2.4f
private const val MAIN_ROAD_CASING_METERS = 6.2f
private const val MAIN_ROAD_INNER_METERS = 4.2f
private const val MAJOR_BUILDING_AREA_M2 = 2200f

private val OuterParkLight = Color(0xFFDDEBD8).copy(alpha = 0.65f)
private val OuterParkDark = Color(0xFF233628).copy(alpha = 0.55f)
private val OuterWaterLight = Color(0xFFCEE3F4).copy(alpha = 0.72f)
private val OuterWaterDark = Color(0xFF1F3447).copy(alpha = 0.65f)
private val SubwayLight = Color(0xFF4A6FA5)
private val SubwayDark = Color(0xFF7CA3DE)
private val SubwayTextLight = Color(0xFF365582)
private val SubwayTextDark = Color(0xFF9FBDE8)

/** 中等缩放（perMeter dp）：显示一般教学楼、运动场和主干道路名。 */
private const val MID_LABELS = 0.42f

/** 放大到足够细时，显示宿舍、商店、分区与全部地点名。 */
private const val ALL_LABELS = 0.72f

private val MAIN_KINDS = setOf(PlaceKind.CANTEEN, PlaceKind.LIBRARY, PlaceKind.GATE)
private val MID_KINDS = setOf(PlaceKind.BUILDING, PlaceKind.SPORT, PlaceKind.LANDMARK)
private val KEY_LANDMARKS = setOf(
    "主楼A座", "主楼E座", "涵英楼", "敏行楼", "力行楼", "躬行楼", "泓理楼", // l10n-ignore
    "教一楼", "教二楼", "中心一楼", "东一楼", "西一楼", "思源活动中心", "西迁博物馆", "综合楼", // l10n-ignore
)
private val HereBlue = Color(0xFF3482FF)
private val StartGreen = Color(0xFF2FA866)
