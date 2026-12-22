package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.toOkHttpRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `parseLiveSnapshot` / `liveBuildingName` 的纯解析口径：平台给的键（`status`/`studentNum` 是字符串、`seatNum` 也是字符串）与楼顺序都是上游的事，这里不碰网络。 */
class LiveRoomParseTest {
    // 结构照 2026-09-22 抓包的 classroomStatusList 响应，内容是编的
    private val body = """
        {"code":0,"data":{
          "campusStatusData":{"使用中":1,"上课中":1,"空闲":2},
          "buildingData":["1","18"],
          "classroomStatusCount":{},
          "classroomStatusData":{
            "18":[{"buildName":"18","classroomName":"18-2065","status":"2","studentNum":0,"course":null,"teacherName":null,"seatNum":"32"}],
            "1":[
              {"buildName":"1","classroomName":"1-2050","status":"2","studentNum":0,"course":null,"teacherName":null,"seatNum":"50"},
              {"buildName":"1","classroomName":"1-2053","status":"3","studentNum":37,"course":"某课程","teacherName":"某老师","seatNum":"50"},
              {"buildName":"1","classroomName":"1-2054","status":"1","studentNum":2,"course":null,"teacherName":null,"seatNum":""}
            ]
          }
        }}
    """.trimIndent()

    @Test
    fun androidAndSharedCacheWindowsMatch() {
        assertEquals(60_000L, LiveRoomQuery.FRESH_MS)
        assertEquals(7_200_000L, LiveRoomQuery.STALE_MS)
        assertEquals(LiveRoomQuery.FRESH_MS, LiveRoomApi.FRESH_MS)
        assertEquals(LiveRoomQuery.STALE_MS, LiveRoomApi.STALE_MS)
    }

    @Test
    fun sharedGetMatchesTheOriginalAndroidRequestForExactlyThreeCampuses() {
        val campuses = mapOf("兴庆校区" to "兴庆校区", "雁塔校区" to "雁塔校区", "创新港校区" to "创新港")
        val expected = campuses.map { (campus, name) ->
            val url = "https://js.xjtu.edu.cn/server/classroomStatus/classroomStatusList".toHttpUrl()
                .newBuilder().addQueryParameter("campusName", name).addQueryParameter("dayTime", "").build()
            val query = LiveRoomQuery.request(campus)
            assertEquals(url.toString(), query.url)
            assertEquals(mapOf(
                "Accept" to "application/json, text/plain, */*",
                "Referer" to "https://js.xjtu.edu.cn/roomStatus",
            ), query.headers)
            assertNull(query.form)
            assertNull(query.json)
            val request = query.toOkHttpRequest()
            assertEquals("GET", request.method)
            assertEquals(url, request.url)
            assertEquals("", request.url.queryParameter("dayTime"))
            query.headers.forEach { (key, value) -> assertEquals(value, request.header(key)) }
            url.toString()
        }
        assertEquals(expected.toSet(), LiveRoomQuery.urls)
        for (unsupported in listOf("", "创新港", "兴庆校区 ", "雁塔校区&dayTime=1")) {
            assertFailsWith<NoDataException> { LiveRoomQuery.request(unsupported) }
        }
    }

    @Test
    fun emptyClassroomDataIsNotAZeroOccupancySnapshot() {
        for (response in listOf("""{"code":0}""", """{"code":0,"data":{"classroomStatusData":{"楼":[]}}}""")) {
            assertFailsWith<NoDataException> { parseLiveSnapshot("兴庆校区", response, 0L) }
        }
    }

    @Test
    fun parsesRoomsInPlatformBuildingOrder() {
        val snap = parseLiveSnapshot("创新港校区", body, 123L)
        assertEquals(listOf("1号巨构", "18号巨构"), snap.buildings)
        assertEquals(listOf("1-2050", "1-2053", "1-2054", "18-2065"), snap.rooms.map { it.name })
        assertEquals(2, snap.freeCount)
        assertEquals(1, snap.inUseCount)
        assertEquals(1, snap.inClassCount)
        assertEquals(123L, snap.fetchedAt)
    }

    @Test
    fun keepsPeopleCourseAndSeats() {
        val rooms = parseLiveSnapshot("创新港校区", body, 0L).rooms.associateBy { it.name }
        val inClass = rooms.getValue("1-2053")
        assertTrue(inClass.isInClass)
        assertEquals(37, inClass.people)
        assertEquals("某课程", inClass.course)
        assertEquals("某老师", inClass.teacher)
        val inUse = rooms.getValue("1-2054")
        assertTrue(inUse.isInUse)
        assertEquals(2, inUse.people)
        assertEquals(0, inUse.seats) // 空串座位数不当成错误
        assertNull(rooms.getValue("1-2050").course)
    }

    @Test
    fun onlyInnovationHarbourNumbersGetRenamed() {
        assertEquals("5号巨构", liveBuildingName("创新港校区", "5"))
        assertEquals("东1东", liveBuildingName("兴庆校区", "东1东"))
        assertEquals("1", liveBuildingName("兴庆校区", "1"))
    }

    @Test
    fun tokenErrorThrows() {
        assertFailsWith<java.io.IOException> {
            parseLiveSnapshot("兴庆校区", """{"code":401,"message":"token不存在或者过期"}""", 0L)
        }
    }
}
