package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlin.time.Clock

class SessionRoomsTest {
    private val cdn = CdnRoomSource { error("unexpected timetable request") }
    private val campus = "兴庆校区"

    private class MemoryStore(private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) : EmptyRoomStore {
        private val json = mutableMapOf<String, Pair<String, Long>>()
        override fun readJson(key: String, maxAgeDays: Int): String? = json[key]?.first
        override fun writeJson(key: String, json: String) { this.json[key] = json to now() }
        override fun readJsonAnyAge(key: String): String? = json[key]?.first
        override fun savedAt(key: String): Long = json[key]?.second ?: 0L
        override fun readRoomList(key: String, maxAgeDays: Int): List<RoomInfo>? = null
        override fun readRoomListStale(key: String): List<RoomInfo>? = null
        override fun writeRoomList(key: String, rooms: List<RoomInfo>) = Unit
        override fun readCodeMap(key: String, maxAgeDays: Int): Map<String, String>? = null
        override fun writeCodeMap(key: String, data: Map<String, String>) = Unit
    }

    private fun liveChannel(owner: () -> Boolean, calls: MutableList<String>, body: String) = object : SiteChannel {
        override val siteName = "智慧教室"
        override val loginEpoch = 0L
        override fun token(name: String): String? = null
        override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
        override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
            if (!owner()) throw CancellationException("inactive")
            calls += request.url
            return SiteReply(200, request.url, body.encodeToByteArray())
        }
        override suspend fun image(url: String, referer: String?): ByteArray? = null
    }

    @Test fun appEmptyRoomSourceReusesRecentLiveSnapshotAndStopsWhenInactive() = runTest {
        var owner = true
        val calls = mutableListOf<String>()
        val store = MemoryStore()
        val channel = liveChannel(
            { owner },
            calls,
            """{"code":0,"data":{"buildingData":["主楼"],"classroomStatusData":{"主楼":[{"classroomName":"101","status":0,"studentNum":0,"seatNum":"40"}]}}}""",
        )
        val source = AppEmptyRoomSource(cdn, store, openLive = { channel }, openJwxt = { error("unused") })
        assertEquals(listOf(RoomSource.LIVE, RoomSource.CDN, RoomSource.DIRECT), source.availableSources)
        val first = source.liveSnapshot(campus, force = false)
        assertTrue(first.rooms.isNotEmpty())
        val cached = source.liveSnapshot(campus, force = false)
        assertEquals(store.savedAt("live|$campus"), cached.fetchedAt)
        assertEquals(1, calls.size)
        val forced = source.liveSnapshot(campus, force = true)
        assertEquals(2, calls.size)
        assertNotNull(source.readStaleLive(campus))
        assertNull(source.readStaleLive("雁塔校区"))
        assertEquals(store.savedAt("live|$campus"), source.readStaleLive(campus)?.fetchedAt)
        owner = false
        assertFailsWith<CancellationException> { source.liveSnapshot(campus, force = true) }
        assertEquals(2, calls.size)
    }

    @Test fun accountChangeDuringReadDoesNotPublishOrCacheTheReply() = runTest {
        var owner = true
        val store = MemoryStore()
        val channel = object : SiteChannel {
            override val siteName = "智慧教室"
            override val loginEpoch = 0L
            override fun token(name: String): String? = null
            override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
            override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
                owner = false
                throw CancellationException("switched")
            }
            override suspend fun image(url: String, referer: String?): ByteArray? = null
        }
        val source = AppEmptyRoomSource(cdn, store, openLive = { channel }, openJwxt = { error("unused") })
        assertFailsWith<CancellationException> { source.liveSnapshot(campus, force = true) }
        owner = true
        assertNull(source.readStaleLive(campus))
    }
}
