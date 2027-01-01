package com.xjtu.toolbox.search

import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.home.SearchWords
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageCategory
import com.xjtu.toolbox.yellowpage.YellowPageData
import com.xjtu.toolbox.yellowpage.YellowPageDepartment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CampusDirectoriesTest {
    private class Cache : ScheduleCacheStore {
        private val saved = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = saved[key]
        override fun writeJson(key: String, json: String) { saved[key] = json }
        override fun readJsonStale(key: String) = saved[key]
        override fun dropJson(key: String) { saved.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    @Test
    fun placeResultsOpenTheSamePlaceOnTheMap() = runTest {
        // 结果里没有两行通向同一处，点开的就是列出来的那个校区的那个地点
        for (name in CampusMaps.all.flatMap { map -> map.places.map { it.name } }.distinct()) {
            val places = CampusPlaceDirectory.places(SearchWords.subjectOf(name))
            assertTrue(places.size in 1..3, name)
            for ((map, place) in places) {
                val opened = CampusMaps.find("${map.campus} ${place.name}")
                assertTrue(opened?.first === map && opened.second === place, name)
            }
            assertEquals(places.size, CampusPlaceDirectory.find(SearchWords.subjectOf(name)).map { it.route }.distinct().size, name)
        }
    }

    @Test
    fun placesFollowTheCampusAndRoomSaid() {
        fun first(query: String) = CampusPlaceDirectory.places(SearchWords.subjectOf(query)).first().let { (map, place) -> map.campus to place.name }
        val asked = mapOf(
            "校医院在哪" to ("兴庆校区" to "校医院"), "主楼A-403" to ("兴庆校区" to "主楼A座"), "外文楼a-101" to ("兴庆校区" to "逸夫外文楼A座"),
            "创新港校区图书馆" to ("创新港校区" to "创新港图书资料中心"), "创新港网球场" to ("创新港校区" to "网球场"), "曲江校区西二楼" to ("曲江校区" to "西二楼"),
        )
        for ((query, place) in asked) assertEquals(place, first(query), query)
        assertEquals("兴庆校区", first("去主楼怎么走").first)
        // 同名的各校区都列
        assertTrue("曲江校区" in CampusPlaceDirectory.places("西二楼").map { it.first.campus })
        assertTrue(CampusPlaceDirectory.places("挂科").isEmpty())
    }

    @Test
    fun officialServicesOpenByNameOrSearchInside() = runTest {
        var raw: String? = null
        val directory = OfficialServiceDirectory { raw }
        // 没有目录时带着词进去搜，等别处都没有才出
        val inside = directory.find("心理咨询").single()
        assertTrue(inside.lastResort)
        assertEquals(AppRoute.OfficialServices("心理咨询"), inside.route)

        fun service(name: String, department: String, clicks: Int) =
            """{"id":"$name","serviceName":"$name","serviceUrl":"https://a.example/","serviceDepartmentName":"$department","clickNum":$clicks}"""
        raw = """{"code":0,"data":[{"label":"学生","services":[${service("本科生选课", "教务处", 5)},${service("选课手册", "教务处", 9)},
            ${service("心理咨询预约", "心理中心", 1)},${service("教务处公章", "教务处", 1)}]}]}"""
        // 用得多的在前，写明部门，点开的是这一项
        assertEquals(listOf("选课手册", "本科生选课"), directory.find("选课").map { it.title })
        val counselling = directory.find(SearchWords.subjectOf("心理咨询在哪")).first()
        assertEquals(AppRoute.OfficialServices("心理咨询预约"), counselling.route)
        assertEquals("心理中心", counselling.note)
        // 名字有对上的就不按部门列；都对不上才按部门
        assertEquals(listOf("教务处公章"), directory.find("教务处").map { it.title })
        assertEquals(listOf("心理咨询预约"), directory.find("心理中心").map { it.title })
        assertTrue(directory.find("食堂").isEmpty())
    }

    @Test
    fun phonesComeOnlyFromWhatIsSavedOnTheDevice() = runTest {
        val cache = Cache()
        val directory = YellowPageDirectory(cache)
        assertTrue(directory.find("校医院").isEmpty())

        cache.writeAs(YellowPageApi.CACHE_KEY, YellowPageData(
            categories = listOf(YellowPageCategory(id = 1, name = "教务处")),
            departments = listOf(
                YellowPageDepartment(name = "校医院急诊", phone = "82668120 / 82668121"), YellowPageDepartment(name = "校医院（未公布）", phone = "见官网"),
                YellowPageDepartment(categoryId = 1, name = "综合办公室", phone = "82660000"),
            ),
        ))
        val hit = directory.find(SearchWords.subjectOf("校医院的电话是多少")).single()
        assertEquals("校医院急诊", hit.title)
        assertEquals("029-82668120", hit.note)
        assertTrue(hit.link!!.startsWith("tel:") && hit.link!!.endsWith("82668120"))
        // 办公室这类名字到处都有，要写明是哪个单位的
        assertEquals("教务处 · 029-82660000", directory.find("教务处").single().note)
    }
}
