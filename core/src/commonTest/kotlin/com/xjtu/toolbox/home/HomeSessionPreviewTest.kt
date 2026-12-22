package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.beijingEpochMs
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.widget.BalanceCard
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class HomeSessionPreviewTest {
    private val owner = "session-preview-fixture"
    private var now = beijingEpochMs("2026-03-08 23:59:00")
    private val today = campusDateTimeOf(now).date
    private val cache = KeyValueScheduleCacheStore(keyValueStore("session-preview-fixture")) { now }
    private val fact = LibrarySeatFact("A101", "南区", "已预约", listOf("入馆签到"), now)

    @BeforeTest @AfterTest fun clear() {
        cache.visitCache(true)
        HomeRefreshState.clearAccount(owner)
    }

    @Test fun onlyFreshActiveBookingsFromThisAccountActivationAreShownWithoutActions() {
        fun read(seat: LibrarySeatFact, activated: Long = 1L) =
            cachedLibraryHome(seat, activated, now, LIBRARY_REFRESH_MS)
        val preview = assertNotNull(read(fact))
        assertEquals("A101", preview.stat.value)
        assertEquals("上次查到 23:59 · 南区 · 已预约", preview.stat.detail)
        assertTrue(preview.stat.lines.isEmpty())
        assertEquals(now + 60_000 - 1, preview.validThrough)
        assertNull(read(fact, now + 1))
        assertNull(read(fact.copy(status = "已离馆")))
        assertNull(read(fact.copy(status = "")))
        assertNull(read(fact.copy(seat = "")))
        assertNull(read(fact.copy(at = now + 1)))
        assertNull(read(fact.copy(at = now - LIBRARY_REFRESH_MS - 1)))
        now += 60_000
        assertNull(read(fact))
    }

    @Test fun coldSeatPreviewNeverAdvancesRefreshOrReappearsAfterCancellationOrLiveRead() = runTest {
        val id = AppRoute.Library.id
        var observed: LibrarySeatFact? = fact
        var network = false
        var calls = 0
        val feed = HomeFeed(AppRoute.Library, LIBRARY_REFRESH_MS, HomeFeedSpec.LIBRARY.loginType,
            ttlNow = { 120_000L }) { calls++; null }
        val state = HomeRefreshState(owner, clock = { now }, learningCache = cache, cachedLibrary = { time, ttl ->
            assertEquals(120_000L, ttl)
            observed?.let { cachedLibraryHome(it, 1L, time, ttl) }
        })
        val round = PublicHomeRound(listOf(feed), { true }, { network }, { now }, state)
        round.refresh(false)
        assertEquals("A101", round.stats[id]?.value)
        assertNull(state.last(id))
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        observed = null
        round.refresh(false)
        assertNull(round.stats[id])
        assertEquals(0, calls)
        observed = fact
        network = true
        round.refresh(false)
        assertEquals(1, calls)
        network = false
        round.refresh(false)
        assertNull(round.stats[id])
    }

    @Test fun offlineReportTracksArchiveChangesWithoutAdvancingLiveRefreshOrCrossingMidnight() = runTest {
        val id = AppRoute.TermReport.id
        var local = HomeStat("已就绪")
        var hasCalendar = true
        var calls = 0
        var online = false
        val live = HomeStat("已刷新")
        val feed = HomeFeed(HomeFeedSpec.TERM_REPORT) { calls++; live }
        val state = HomeRefreshState(owner, clock = { now }, learningCache = cache,
            cachedTermReport = { if (hasCalendar) CachedHomeStat.throughCampusDay(local, it) else null })
        val round = PublicHomeRound(listOf(feed), { true }, { online }, { now }, state)
        round.refresh(false)
        assertEquals(local, round.stats[id])
        hasCalendar = false
        round.refresh(false)
        assertNull(round.stats[id])
        hasCalendar = true
        local = HomeStat("可回顾")
        round.refresh(false)
        assertEquals(local, round.stats[id])
        assertNull(state.last(id))
        assertEquals(0, calls)
        assertEquals(0L, HomeRefreshState.visitCache(owner, false))
        online = true
        round.refresh(false)
        assertEquals(live, round.stats[id])
        assertEquals(1, calls)
        now += 60_000
        assertNull(round.stats[id])
        val retired = HomeRefreshState(owner, publishIfCurrent = {}, clock = { now }, learningCache = cache,
            cachedTermReport = { CachedHomeStat.throughCampusDay(local, it) })
        retired.restorePublic(listOf(feed))
        assertNull(retired.stats[id])
    }

    @Test fun firstFrameUsesExistingSessionSummariesOnlyForTheRightAudienceAndRevision() = runTest {
        val routes = listOf(AppRoute.DegreeProgress, AppRoute.Fitness, AppRoute.Judge, AppRoute.Coupon, AppRoute.Iclassface)
        for (route in routes + listOf(AppRoute.Community, AppRoute.CampusBus, AppRoute.CampusCard)) {
            MobileHomeSummaries.publish(cache, route, HomeStat(route.id))
        }
        val version = cache.revision.value
        val preview = HomePreview.read(owner, cache, today, version, { true }) { BalanceCard(0f, cacheTime = 0L) }
        fun first() = preview.display(emptyMap(), null, today, cache.revision.value, now).initialStats()
        preview.readPushed(cache, AccountType.UNDERGRADUATE, version, { true }) { now }
        assertEquals(routes.map { it.id }.toSet(), first().keys)
        preview.readPushed(cache, AccountType.POSTGRADUATE, version, { true }) { now }
        assertEquals(setOf(AppRoute.Fitness.id, AppRoute.Judge.id, AppRoute.Coupon.id), first().keys)
        assertEquals(version, cache.revision.value)
        now += MobileHomeSummaries.PUSHED_TTL_MS + 1L
        assertTrue(first().isEmpty())
        preview.readPushed(cache, AccountType.POSTGRADUATE, version, { true }) { now }
        assertTrue(first().isEmpty())
        assertEquals(version, cache.revision.value)
    }

    @Test fun clearedOrSwitchedSessionsCannotRepublishAnOldPreview() = runTest {
        val id = AppRoute.Fitness.id
        val preview = HomePreview.read(owner, cache, today, cache.revision.value, { true }) { BalanceCard(0f, cacheTime = 0L) }
        MobileHomeSummaries.publish(cache, AppRoute.Fitness, HomeStat("体测"))
        val version = cache.revision.value
        fun first() = preview.display(emptyMap(), null, today, cache.revision.value, now).initialStats()
        var current = true
        preview.readPushed(cache, AccountType.UNDERGRADUATE, version, { current }) { current = false; now }
        assertNull(first()[id])
        preview.readPushed(cache, AccountType.UNDERGRADUATE, version, { true }) { now }
        assertEquals("体测", first()[id]?.value)
        cache.visitCache(true)
        assertNull(first()[id])
    }

    @Test fun completeSnapshotIsPreferredAndExpiredSnapshotFallsBackToSchedule() = runTest {
        ScheduleCache.writeCurrentTerm(cache, "term")
        ScheduleCache.writeStartDate(cache, "term", today)
        MobileHomeSummaries.writeSnapshot(cache, mapOf(AppRoute.JwappScore.id to HomeStat("来自快照")))

        val fresh = HomePreview.read(owner, cache, today, cache.revision.value, { true }) {
            BalanceCard(0f, cacheTime = now)
        }
        assertEquals("来自快照", fresh.display(emptyMap(), null, today, cache.revision.value, now)
            .initialStats()[AppRoute.JwappScore.id]?.value)

        now += MobileHomeSummaries.PUSHED_TTL_MS + 1L
        val expired = HomePreview.read(owner, cache, today, cache.revision.value, { true }) {
            BalanceCard(0f, cacheTime = now)
        }
        assertNull(expired.display(emptyMap(), null, today, cache.revision.value, now)
            .initialStats()[AppRoute.JwappScore.id])
    }
}
