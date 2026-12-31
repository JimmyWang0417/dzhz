package com.xjtu.toolbox.campusmap

import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CampusMapTest {

    @Test
    fun `polyline 按 Google 的样例解码`() {
        val pts = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453), pts)
    }

    @Test
    fun `课表里的楼名与教室号认得出，二院教学楼不误落回雁塔本部`() {
        assertEquals("主楼A座", CampusMaps.find("主楼A-403")?.second?.name)
        assertEquals("东一楼东翼", CampusMaps.find("东1东-303")?.second?.name)
        assertEquals("东一楼西翼", CampusMaps.find("东1西-303")?.second?.name)
        assertEquals("中心二楼", CampusMaps.find("中2-2314")?.second?.name)
        assertEquals("兴庆校区", CampusMaps.find("梧桐苑")?.first?.campus)
        assertEquals("创新港校区", CampusMaps.find("和鸣苑")?.first?.campus)
        assertEquals("敏行楼", CampusMaps.find("1号巨构-2301")?.second?.name)
        assertEquals("9号楼", CampusMaps.find("9号巨构")?.second?.name)
        assertEquals("泓生楼", CampusMaps.find("18号巨构")?.second?.name)
        assertEquals("泓润楼", CampusMaps.find("19号巨构")?.second?.name)
        assertEquals("泓仁楼", CampusMaps.find("21号巨构")?.second?.name)
        assertEquals("逸夫外文楼A座", CampusMaps.find("外文楼A-101")?.second?.name)
        assertEquals("逸夫外文楼B座", CampusMaps.find("外文楼B-101")?.second?.name)
        assertEquals("管理学院", CampusMaps.find("文管", "兴庆校区")?.second?.name)
        assertEquals("科教楼", CampusMaps.find("一附院科教楼", "雁塔校区")?.second?.name)
        assertEquals("综合楼", CampusMaps.find("综合楼", "雁塔校区")?.second?.name)
        assertEquals("解剖楼", CampusMaps.find("解剖楼", "雁塔校区")?.second?.name)
        assertEquals("生化楼", CampusMaps.find("生化楼", "雁塔校区")?.second?.name)
        assertEquals("药学院教学楼", CampusMaps.find("药学楼", "雁塔校区")?.second?.name)
        assertEquals("高等工程教育博物馆", CampusMaps.find("工程博物馆-创新港")?.second?.name)
        assertEquals("主楼A座", CampusMaps.find("兴庆校区 主楼 A305")?.second?.name)
        assertEquals("医学院第一附属医院-职工餐厅", CampusMaps.find("医学院第一附属医院-职工餐厅", "雁塔校区")?.second?.name)
        assertEquals("医学院第一附属医院-职工餐厅", CampusMaps.find("医学院第一附属医院-职工餐厅")?.second?.name)
        assertEquals("医学院第一附属医院-东一楼", CampusMaps.find("医学院第一附属医院-东一楼", "雁塔校区")?.second?.name)
        assertNull(CampusMaps.find("二院教学楼", "雁塔校区"))
        assertNull(CampusMaps.find("二院教学楼"))
    }

    @Test
    fun `56 个空闲教室分组回归检查：55 个可定位，二院保持为空，楼翼区分东西，待核项保留标记`() {
        val allGroups = CAMPUS_BUILDINGS.flatMap { (campus, list) -> list.map { campus to it } } + ("兴庆校区" to "教2西")
        assertEquals(56, allGroups.size)

        val candidates = setOf("教2西", "微免楼", "2号绿楔", "3号绿楔", "公共学院5号楼")
        for ((campus, raw) in allGroups) {
            val hit = CampusMaps.find(raw, campus)
            if (raw == "二院教学楼") {
                assertNull(hit, "$campus/$raw 不应误落到雁塔本部")
                continue
            }
            val (foundMap, place) = assertNotNull(hit, "$campus/$raw 未能定位")
            assertEquals(campus, foundMap.campus, "$campus/$raw 串校区到 ${foundMap.campus}")
            if (raw in candidates) {
                assertTrue(place.note.contains("待核") || place.name.contains("待核"), "$campus/$raw 应标记待核: ${place.name} / ${place.note}")
            }
        }

        val e1East = CampusMaps.find("东1东", "兴庆校区")!!.second
        val e1West = CampusMaps.find("东1西", "兴庆校区")!!.second
        assertTrue(e1East.lon > e1West.lon, "东1东应在东1西东侧")

        val w2East = CampusMaps.find("西2东", "兴庆校区")!!.second
        val w2West = CampusMaps.find("西2西", "兴庆校区")!!.second
        assertTrue(w2East.lon > w2West.lon, "西2东应在西2西东侧")
    }

    @Test
    fun `同一个楼名在不同校区指不同的地方，指定不存在校区不回退`() {
        assertEquals("钱学森图书馆", CampusMaps.find("图书馆")?.second?.name)
        assertEquals("创新港图书资料中心", CampusMaps.find("图书馆", "创新港校区")?.second?.name)
        assertEquals("曲江校区", CampusMaps.find("西一楼", "曲江校区")?.first?.campus)
        assertNull(CampusMaps.find("主楼A座", "未知校区"))
    }

    @Test
    fun `主楼到梧桐苑走几分钟，数量级对`() {
        val a = CampusMaps.find("主楼A座")!!.second
        val b = CampusMaps.find("梧桐苑")!!.second
        val min = CampusMaps.walkMinutes(a, b)
        assertTrue(min in 3..10, "主楼A座 → 梧桐苑 算出 $min 分钟")
        assertEquals("西", CampusMaps.bearing(a, b))
    }

    @Test
    fun `沿路走不比直线近，也不会绕得离谱`() {
        fun check(from: String, to: String) {
            val (map, a) = CampusMaps.find(from)!!
            val b = CampusMaps.find(to, map.campus)!!.second
            val route = assertNotNull(CampusRoads.route(map, a, b), "$from → $to 没有路")
            val direct = CampusMaps.distanceMeters(a, b)
            assertTrue(route.meters >= direct * 0.99 && route.meters <= direct * 2.2, "$from → $to 直线 ${direct.toInt()} 米，沿路 ${route.meters} 米")
            assertEquals(a.lat, route.points.first().first, 1e-6)
            assertEquals(b.lon, route.points.last().second, 1e-6)
        }
        check("主楼A座", "梧桐苑")
        check("东一楼", "钱学森图书馆")
        check("教二楼", "康桥苑")
        check("涵英楼", "和鸣苑")
    }

    @Test
    fun `最近的路不顺路时换一条上`() {
        val (map, a) = CampusMaps.find("喷泉", "创新港校区")!!
        val b = CampusMaps.find("锦鲤池", "创新港校区")!!.second
        assertTrue(CampusRoads.route(map, a, b)!!.meters < 200)
    }

    @Test
    fun `离路太远就没有路线`() {
        val (map, a) = CampusMaps.find("主楼A座")!!
        assertNull(CampusRoads.route(map, CampusPlace("远处", PlaceKind.OTHER, 34.30, 108.98), a))
    }

    @Test
    fun `每个校区都有边界和地点，带轮廓地点的标注点落在面内或紧贴轮廓`() {
        assertEquals(listOf("兴庆校区", "雁塔校区", "曲江校区", "创新港校区", "苏州校区"), CampusMaps.all.map { it.campus })
        CampusMaps.all.forEach { m ->
            assertTrue(m.places.isNotEmpty(), m.campus)
            assertTrue(m.boundary.all { decodePolyline(it).size >= 3 }, m.campus)
            m.places.filter { it.outline.isNotEmpty() }.forEach { place ->
                val ring = decodePolyline(place.outline)
                assertTrue(ring.size >= 3, "${m.campus}/${place.name}")
                val inside = pointInRing(place.lat, place.lon, ring)
                val nearEdge = inside || minDistanceToRingMeters(place.lat, place.lon, ring) <= 6.0
                assertTrue(nearEdge, "${m.campus}/${place.name} 标注点落在简化轮廓外超过 6m")
            }
        }
    }

    @Test
    fun `核心边界稳定且五校区均有完整离线周边矢量层`() {
        val expectedCore = mapOf(
            "兴庆校区" to listOf(34.24225, 108.97480, 34.25239, 108.98715),
            "雁塔校区" to listOf(34.21620, 108.93001, 34.21962, 108.94103),
            "曲江校区" to listOf(34.22261, 108.99364, 34.22837, 108.99846),
            "创新港校区" to listOf(34.25172, 108.64598, 34.26338, 108.65832),
            "苏州校区" to listOf(31.26830, 120.73950, 31.27080, 120.74250),
        )
        for ((campus, box) in expectedCore) {
            val m = assertNotNull(CampusMaps.of(campus), campus)
            assertEquals(box[0], m.minLat, 1e-4, "$campus minLat")
            assertEquals(box[1], m.minLon, 1e-4, "$campus minLon")
            assertEquals(box[2], m.maxLat, 1e-4, "$campus maxLat")
            assertEquals(box[3], m.maxLon, 1e-4, "$campus maxLon")

            assertTrue(m.outerMainPaths.isNotEmpty(), "$campus outerMainPaths")
            assertTrue(m.outerPaths.isNotEmpty(), "$campus outerPaths")
            assertTrue(m.outerParks.isNotEmpty(), "$campus outerParks")
            assertTrue(m.outerWater.isNotEmpty(), "$campus outerWater")
            assertTrue(m.outerBuildings.isNotEmpty(), "$campus outerBuildings")
            assertTrue(m.outerRoadNames.isNotEmpty(), "$campus outerRoadNames")
            assertTrue(m.subwayStops.isNotEmpty(), "$campus subwayStops")

            assertTrue(m.outerMainPaths.all { decodePolyline(it).size >= 2 }, "$campus outerMainPaths decode")
            assertTrue(m.outerPaths.all { decodePolyline(it).size >= 2 }, "$campus outerPaths decode")
            assertTrue(m.outerParks.all { decodePolyline(it).size >= 3 }, "$campus outerParks decode")
            assertTrue(m.outerWater.all { decodePolyline(it).size >= 3 }, "$campus outerWater decode")
            assertTrue(m.outerBuildings.all { decodePolyline(it).size >= 3 }, "$campus outerBuildings decode")
        }

        // 校外地铁站仅作底图锚点，不混入 searchable places
        assertTrue(CampusMaps.of("兴庆校区")!!.places.none { it.name == "交通大学·兴庆宫" })
        assertTrue(CampusMaps.of("苏州校区")!!.places.none { it.name == "松涛街" })
        assertNull(CampusMaps.find("交通大学·兴庆宫", "兴庆校区"))
    }

    @Test
    fun `campus_map 工具：路线与附近`() = runTest {
        val out = CampusMapAgentTools().execute("campus_map", """{"from":"主楼A-403","to":"钱学森图书馆","near":"canteen"}""")
        assertTrue(out.contains("到 钱学森图书馆：步行约"), out)
        assertTrue(out.contains("康桥苑") || out.contains("梧桐苑"), out)
        assertNotNull(Regex("error: not_found; place: 二院教学楼").find(CampusMapAgentTools().execute("campus_map", """{"from":"二院教学楼"}""")))
    }

    private fun pointInRing(lat: Double, lon: Double, ring: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val (y1, x1) = ring[i]
            val (y2, x2) = ring[j]
            val above1 = y1 > lat
            val above2 = y2 > lat
            val intersectLon = (x2 - x1) * (lat - y1) / (y2 - y1) + x1
            if (above1 != above2 && lon < intersectLon) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun minDistanceToRingMeters(lat: Double, lon: Double, ring: List<Pair<Double, Double>>): Double {
        val k = cos(lat * PI / 180.0) * 111_320.0
        val my = 111_320.0
        var best = Double.MAX_VALUE
        for (i in ring.indices) {
            val (aLat, aLon) = ring[i]
            val (bLat, bLon) = ring[(i + 1) % ring.size]
            val ax = (aLon - lon) * k
            val ay = (aLat - lat) * my
            val bx = (bLon - lon) * k
            val by = (bLat - lat) * my
            val dx = bx - ax
            val dy = by - ay
            val denom = dx * dx + dy * dy
            val t = if (denom < 1e-9) 0.0 else (-(ax * dx + ay * dy) / denom).coerceIn(0.0, 1.0)
            val d = hypot(ax + t * dx, ay + t * dy)
            if (d < best) best = d
        }
        return best
    }
}
