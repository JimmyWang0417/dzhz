package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DirectSessionRoomsTest {
    private val campus = "兴庆校区"
    private val day = "2026-12-21"
    private var active = true
    private var student = true
    private var failAt = -1
    private var loseOwnerAt = -1
    private val calls = mutableListOf<JwxtEndpoint>()
    private val store = object : EmptyRoomStore {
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
    private val rooms = DirectRooms(store) { request ->
        if (!active) throw CancellationException("inactive")
        val endpoint = requireNotNull(JwxtEndpoint.resolve(request.url))
        calls += endpoint
        when (endpoint) {
            JwxtEndpoint.CURRENT_USER -> {
                assertNull(request.form)
                """{"datas":{"userGroups":[{"roleName":"学生","roleId":"fixture","currentRole":$student}]}}"""
            }
            JwxtEndpoint.CHANGE_ROLE -> {
                assertEquals(listOf("appRole" to "fixture"), request.form)
                student = true
                "{}"
            }
            JwxtEndpoint.ROOM_CAMPUS_CODES -> """{"datas":{"code":{"rows":[{"name":"兴庆校区","id":"x"}]}}}"""
            JwxtEndpoint.ROOM_BUILDING_CODES -> """{"datas":{"code":{"rows":[{"name":"主楼","id":"a"}]}}}"""
            JwxtEndpoint.ROOM_QUERY -> {
                val period = request.form!!.toMap().getValue("KSJC").toInt()
                if (period == failAt) error("fixture failure")
                if (period == loseOwnerAt) active = false
                """{"datas":{"cxkxjs":{"rows":[{"JASMC":"101"}]}}}"""
            }
            else -> error("unexpected endpoint")
        }
    }

    private suspend fun read(force: Boolean = false) = rooms.day(campus, "主楼", day, force)

    @Test fun interactiveRoleAndCacheAreScopedToTheSession() = runTest {
        student = false
        assertEquals(List(11) { 0 }, read().single().status)
        assertEquals(16, calls.size)
        assertEquals(1, calls.count { it == JwxtEndpoint.CHANGE_ROLE })
        read()
        assertEquals(16, calls.size)
        read(true)
        assertEquals(28, calls.size)
        assertEquals(1, calls.count { it == JwxtEndpoint.CHANGE_ROLE })
        assertNotNull(store.readRoomListStale(DirectRooms.resultKey(campus, "主楼", day)))
        assertNull(store.readRoomListStale(DirectRooms.resultKey(campus, "其他楼", day)))
        active = false
        assertFailsWith<CancellationException> { read(true) }
        assertEquals(28, calls.size)
    }

    @Test fun failedOrSwitchedPeriodCannotPublishAnIncompleteDay() = runTest {
        failAt = 4
        assertFailsWith<IllegalStateException> { read() }
        assertNull(store.readRoomListStale(DirectRooms.resultKey(campus, "主楼", day)))
        calls.clear()
        failAt = -1
        loseOwnerAt = 2
        assertFailsWith<CancellationException> { read() }
        assertEquals(3, calls.count { it == JwxtEndpoint.ROOM_QUERY })
        assertNull(store.readRoomListStale(DirectRooms.resultKey(campus, "主楼", day)))
    }
}
