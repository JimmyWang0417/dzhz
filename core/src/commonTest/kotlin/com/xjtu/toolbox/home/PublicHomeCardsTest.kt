package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.calendar.*
import com.xjtu.toolbox.emptyroom.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.yellowpage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.*

class PublicHomeCardsTest {
    private val now = LocalDateTime.parse("2026-09-07T08:00")
    private val cards = PublicHomeCards(now = { now })

    @Test fun busUsesNextRunAndWrapsAfterLastDeparture() = runTest {
        fun run(time: String) = BusRun("校车", time, "班车", 20, 17, "", "甲", "乙", emptyList())
        var runs = listOf(run("09:30"), run("07:30"), run("08:00"))
        val bus = object : BusSource {
            override suspend fun runs(date: LocalDate): List<BusRun> {
                assertEquals(now.date, date)
                return runs
            }
        }
        assertEquals(HomeStat("08:00", "甲 → 乙 · 余 3 座"), cards.bus(bus))
        runs = listOf(run("07:30"), run("06:30"))
        assertEquals("06:30", cards.bus(bus)?.value)
        runs = emptyList()
        assertNull(cards.bus(bus))
    }

    @Test fun calendarDropsPastEventsAndShowsUpToEight() = runTest {
        val events = (16 downTo 6).map {
            val date = LocalDate(2026, 9, it)
            CalendarEvent("id$it", date, date, "事件$it", "", 1, "")
        }
        val term = SchoolTerm("1", now.date, LocalDate(2026, 12, 30), "秋", "2026", 16, 90, events)
        var items = listOf(term)
        val calendar = object : SchoolCalendarSource {
            override suspend fun terms() = items
        }
        val stat = assertNotNull(cards.calendar(calendar))
        assertEquals("第 1 周", stat.value)
        assertEquals("秋", stat.detail)
        assertEquals((7..14).map { "9/$it · 事件$it" }, stat.lines.map { it.text })
        items = listOf(term.copy(startDate = LocalDate(2026, 9, 8)))
        assertEquals("学期未开始", cards.calendar(calendar)?.value)
        items = emptyList()
        assertNull(cards.calendar(calendar))
    }

    @Test fun phoneBookCountsDepartments() = runTest {
        val source = object : YellowPageSource {
            override suspend fun getData(forceRefresh: Boolean) =
                YellowPageData(departments = List(3) { YellowPageDepartment(id = it) })
        }
        assertEquals(HomeStat("3 个机构", "常用校内电话"), cards.yellowPage(source))
    }

    @Test fun roomSummaryUsesFavoritesAndCurrentPeriod() = runTest {
        val prefs = keyValueStore("test_public_home_rooms")
        prefs.putString("empty_room_last_campus", "兴庆校区")
        prefs.putString("empty_room_last_buildings_兴庆校区", "主楼A")
        val source = object : EmptyRoomSource {
            override val availableSources = listOf(RoomSource.CDN)
            override fun availableDates() = listOf(now.date.toString())
            override suspend fun liveSnapshot(campus: String, force: Boolean): LiveSnapshot = error("unexpected live request")
            override fun readStaleLive(campus: String) = null
            override suspend fun seatCount(roomName: String) = null
            override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean) = null
            override suspend fun rooms(
                campus: String, buildings: Set<String>, date: String, direct: Boolean, force: Boolean,
                onProgress: (Int, Int) -> Unit,
            ): List<RoomInfo> {
                assertEquals("兴庆校区", campus)
                assertFalse(direct)
                assertFalse(force)
                return listOf(RoomInfo("主楼B1", 1, listOf(0, 0, 0)), RoomInfo("主楼A1", 1, listOf(0, 1)),
                    RoomInfo("主楼A2", 1, listOf(1, 0)), RoomInfo("主楼A3"))
            }
        }
        try {
            val stat = assertNotNull(PublicHomeCards({ now }, { prefs }).emptyRoom(source))
            assertEquals("2 间", stat.value)
            assertEquals(listOf("主楼A1", "主楼B1"), stat.lines.map { it.text })
            assertEquals("空至第 1 节", stat.lines.first().detail)
            assertNull(PublicHomeCards({ LocalDateTime.parse("2026-09-07T23:30") }, { prefs }).emptyRoom(source))
        } finally {
            prefs.clear()
        }
    }

    @Test fun focusedReturnOnlyAdvancesOneCardAndRespectsMinimumInterval() = runTest {
        val calls = mutableListOf<AppRoute>()
        var tick = 100L
        val feeds = listOf(AppRoute.CampusBus, AppRoute.EmptyRoom).map { route ->
            HomeFeed(route, 600_000L) { calls += route; HomeStat(route.id) }
        }
        var queries = 0
        val round = PublicHomeRound(feeds, { true }, { queries++; null }, { tick })
        round.refresh(false)
        assertEquals(listOf<AppRoute>(AppRoute.EmptyRoom, AppRoute.CampusBus), calls)
        calls.clear()
        tick += 29_999
        round.refresh(true)
        assertTrue(calls.isEmpty())
        assertEquals(1, queries)
        tick++
        round.refresh(false, AppRoute.CampusBus)
        assertEquals(listOf<AppRoute>(AppRoute.CampusBus), calls)
        assertEquals(2, queries)
    }

    @Test fun detailReturnWaitsForTheActiveRound() = runTest {
        var tick = 0L
        var calls = 0
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val round = PublicHomeRound(listOf(HomeFeed(AppRoute.CampusBus, 600_000L) {
            if (++calls == 2) {
                entered.complete(Unit)
                release.await()
            }
            HomeStat("v$calls")
        }), { true }, { true }, { tick })
        round.refresh(false)
        tick += 600_000
        val inFlight = launch { round.refresh(false) }
        entered.await()
        val returning = launch(start = CoroutineStart.UNDISPATCHED) {
            round.refresh(false, AppRoute.CampusBus)
        }
        assertFalse(returning.isCompleted)
        release.complete(Unit)
        inFlight.join()
        returning.join()
        assertEquals(2, calls)
    }

    @Test fun staleResultAndCancellationDoNotPublishOrFetchAnotherCard() = runTest {
        var active = true
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val feeds = listOf(
            HomeFeed(AppRoute.CampusBus, 600_000L) { entered.complete(Unit); release.await(); HomeStat("旧") },
            HomeFeed(AppRoute.YellowPage, 600_000L) { fail("should not start") },
        )
        val round = PublicHomeRound(feeds, { active }, { true })
        val work = launch { round.refresh(false) }
        entered.await()
        active = false
        release.complete(Unit)
        work.join()
        assertTrue(round.stats.isEmpty())
        val cancelled = PublicHomeRound(listOf(HomeFeed(AppRoute.CampusBus, 600_000L) {
            throw CancellationException("leave")
        }), { true }, { true })
        assertFailsWith<CancellationException> { cancelled.refresh(false) }
        assertTrue(cancelled.stats.isEmpty())
    }

    @Test fun failurePreservesGoodDataAndOfflineDoesNotAdvanceStamp() = runTest {
        var tick = 1_000L
        var calls = 0
        var online = true
        val round = PublicHomeRound(listOf(HomeFeed(AppRoute.CampusBus, 600_000L) {
            if (++calls == 2) error("offline")
            HomeStat("v$calls")
        }), { true }, { online }, { tick })
        round.refresh(false)
        tick += 600_000L
        round.refresh(false)
        assertEquals("v1", round.stats.values.single().value)
        tick += 1_799_999L
        round.refresh(false)
        assertEquals(2, calls)
        tick++
        online = false
        round.refresh(false)
        assertEquals(2, calls)
        online = true
        round.refresh(false)
        assertEquals("v3", round.stats.values.single().value)
    }

    @Test fun unvalidatedSessionNeverReauthenticatesEarly() {
        val feed = object : MobileHomeFeed {
            override val route = AppRoute.CampusCard
            override val ttlMs = 600_000L
            override val loginType = LoginType.CAMPUS_CARD
            override val ttlNow = { ttlMs }
        }
        assertEquals(feed.ttlMs, feed.interval(true, null) { false })
        assertEquals(30_000L, feed.interval(false, feed.route) { true })
    }

    @Test fun onlyAcceptedPullsInvalidateNetworkStatus() = runTest {
        val requests = MobileHomeRefresh()
        requests.request(false)
        assertEquals(0L, requests.manualRevision)
        requests.request(true)
        requests.request(true)
        assertEquals(1L, requests.manualRevision)
        requests.consume(assertNotNull(requests.pending)) {}
        requests.request(true)
        assertEquals(2L, requests.manualRevision)
    }

    @Test fun unrelatedReturnsCannotDisplaceTrackedReturnsWhileRefreshing() = runTest {
        val requests = MobileHomeRefresh()
        val round = PublicHomeRound(listOf(HomeFeed(AppRoute.Lms(), 600_000L) { null }), { true }, { true })
        val discussions = PublicHomeRound(listOf(HomeFeed(AppRoute.Community, 600_000L) { null }), { true }, { true })
        requests.request(true)
        requests.consume(assertNotNull(requests.pending)) {
            requests.requestReturn(AppRoute.Lms(), round, discussions)
            requests.requestReturn(AppRoute.Settings, round, discussions)
            requests.requestReturn(AppRoute.Lms(courseId = 42), round, discussions)
        }
        requests.consume(assertNotNull(requests.pending)) {
            assertFalse(it.force)
            assertEquals<AppRoute?>(AppRoute.Lms(), it.from)
            requests.requestReturn(AppRoute.Community, round, null)
            assertNull(requests.pending)
            requests.requestReturn(AppRoute.Community, round, discussions)
            requests.requestReturn(AppRoute.Settings, round, discussions)
        }
        assertEquals<AppRoute?>(AppRoute.Community, requests.pending?.from)
    }

    @Test fun returnDoesNotOverridePullAndCancellationStopsSpinner() = runTest {
        val control = MobileHomeRefresh()
        control.request(true)
        val first = assertNotNull(control.pending)
        control.request(false, AppRoute.EmptyRoom)
        assertSame(first, control.pending)
        assertFailsWith<CancellationException> {
            control.consume(first) { throw CancellationException() }
        }
        assertFalse(control.refreshing)
        assertNull(control.pending)
        control.consume(first) { fail("already handled") }
    }
}
