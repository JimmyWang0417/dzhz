package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 教务直查的身份、代码表和结果缓存，各端共用这一份。 */
class DirectRoomsTest {
    private val campus = "兴庆校区"
    private val date = "2026-12-21"
    private val calls = mutableListOf<JwxtEndpoint>()
    private var user = """{"datas":{"userGroups":[{"roleName":"学生","roleId":"7","currentRole":true}]}}"""
    private var rows = """{"JASMC":"101"}"""

    private val send: suspend (CasRequest) -> String = { request ->
        val endpoint = JwxtEndpoint.resolve(request.url)!!
        calls += endpoint
        when (endpoint) {
            JwxtEndpoint.CURRENT_USER -> user
            JwxtEndpoint.CHANGE_ROLE -> "{}"
            JwxtEndpoint.ROOM_CAMPUS_CODES -> """{"datas":{"code":{"rows":[{"name":"兴庆校区","id":"1"}]}}}"""
            JwxtEndpoint.ROOM_BUILDING_CODES -> """{"datas":{"code":{"rows":[{"name":"主楼","id":"A"},{"name":"东楼","id":"B"}]}}}"""
            JwxtEndpoint.ROOM_QUERY -> """{"datas":{"cxkxjs":{"rows":[$rows]}}}"""
            else -> error("unexpected endpoint")
        }
    }

    private fun count(endpoint: JwxtEndpoint) = calls.count { it == endpoint }

    private class Expired : RuntimeException(), SessionExpiredFailure

    private class Store : EmptyRoomStore {
        val rooms = mutableMapOf<String, List<RoomInfo>>()
        val codes = mutableMapOf<String, Map<String, String>>()
        override fun readJson(key: String, maxAgeDays: Int): String? = null
        override fun writeJson(key: String, json: String) = Unit
        override fun readJsonAnyAge(key: String): String? = null
        override fun savedAt(key: String) = 0L
        override fun readRoomList(key: String, maxAgeDays: Int) = rooms[key]
        override fun readRoomListStale(key: String) = rooms[key]
        override fun writeRoomList(key: String, rooms: List<RoomInfo>) { this.rooms[key] = rooms }
        override fun readCodeMap(key: String, maxAgeDays: Int) = codes[key]
        override fun writeCodeMap(key: String, data: Map<String, String>) { codes[key] = data }
    }

    @Test
    fun `身份一次查询只确认一次，不是学生才切换`() = runBlocking {
        user = """{"datas":{"userGroups":[{"roleName":"移动应用学生","currentRole":true},{"roleName":"学生","roleId":"7"}]}}"""
        val rooms = DirectRooms(send = send)
        rooms.day(campus, "主楼", date)
        rooms.day(campus, "东楼", date)
        assertEquals(1, count(JwxtEndpoint.CURRENT_USER))
        assertEquals(1, count(JwxtEndpoint.CHANGE_ROLE))
    }

    @Test
    fun `代码表和结果存到本机，重开后不再请求；强制刷新只重查教室`() = runBlocking {
        val store = Store()
        val first = DirectRooms(store, send = send).day(campus, "主楼", date)
        calls.clear()
        assertEquals(first, DirectRooms(store, send = send).day(campus, "主楼", date))
        assertTrue(calls.isEmpty())

        DirectRooms(store, send = send).day(campus, "主楼", date, force = true)
        assertEquals(12, count(JwxtEndpoint.ROOM_QUERY))
        assertEquals(0, count(JwxtEndpoint.ROOM_CAMPUS_CODES) + count(JwxtEndpoint.ROOM_BUILDING_CODES))
    }

    @Test
    fun `没有本机存储时代码表也留 7 天，到期重取`() = runBlocking {
        var now = 0L
        val codes = RoomCodes(now = { now })
        DirectRooms(codes = codes, send = send).day(campus, "主楼", date)
        now += 7 * 86_400_000L - 1
        DirectRooms(codes = codes, send = send).day(campus, "主楼", date)
        assertEquals(1, count(JwxtEndpoint.ROOM_CAMPUS_CODES))
        now += 1
        DirectRooms(codes = codes, send = send).day(campus, "主楼", date)
        assertEquals(2, count(JwxtEndpoint.ROOM_CAMPUS_CODES))
    }

    @Test
    fun `没查到教室的结果不存`() = runBlocking {
        rows = ""
        val store = Store()
        assertTrue(DirectRooms(store, send = send).day(campus, "主楼", date).isEmpty())
        assertTrue(store.rooms.isEmpty())
    }

    @Test
    fun `身份接口出错不挡查询，登录失效照常抛出`() = runBlocking {
        user = "不是 JSON"
        assertEquals(listOf("101"), DirectRooms(send = send).day(campus, "主楼", date).map { it.name })

        calls.clear()
        assertFailsWith<Expired> {
            DirectRooms { calls += JwxtEndpoint.resolve(it.url)!!; throw Expired() }.day(campus, "主楼", date)
        }
        assertEquals(listOf(JwxtEndpoint.CURRENT_USER), calls)
    }

    @Test
    fun `取消验证后不再接着查，免得又弹一次`() = runBlocking {
        assertFailsWith<MfaCancelledException> {
            DirectRooms { calls += JwxtEndpoint.resolve(it.url)!!; throw MfaCancelledException("教务") }.day(campus, "主楼", date)
        }
        assertEquals(listOf(JwxtEndpoint.CURRENT_USER), calls)
    }
}
