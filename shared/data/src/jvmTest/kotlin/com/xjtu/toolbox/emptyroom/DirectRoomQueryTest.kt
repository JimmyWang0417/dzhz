package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class DirectRoomQueryTest {
    private val campus = """{"datas":{"code":{"rows":[{"MC":"兴庆校区","DM":"01"}]}}}"""
    private val building = """{"datas":{"code":{"rows":[{"label":"主楼","value":"A"}]}}}"""
    private val date = "2026-09-01"

    private fun rooms(rows: String) = """{"datas":{"cxkxjs":{"rows":[$rows]}}}"""

    @Test fun readOnlyFormsPreserveAndroidOrderProgressAndOccupancy() = runBlocking {
        val calls = mutableListOf<CasRequest>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val query = DirectRoomQuery { request ->
            calls += request
            when (JwxtEndpoint.resolve(request.url)) {
                JwxtEndpoint.ROOM_CAMPUS_CODES -> campus
                JwxtEndpoint.ROOM_BUILDING_CODES -> building
                JwxtEndpoint.ROOM_QUERY -> when (request.form!!.toMap()["KSJC"]) {
                    "0" -> rooms("""{"JASMC":"102"},{"JASMC":"101","SKZWS":45},{"JASMC":"测试专用-1"},{"JASMC":"103","JASLXDM":null}""")
                    "1", "11" -> rooms("""{"JASMC":"101"},{"JASMC":"999"}""")
                    else -> rooms("")
                }
                else -> error("unexpected request")
            }
        }
        val result = query.queryDay("兴庆校区", "主楼", date) { period, total ->
            assertEquals(period + 2, calls.size)
            progress += period to total
        }
        assertEquals(listOf("101", "102"), result.map { it.name })
        assertEquals(45, result[0].size)
        assertEquals(listOf(0) + List(9) { 1 } + 0, result[0].status)
        assertEquals(List(11) { 1 }, result[1].status)
        assertEquals((1..11).map { it to 11 }, progress)
        val root = "https://jwxt.xjtu.edu.cn/jwapp"
        val codes = listOf("$root/code/83a986fc-e677-400e-99a4-c7bb39c2ca35.do",
            "$root/code/551fbcc3-cf07-4566-af1e-fc7ce272ddc1.do")
        val expected = codes + List(12) { "$root/sys/kxjas/modules/kxjscx/cxkxjs.do" }
        assertEquals(expected, calls.map { it.url })
        assertEquals(expected.toSet(), DirectRoomQuery.urls)
        assertFalse(JwxtEndpoint.ROOM_INDEX.post)
        calls.forEachIndexed { i, request ->
            assertTrue(JwxtEndpoint.resolve(request.url)!!.post)
            assertEquals(mapOf(
                "Accept" to "application/json, text/javascript, */*; q=0.01",
                "Referer" to "$root/sys/kxjas/*default/index.do",
                "X-Requested-With" to "XMLHttpRequest",
            ), request.headers)
            val period = (i - 2).toString()
            val form = if (i < 2) emptyList() else listOf(
                "XXXQDM" to "01", "JXLDM" to "A", "KXRQ" to date,
                "KSJC" to period, "JSJC" to period, "pageSize" to "500", "pageNumber" to "1",
            )
            assertEquals(form, request.form)
            val android = request.toOkHttpRequest()
            assertEquals("POST", android.method)
            val body = android.body as okhttp3.FormBody
            assertEquals(form, (0 until body.size).map { body.name(it) to body.value(it) })
        }
    }

    @Test fun successfulCodeTablesAreReusedOnlyWithinOneBatchAndFailuresCanRetry() = runBlocking {
        var campuses = 0
        var buildings = 0
        val roomsByBuilding = mutableListOf<String>()
        val both = """{"datas":{"code":{"rows":[{"name":"主楼","id":"A"},{"name":"东楼","id":"B"}]}}}"""
        fun batch() = DirectRoomQuery { request ->
            when (request.url) {
                DirectRoomQuery.CAMPUS_CODE_API -> {
                    if (++campuses == 1) throw IllegalStateException("offline")
                    campus
                }
                DirectRoomQuery.BUILDING_CODE_API -> if (++buildings == 1) "{}" else both
                DirectRoomQuery.QUERY_API -> {
                    roomsByBuilding += request.form!!.toMap().getValue("JXLDM")
                    rooms("")
                }
                else -> error("unexpected request")
            }
        }
        val query = batch()
        assertFailsWith<IllegalStateException> { query.queryDay("兴庆校区", "主楼", date) { _, _ -> fail() } }
        assertFailsWith<RuntimeException> { query.queryDay("兴庆校区", "主楼", date) { _, _ -> fail() } }
        assertTrue(roomsByBuilding.isEmpty())
        for (name in listOf("主楼", "东楼")) query.queryDay("兴庆校区", name, date) { _, _ -> }
        assertEquals(2, campuses)
        assertEquals(2, buildings)
        assertEquals(List(12) { "A" } + List(12) { "B" }, roomsByBuilding)
        batch().queryDay("兴庆校区", "主楼", date) { _, _ -> }
        assertEquals(3, campuses)
        assertEquals(3, buildings)
        assertEquals(36, roomsByBuilding.size)
    }

    @Test fun missingCodesAndCancellationNeverContinueToTheNextRequest() = runBlocking {
        var calls = 0
        val query = DirectRoomQuery {
            when (++calls) {
                1 -> campus
                2 -> building
                3 -> rooms("""{"JASMC":"101"}""")
                else -> throw CancellationException()
            }
        }
        assertFailsWith<NoDataException> { query.queryDay("未知", "主楼", date) { _, _ -> fail() } }
        assertEquals(1, calls)
        assertFailsWith<NoDataException> { query.queryDay("兴庆校区", "未知", date) { _, _ -> fail() } }
        assertEquals(2, calls)
        assertFailsWith<CancellationException> {
            query.queryDay("兴庆校区", "主楼", date) { period, _ -> assertEquals(1, period) }
        }
        assertEquals(4, calls)
    }

    @Test fun selectsOnlyAnAvailableStudentRoleWhenNotAlreadyCurrent() {
        fun role(groups: String) = DirectRoomQuery.studentRoleToSelect("""{"datas":{"userGroups":[$groups]}}""")
        val other = """{"roleName":"移动应用学生","currentRole":true}"""
        assertEquals("7", role("""$other,{"roleName":"学生","roleId":"7"}"""))
        assertNull(role("""{"roleName":"学生","roleId":"7","currentRole":true}"""))
        assertNull(role(other))
        assertNull(role("""{"roleName":"学生","roleId":null}"""))
        assertNull(role("""{"roleName":"学生","roleId":" "}"""))
        assertNull(DirectRoomQuery.studentRoleToSelect("{}"))
    }
}
