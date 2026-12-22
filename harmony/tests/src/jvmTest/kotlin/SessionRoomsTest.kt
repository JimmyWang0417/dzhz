package com.xjtu.toolbox.emptyroom

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SessionRoomsTest {
    private val cdn = CdnRoomSource { error("unexpected timetable request") }
    private val campus = "兴庆校区"

    @Test fun pageAndSilentToolsShareOnlyTheCurrentSessionsRecentSnapshots() = runTest {
        var now = 1_000L
        var owner = true
        val calls = mutableListOf<Boolean>()
        val rooms = SessionRooms({ owner }, { now }) { name, interactive ->
            calls += interactive
            LiveSnapshot(name, emptyList(), emptyList(), now)
        }
        val page = rooms.source(cdn, true)
        val tools = rooms.source(cdn, false)
        assertEquals(listOf(RoomSource.LIVE, RoomSource.CDN), page.availableSources)
        val first = page.liveSnapshot(campus, false)
        now += LiveRoomQuery.FRESH_MS
        assertSame(first, tools.liveSnapshot(campus, false))
        now++
        val renewed = tools.liveSnapshot(campus, false)
        assertNotSame(first, renewed)
        val forced = page.liveSnapshot(campus, true)
        assertNotSame(renewed, forced)
        assertNull(tools.readStaleLive("雁塔校区"))
        assertEquals(listOf(true, false, true), calls)
        now += LiveRoomQuery.STALE_MS
        assertSame(forced, tools.readStaleLive(campus))
        now++
        assertNull(page.readStaleLive(campus))
        now = forced.fetchedAt - 1
        assertNull(page.readStaleLive(campus))
        now++
        owner = false
        assertNull(tools.readStaleLive(campus))
        assertFailsWith<CancellationException> { page.liveSnapshot(campus, false) }
        assertEquals(3, calls.size)
    }

    @Test fun accountChangeDuringReadDoesNotPublishOrCacheTheReply() = runTest {
        var owner = true
        val page = SessionRooms({ owner }, { 42L }) { name, _ ->
            owner = false
            LiveSnapshot(name, emptyList(), emptyList(), 42L)
        }.source(cdn, true)
        assertFailsWith<CancellationException> { page.liveSnapshot(campus, true) }
        owner = true
        assertNull(page.readStaleLive(campus))
    }
}
