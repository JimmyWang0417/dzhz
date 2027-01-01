package com.xjtu.toolbox.agent

import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.demo.DemoEmptyRoomSource
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.emptyroom.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Clock

class RoomAgentQueriesTest {
    private val now = LocalDateTime(2026, 11, 10, 8, 5)
    private val args = buildJsonObject { put("campus", "兴庆"); put("building", "主楼A") }

    private class Source(
        val supportsLive: Boolean = false,
        private val roomRows: List<RoomInfo> = listOf(
            RoomInfo("主楼A-101", 36, listOf(0, 0, 0, 1)),
            RoomInfo("主楼A-102", 42, listOf(0, 1, 0, 1)),
        ),
    ) : EmptyRoomSource by DemoEmptyRoomSource(Clock.System) {
        override val availableSources = if (supportsLive) listOf(RoomSource.LIVE, RoomSource.CDN) else listOf(RoomSource.CDN)
        var liveCalls = 0
        val requests = mutableListOf<Triple<String, Set<String>, String>>()
        var failure: Exception? = null
        var liveFailure: Exception? = null
        override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot {
            liveCalls++
            liveFailure?.let { throw it }
            return LiveSnapshot(campus, listOf("主楼A"), listOf(
                LiveRoom("主楼A-101", "主楼A", LiveRoomStatus.FREE, seats = 36),
                LiveRoom("主楼A-102", "主楼A", LiveRoomStatus.IN_CLASS),
            ), 123456789L)
        }

        override suspend fun rooms(
            campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
            onProgress: (done: Int, total: Int) -> Unit,
        ): List<RoomInfo> {
            requests += Triple(campus, buildings, date)
            failure?.let { throw it }
            return roomRows
        }
    }

    @Test fun expiredLiveSessionStillAnswersFromTimetable() = runTest {
        val source = Source(supportsLive = true)
        source.liveFailure = object : Exception("expired"), SessionExpiredFailure {}
        val result = RoomAgentQueries.query(source, args, now = now)
        assertContains(result.text, "basis: timetable; live: unavailable")
        assertContains(result.text, "主楼A-101")
        assertEquals(1, source.liveCalls)
    }

    @Test fun unavailableLiveUsesTimetableAndLabelsIt() = runTest {
        val source = Source()
        val result = RoomAgentQueries.query(source, args, now = now)
        assertContains(result.text, "basis: timetable; live: unavailable")
        assertEquals(0, source.liveCalls)
        assertEquals(Triple("兴庆校区", setOf("主楼A"), "2026-11-10"), source.requests.single())
        assertEquals("slots", assertIs<RoomWidget>(result.widget).display.view)
    }

    @Test fun constraintsUseTomorrowAndContinuousSections() = runTest {
        val source = Source(true)
        val result = RoomAgentQueries.query(source, buildJsonObject {
            put("date", "明天")
            put("sections", buildJsonArray { add(1); add(3) })
            put("min_free_sections", 2)
        }, usualCampus = UsualCampus.Choice("兴庆校区", UsualCampus.Basis.CHOSEN), now = now)
        assertEquals("2026-11-11", source.requests.single().third)
        assertContains(result.text, "兴庆校区（setting）")
        assertEquals("主楼A-101", assertIs<RoomWidget>(result.widget).rooms.single().name)
        assertFalse("主楼A-102" in result.text)
        assertEquals(0, source.liveCalls)
    }

    @Test fun liveOnlyAndCombinedViewReturnOneCardEach() = runTest {
        val source = Source(true)
        val live = RoomAgentQueries.query(source, args, now = now)
        assertEquals(1, assertIs<LiveRoomWidget>(live.widget).rooms.size)
        assertTrue(source.requests.isEmpty())
        val combined = RoomAgentQueries.query(source, buildJsonObject { put("view", "both") }, now = now)
        val widget = assertIs<RoomWidget>(combined.widget)
        assertEquals("both", widget.display.view)
        assertEquals(1, widget.liveRooms.size)
        assertEquals(2, widget.rooms.size)
        assertEquals(2, source.liveCalls)
    }

    @Test fun malformedDateNeverFallsBackToTodaysRooms() = runTest {
        val source = Source(true)
        for (date in listOf("2026-02-29", "2026/11/11", "invalid-private-date")) {
            val result = RoomAgentQueries.query(source, buildJsonObject { put("date", date) }, now = now)
            assertEquals(ToolReply.badFormat("date", "今天/明天/yyyy-MM-dd"), result.text)
            assertNull(result.widget)
        }
        for (date in listOf(JsonPrimitive(20261111), JsonArray(emptyList()), JsonObject(emptyMap()))) {
            assertFailsWith<IllegalArgumentException> {
                RoomAgentQueries.query(source, buildJsonObject { put("date", date) }, now = now)
            }
        }
        assertTrue(source.requests.isEmpty())
        assertEquals(0, source.liveCalls)
    }

    @Test fun missingTimetableIsNotARequestFailureOrAnOccupiedBuilding() = runTest {
        val source = Source(true)
        source.failure = NoDataException("private-detail")
        val result = RoomAgentQueries.query(source, buildJsonObject {
            put("campus", "兴庆")
            put("building", "主楼A")
            put("date", "2026-11-11")
        }, now = now)
        assertEquals("2026-11-11", source.requests.single().third)
        assertEquals(0, source.liveCalls)
        assertContains(result.text, ToolReply.empty("empty_rooms_data; date: 2026-11-11; campus: 兴庆校区"))
        assertFalse("private-detail" in result.text)
        assertFalse("error:" in result.text)
        assertNull(result.widget)
    }

    @Test fun invalidSectionsDoNotCallTransport() = runTest {
        val source = Source(true)
        assertFailsWith<IllegalArgumentException> {
            RoomAgentQueries.query(source, buildJsonObject { put("section", 12) }, now = now)
        }
        assertEquals(0, source.liveCalls)
        assertTrue(source.requests.isEmpty())
    }

    @Test fun cancellationPropagatesAndFailureTextIsSanitized() = runTest {
        val source = Source()
        source.failure = CancellationException()
        assertFailsWith<CancellationException> { RoomAgentQueries.query(source, args, now = now) }
        source.failure = IllegalStateException("private-url")
        val result = RoomAgentQueries.query(source, args, now = now)
        assertContains(result.text, "课表查询失败")
        assertFalse("private-url" in result.text)
        assertNull(result.widget)
    }

    @Test fun untilFiltersRoomsByTodaysStayAndFormatsEmptyReply() = runTest {
        // 冬季作息（11 月）：08:05 第 1 节上课中；第 2 节 09:00 开始，第 5 节 14:00 开始。
        val source = Source(
            supportsLive = true,
            roomRows = listOf(
                RoomInfo("主楼A-101", 36, List(11) { if (it == 4) 1 else 0 }),
                RoomInfo("主楼A-102", 42, List(11) { if (it == 1) 1 else 0 }),
                RoomInfo("主楼A-103", 50, List(11) { 0 }),
                RoomInfo("主楼A-104", 30, List(4) { 0 }),
            ),
        )
        val result = RoomAgentQueries.query(source, buildJsonObject {
            put("campus", "兴庆")
            put("building", "主楼A")
            put("until", "11:00")
        }, now = now)
        val widget = assertIs<RoomWidget>(result.widget)
        assertEquals(listOf("主楼A-103", "主楼A-101"), widget.rooms.map { it.name })
        assertContains(result.text, "能坐到11:00")
        assertContains(result.text, "主楼A-101｜36 座｜空闲节次 1,2,3,4,6,7,8,9,10,11｜教室 14:00 有课")
        assertContains(result.text, "主楼A-103｜50 座｜空闲节次 1,2,3,4,5,6,7,8,9,10,11｜教室今天没有课了")
        assertFalse("主楼A-102" in result.text)
        assertFalse("主楼A-104" in result.text)
        assertEquals(0, source.liveCalls)

        val none = RoomAgentQueries.query(
            Source(roomRows = listOf(RoomInfo("主楼A-101", 36, List(11) { if (it == 4) 1 else 0 }))),
            buildJsonObject {
                put("campus", "兴庆")
                put("building", "主楼A")
                put("until", "15:00")
            },
            now = now,
        )
        assertContains(none.text, "; until: 15:00")
        assertNull(none.widget)
    }

    @Test fun untilRejectedOnTomorrowAndPastOrCurrentTime() = runTest {
        val source = Source(supportsLive = true)
        val tomorrow = RoomAgentQueries.query(source, buildJsonObject {
            put("campus", "兴庆")
            put("building", "主楼A")
            put("date", "明天")
            put("until", "11:00")
        }, now = now)
        assertEquals(ToolReply.badValue("date", "今天（until 只看今天）"), tomorrow.text)
        assertNull(tomorrow.widget)

        for (badUntil in listOf("08:05", "08:00")) {
            val past = RoomAgentQueries.query(source, buildJsonObject {
                put("campus", "兴庆")
                put("building", "主楼A")
                put("until", badUntil)
            }, now = now)
            assertEquals(ToolReply.outOfRange("until", "晚于现在"), past.text)
            assertNull(past.widget)
        }
        assertTrue(source.requests.isEmpty())
        assertEquals(0, source.liveCalls)
    }

    @Test fun mySeatLineIsEmittedInHeaderRightAfterOrigin() = runTest {
        val seat = "my_seat: 主楼A-101（教室 14:00 有课）\n"
        val timetableResult = RoomAgentQueries.query(Source(), args, now = now, mySeatLine = { seat })
        val lines = timetableResult.text.lines()
        assertTrue(lines[0].startsWith("origin:"))
        assertEquals(seat.trimEnd(), lines[1])

        val liveResult = RoomAgentQueries.query(Source(true), args, now = now, mySeatLine = { seat })
        val liveLines = liveResult.text.lines()
        assertTrue(liveLines[0].startsWith("origin:"))
        assertEquals(seat.trimEnd(), liveLines[1])
        assertTrue(liveLines[2].startsWith("实时状态（"))
    }

    @Test fun wholeBuildingQueryMatchesSeparatedWingsWhileWingQueryStaysSpecific() = runTest {
        val eastSource = Source()
        RoomAgentQueries.query(eastSource, buildJsonObject {
            put("campus", "兴庆")
            put("building", "东一楼")
        }, now = now)
        assertEquals(setOf("东1东", "东1西"), eastSource.requests.single().second)

        val westSource = Source()
        RoomAgentQueries.query(westSource, buildJsonObject {
            put("campus", "兴庆")
            put("building", "西二楼")
        }, now = now)
        assertEquals(setOf("西2东", "西2西"), westSource.requests.single().second)

        val singleWingSource = Source()
        RoomAgentQueries.query(singleWingSource, buildJsonObject {
            put("campus", "兴庆")
            put("building", "东一楼东翼")
        }, now = now)
        assertEquals(setOf("东1东"), singleWingSource.requests.single().second)
    }
}
