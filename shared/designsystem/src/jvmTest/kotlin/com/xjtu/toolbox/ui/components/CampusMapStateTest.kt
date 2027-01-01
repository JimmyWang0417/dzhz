package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.campusmap.decodePolyline
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private object ImmediateFrameClock : MonotonicFrameClock {
    private var frameNanos = 0L
    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        frameNanos += 16_000_000L
        return onFrame(frameNanos)
    }
}

class CampusMapStateTest {

    @Test
    fun `兴庆校区初始视野按建筑群水平居中且东西边缘均可见`() {
        val map = CampusMaps.of("兴庆校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(1280f, 2832f), nextTop = 320f, nextBottom = 380f)

        val inside = map.places.filter { it.lon in map.minLon..map.maxLon && it.lat in map.minLat..map.maxLat }
            .flatMap { place ->
                listOf(state.plane.at(place)) + decodePolyline(place.outline).map { (lat, lon) -> state.plane.at(lat, lon) }
            }
        val minX = state.toScreen(Offset(inside.minOf { it.x }, 0f)).x
        val maxX = state.toScreen(Offset(inside.maxOf { it.x }, 0f)).x
        val screenCenter = (minX + maxX) / 2f
        assertTrue(abs(screenCenter - 640f) < 1f, "expected centered x=640, got $screenCenter (minX=$minX, maxX=$maxX)")
        assertTrue(minX >= 0f && maxX <= 1280f, "buildings clipped: minX=$minX, maxX=$maxX")
    }

    @Test
    fun `曲江校区初始视野完整显示西一楼和西五楼轮廓`() {
        val map = CampusMaps.of("曲江校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(1080f, 2400f), nextTop = 220f, nextBottom = 320f)

        for (name in listOf("西一楼", "西五楼")) {
            val outline = decodePolyline(map.places.single { it.name == name }.outline)
            assertTrue(outline.isNotEmpty(), "$name 缺少轮廓")
            for ((lat, lon) in outline) {
                val point = state.toScreen(state.plane.at(lat, lon))
                assertTrue(point.x in 0f..1080f && point.y in 220f..2080f, "$name 轮廓被裁切 $point")
            }
        }
    }

    @Test
    fun `所有校区初始视野缩放有效且保持居中`() {
        for (map in CampusMaps.all) {
            val state = CampusMapState(map)
            state.syncLayout(Size(1080f, 2400f), nextTop = 220f, nextBottom = 320f)
            assertTrue(state.scale.isFinite() && state.scale > 0f, "${map.campus} invalid scale=${state.scale}")
            val frameCenter = state.toScreen(state.initialFrame.center)
            assertTrue(abs(frameCenter.x - 540f) < 1f, "${map.campus} frame center x=${frameCenter.x}")
        }
    }

    @Test
    fun `横屏矮窗口里，顶栏遮住的部分不算进看得见的范围`() {
        val state = CampusMapState(CampusMaps.of("兴庆校区")!!)
        state.topInset = 220f
        state.syncLayout(Size(2400f, 1080f), nextTop = 670f, nextBottom = 0f)
        // 顶栏 220，加上搜索栏最多占剩下高度的 45%
        assertEquals(1080f - 220f - 860f * 0.45f, state.visibleHeight, 0.5f)
    }

    @Test
    fun `动态边界允许边缘移到未遮挡视口中心，同时不会拖飞整个校区`() {
        val map = CampusMaps.of("兴庆校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(1080f, 2400f), nextTop = 220f, nextBottom = 420f)
        state.zoom = 3f

        val visibleCenterY = (220f + (2400f - 420f)) / 2f
        val offset = state.centerOffsetFromVisible()

        // 四个极端边缘都能居中到未被顶部/底部遮挡的区域
        for (edge in listOf(
            Offset(state.reach.left, state.reach.center.y),
            Offset(state.reach.right, state.reach.center.y),
            Offset(state.reach.center.x, state.reach.top),
            Offset(state.reach.center.x, state.reach.bottom),
        )) {
            state.center = state.bounded(edge + offset)
            val screen = state.toScreen(edge)
            assertTrue(abs(screen.x - 540f) < 1f, "edge x=$screen")
            assertTrue(abs(screen.y - visibleCenterY) < 1f, "edge y=$screen vs visibleCenterY=$visibleCenterY")
        }

        // 超大拖动会被夹住，校区不会离开未遮挡视口
        state.moveBy(Offset(100_000f, 100_000f))
        assertTrue(state.toScreen(Offset(state.reach.left, state.reach.top)).x <= 1080f * 0.8f)
        assertTrue(state.toScreen(Offset(state.reach.left, state.reach.top)).y <= 2400f - 420f)

        // NaN / Infinite 输入直接忽略
        val saved = state.center
        state.moveBy(Offset(Float.NaN, 10f))
        state.zoomAround(Offset(Float.POSITIVE_INFINITY, 0f), 2f)
        assertEquals(saved, state.center)
    }

    @Test
    fun `show 聚焦南侧边缘点时避开底部面板遮挡`() = runTest {
        val map = CampusMaps.of("兴庆校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(1080f, 2000f), nextTop = 200f, nextBottom = 500f)

        val south = map.places.minBy { it.lat }
        withContext(ImmediateFrameClock) {
            state.show(listOf(south.lat to south.lon))
        }
        val screenY = state.toScreen(state.plane.at(south)).y
        assertTrue(screenY > 200f && screenY < 1500f, "南侧地点应落在未遮挡区域: screenY=$screenY")
    }

    @Test
    fun `MapPlane 经纬度与 Web Mercator 瓦片坐标往返精度可靠`() {
        val map = CampusMaps.of("雁塔校区")!!
        val plane = MapPlane(map)
        val place = CampusMaps.find("综合楼", "雁塔校区")!!.second
        val (lat, lon) = plane.latLon(plane.at(place))
        assertTrue(abs(lat - place.lat) < 1e-6)
        assertTrue(abs(lon - place.lon) < 1e-6)

        val z = 16
        val tx = MapPlane.slippyTileX(place.lon, z)
        val ty = MapPlane.slippyTileY(place.lat, z)
        val bounds = MapPlane.tileBoundsLatLon(z, tx, ty)
        assertTrue(place.lat in bounds.southLat..bounds.northLat, "lat outside tile bounds: $place vs $bounds")
        assertTrue(place.lon in bounds.westLon..bounds.eastLon, "lon outside tile bounds: $place vs $bounds")
    }

    @Test
    fun `默认关闭联网底图时不计算可见瓦片且不触发网络请求`() {
        assertFalse(DEFAULT_SHOW_UNDERLAY)
        val map = CampusMaps.of("兴庆校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(1080f, 1920f))

        assertTrue(computeVisibleTiles(DEFAULT_SHOW_UNDERLAY, hasLoader = true, state = state, isDark = false, density = 2f).isEmpty())
        val enabledTiles = computeVisibleTiles(showUnderlay = true, hasLoader = true, state = state, isDark = false, density = 2f)
        assertTrue(enabledTiles.isNotEmpty() && enabledTiles.size <= MAX_VISIBLE_TILES)

        val calls = AtomicInteger(0)
        val loader = MapTileLoader { _, _, _, _ ->
            calls.incrementAndGet()
            null
        }
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            DzhzTheme {
                CampusMapExplorer(map = map, state = rememberCampusMapState(map), onPick = {}, tileLoader = loader)
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
        } finally {
            scene.close()
        }
        assertEquals(0, calls.get(), "默认关闭联网底图时不应发起任何瓦片请求")
    }

    @Test
    fun `TileSingleFlight 并发去重并在完成后清理状态`() = runTest {
        val singleFlight = TileSingleFlight<String>(this)
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()

        val jobs = (1..5).map {
            async {
                singleFlight.load("d:16:1:2") {
                    calls.incrementAndGet()
                    gate.await()
                    "ok"
                }
            }
        }
        testScheduler.runCurrent()
        gate.complete(Unit)
        assertEquals(List(5) { "ok" }, jobs.awaitAll())
        assertEquals(1, calls.get())

        val second = singleFlight.load("d:16:1:2") {
            calls.incrementAndGet()
            "ok2"
        }
        assertEquals("ok2", second)
        assertEquals(2, calls.get())

        val failed = singleFlight.load("err-key") {
            error("boom")
        }
        assertNull(failed)
        assertEquals("recovered", singleFlight.load("err-key") { "recovered" })
    }

    @Test
    fun `周边矢量层不会撑大校区初始构图与 reach 边界`() {
        val map = CampusMaps.of("兴庆校区")!!
        assertTrue(map.outerMainPaths.isNotEmpty() && map.outerParks.isNotEmpty())
        val state = CampusMapState(map)
        // reach 仅包裹核心校区与 map.places，不会扩展到 700m 外的周边矢量缓冲
        assertTrue(state.reach.left >= -250f, "reach.left=${state.reach.left}")
        assertTrue(state.reach.top >= -250f, "reach.top=${state.reach.top}")
        assertTrue(state.reach.right <= state.plane.size.width + 250f, "reach.right=${state.reach.right}")
        assertTrue(state.reach.bottom <= state.plane.size.height + 250f, "reach.bottom=${state.reach.bottom}")
    }

    @Test
    fun `show 可缩小至 1 以下完整框住创新港校外公寓到泓德楼的路线`() = runTest {
        val map = CampusMaps.of("创新港校区")!!
        val apt = CampusMaps.find("创新港南区公寓（西苑）", "创新港校区")!!.second
        val hongde = CampusMaps.find("泓德楼", "创新港校区")!!.second
        val state = CampusMapState(map)
        state.syncLayout(Size(1080f, 2000f), nextTop = 200f, nextBottom = 460f)

        withContext(ImmediateFrameClock) {
            state.show(listOf(apt.lat to apt.lon, hongde.lat to hongde.lon))
        }
        assertTrue(state.zoom < 1f, "expected zoom < 1f for off-campus route, got ${state.zoom}")
        for (p in listOf(apt, hongde)) {
            val pt = state.toScreen(state.plane.at(p))
            assertTrue(pt.x in 0f..1080f, "${p.name} x=$pt out of viewport")
            assertTrue(pt.y in 200f..1540f, "${p.name} y=$pt out of uncovered viewport")
        }
    }

    @Test
    fun `宽屏 3440x1440 兴庆视口会降级瓦片缩放级别以覆盖整个视口而非截断`() {
        val map = CampusMaps.of("兴庆校区")!!
        val state = CampusMapState(map)
        state.syncLayout(Size(3440f, 1440f))

        val tiles = computeVisibleTiles(showUnderlay = true, hasLoader = true, state = state, isDark = false, density = 1f)
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.size <= MAX_VISIBLE_TILES, "tiles=${tiles.size}")
        val z = tiles.first().z
        assertTrue(tiles.all { it.z == z })

        val nw = state.plane.latLon(state.toPlane(Offset.Zero))
        val se = state.plane.latLon(state.toPlane(Offset(3440f, 1440f)))
        val westLon = tiles.minOf { MapPlane.tileBoundsLatLon(it.z, it.x, it.y).westLon }
        val eastLon = tiles.maxOf { MapPlane.tileBoundsLatLon(it.z, it.x, it.y).eastLon }
        val northLat = tiles.maxOf { MapPlane.tileBoundsLatLon(it.z, it.x, it.y).northLat }
        val southLat = tiles.minOf { MapPlane.tileBoundsLatLon(it.z, it.x, it.y).southLat }
        assertTrue(westLon <= nw.second && eastLon >= se.second, "longitude not covered: [$westLon, $eastLon] vs [${nw.second}, ${se.second}]")
        assertTrue(northLat >= nw.first && southLat <= se.first, "latitude not covered: [$southLat, $northLat] vs [${se.first}, ${nw.first}]")
    }

    @Test
    fun `TileSingleFlight 最后一个等待者取消时取消底层请求，仍有等待者时继续完成`() = runTest {
        val singleFlight = TileSingleFlight<String>(this)
        val gate = CompletableDeferred<Unit>()
        val cancelledSingle = AtomicBoolean(false)

        val soleJob = launch {
            singleFlight.load("sole-key") {
                try {
                    gate.await()
                    "done"
                } catch (e: CancellationException) {
                    cancelledSingle.set(true)
                    throw e
                }
            }
        }
        testScheduler.runCurrent()
        soleJob.cancel()
        testScheduler.runCurrent()
        assertTrue(cancelledSingle.get(), "最后一个等待者取消时应取消底层 producer")

        val sharedGate = CompletableDeferred<Unit>()
        val cancelledShared = AtomicBoolean(false)
        val first = async {
            singleFlight.load("shared-key") {
                try {
                    sharedGate.await()
                    "shared-ok"
                } catch (e: CancellationException) {
                    cancelledShared.set(true)
                    throw e
                }
            }
        }
        val second = async { singleFlight.load("shared-key") { "unused" } }
        testScheduler.runCurrent()
        first.cancel()
        testScheduler.runCurrent()
        assertFalse(cancelledShared.get(), "仍有其它等待者时不应取消底层 producer")
        sharedGate.complete(Unit)
        assertEquals("shared-ok", second.await())
    }

    @Test
    fun `仅在全部可见瓦片均有精确缓存时才视为完整覆盖`() {
        val t1 = TileCoord(z = 16, x = 10, y = 20, dark = false)
        val t2 = TileCoord(z = 16, x = 11, y = 20, dark = false)
        val parent = TileCoord(z = 15, x = 5, y = 10, dark = false)

        assertFalse(hasCompleteTileCoverage(emptyList()) { true })
        assertFalse(hasCompleteTileCoverage(listOf(t1, t2)) { it == t1.key })
        assertFalse(hasCompleteTileCoverage(listOf(t1, t2)) { it == t1.key || it == parent.key })
        assertTrue(hasCompleteTileCoverage(listOf(t1, t2)) { it == t1.key || it == t2.key })
    }
}
