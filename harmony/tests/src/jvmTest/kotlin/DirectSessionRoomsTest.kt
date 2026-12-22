package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.JwxtEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DirectSessionRoomsTest {
    private val campus = "兴庆校区"
    private val day = "2026-12-21"
    private val buildings = setOf("主楼")
    private var active = true
    private var clock = 123L
    private var student = true
    private var failAt = -1
    private var loseOwnerAt = -1
    private val calls = mutableListOf<JwxtEndpoint>()
    private val rooms = DirectSessionRooms(CdnRoomSource { error("unexpected public request") },
        { active }, { clock }) { request ->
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

    private suspend fun read(force: Boolean = false) = rooms.rooms(campus, buildings, day, true, force) { _, _ -> }

    @Test fun interactiveRoleAndCacheAreScopedToThePageSession() = runTest {
        student = false
        assertEquals(List(11) { 0 }, read().single().status)
        assertEquals(16, calls.size)
        assertEquals(1, calls.count { it == JwxtEndpoint.CHANGE_ROLE })
        read()
        assertEquals(16, calls.size)
        clock++
        read(true)
        assertEquals(31, calls.size)
        assertEquals(1, calls.count { it == JwxtEndpoint.CHANGE_ROLE })
        assertEquals(clock, rooms.readStaleRooms(campus, buildings, day, true)?.second)
        assertNull(rooms.readStaleRooms(campus, buildings + "其他楼", day, true))
        active = false
        assertNull(rooms.readStaleRooms(campus, buildings, day, true))
        assertFailsWith<CancellationException> { read() }
        assertEquals(31, calls.size)
    }

    @Test fun failedOrSwitchedPeriodCannotPublishAnIncompleteDay() = runTest {
        failAt = 4
        assertFailsWith<IllegalStateException> { read() }
        assertNull(rooms.readStaleRooms(campus, buildings, day, true))
        calls.clear()
        failAt = -1
        loseOwnerAt = 2
        assertFailsWith<CancellationException> { read() }
        assertEquals(3, calls.count { it == JwxtEndpoint.ROOM_QUERY })
        active = true
        assertNull(rooms.readStaleRooms(campus, buildings, day, true))
    }
}
