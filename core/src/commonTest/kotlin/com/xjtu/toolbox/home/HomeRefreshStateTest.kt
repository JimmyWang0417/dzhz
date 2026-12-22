package com.xjtu.toolbox.home

import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class HomeRefreshStateTest {
    @Test fun unreadableIntervalDoesNotStopTheRound() = runTest {
        val calls = mutableListOf<AppRoute>()
        val library = HomeFeed(AppRoute.Library, LIBRARY_REFRESH_MS, ttlNow = { error("unavailable") }) {
            calls += AppRoute.Library
            HomeStat("library")
        }
        val next = HomeFeed(AppRoute.Notification, 1L) {
            calls += AppRoute.Notification
            HomeStat("notice")
        }
        assertEquals(LIBRARY_REFRESH_MS, library.interval(false, null) { false })
        PublicHomeRound(listOf(library, next), { true }, { true }).refresh(false)
        assertEquals(listOf<AppRoute>(AppRoute.Library, AppRoute.Notification), calls)
    }

    private class Blocked : Exception(), CampusAuthenticationBlocked
    private class DeferredSite : Exception(), SiteAuthenticationDeferred

    @Test fun authenticationFailuresNeverWriteRetryStamps() = runTest {
        val calls = mutableListOf<String>()
        var failure: Exception? = Blocked()
        val feeds = listOf(
            HomeFeed(AppRoute.CampusBus, 600_000L) {
                calls += "bus"
                failure?.let { throw it }
                HomeStat("ok")
            },
            HomeFeed(AppRoute.YellowPage, 600_000L) { calls += "phone"; HomeStat("ok") },
        )
        val round = PublicHomeRound(feeds, { true }, { true }, { 1000L })
        round.refresh(false)
        assertEquals(listOf("bus"), calls)
        failure = DeferredSite()
        round.refresh(false)
        assertEquals(listOf("bus", "bus", "phone"), calls)
        failure = null
        round.refresh(false)
        assertEquals(listOf("bus", "bus", "phone", "bus"), calls)
        assertFailsWith<CancellationException> { homeRefreshFailure(CancellationException()) }
    }

    @Test fun scoreFallbackCannotHideAuthenticationFailures() = runTest {
        assertFailsWith<DeferredSite> {
            loadScoreHome({ throw DeferredSite() }, { error("term") }, { null })
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun visibleGuestCardsExpireLocallyWithoutARefreshOrAnotherNetworkCheck() = runTest {
        var checks = 0
        var reads = 0
        val specs = listOf(HomeFeedSpec.BUS, HomeFeedSpec.EMPTY_ROOM, HomeFeedSpec.NOTICES)
        val feeds = specs.map { spec -> HomeFeed(spec) { reads++; HomeStat(spec.name) } }
        var clockAdjustment = 0L
        val round = PublicHomeRound(feeds, { true }, { checks++; true }, { testScheduler.currentTime + clockAdjustment })
        round.refresh(false)
        backgroundScope.launch { round.observeExpiry() }
        advanceTimeBy(PublicHomeCards.BUS_MS)
        runCurrent()
        assertEquals(3, round.stats.size)
        advanceTimeBy(1)
        runCurrent()
        val expected = mapOf(AppRoute.Notification.id to HomeStat("NOTICES"))
        assertEquals(expected, round.stats)
        // 即使校时回拨，定时清理过的班次也不能恢复。
        clockAdjustment = -60_000L
        assertEquals(expected, round.stats)
        assertEquals(1, checks)
        assertEquals(3, reads)
    }

    @Test fun offlineRestoreAndRetryBackoffDoNotRenewTheOriginalBusLifetime() = runTest {
        val owner = "home-bus-timing"
        HomeRefreshState.clearAccount(owner)
        try {
            var tick = 10_000_000L
            val feed = HomeFeed(HomeFeedSpec.BUS) { error("offline") }
            val id = AppRoute.CampusBus.id
            val stat = HomeStat("09:30")
            HomeRefreshState(owner, clock = { tick }).complete(feed, stat, tick)
            tick += PublicHomeCards.BUS_MS - 1L
            val restored = HomeRefreshState(owner, clock = { tick })
            restored.restorePublic(listOf(feed))
            restored.mark(id, HomeRefreshPolicy.retryStamp(tick, feed.ttlMs, failed = true))
            tick++
            assertEquals(stat, restored.stats[id])
            tick++
            assertNull(restored.stats[id])
            assertFalse(HomeRefreshPolicy.due(tick, restored.last(id), feed.ttlMs))
        } finally { HomeRefreshState.clearAccount(owner) }
    }

    @Test fun restartRestoresTheOwnersPublicCardsBeforeNetworkChecksAndExpiresTimeSensitiveRows() = runTest {
        val owner = "home-public-fixture"
        val other = "home_public_fixture"
        fun clear() = listOf(owner, other).forEach { HomeRefreshState.clearAccount(it) }
        clear()
        try {
            var tick = 1_000_000L
            var calls = 0
            val specs = listOf(HomeFeedSpec.BUS, HomeFeedSpec.EMPTY_ROOM, HomeFeedSpec.CALENDAR,
                HomeFeedSpec.NOTICES, HomeFeedSpec.YELLOW_PAGE)
            val cards = specs.associate { it.route.id to HomeStat(it.name, "详情", listOf(HomeLine("项目")), 2) }
            val feeds = specs.map { spec -> HomeFeed(spec) { calls++; cards.getValue(spec.route.id) } }
            fun round(account: String?, connected: Boolean) = PublicHomeRound(
                feeds, { true }, { connected }, { tick }, HomeRefreshState(account, clock = { tick }),
            )
            round(owner, true).refresh(false)
            assertEquals(specs.size, calls)
            for (absent in listOf(other, null)) {
                val isolated = round(absent, false)
                isolated.refresh(false)
                assertTrue(isolated.stats.isEmpty())
            }
            val restored = round(owner, false)
            restored.refresh(false)
            assertEquals(cards, restored.stats)
            round(owner, true).refresh(false)
            assertEquals(specs.size, calls)
            tick += PublicHomeCards.BUS_MS + 1
            restored.refresh(false)
            assertEquals(cards - AppRoute.CampusBus.id - AppRoute.EmptyRoom.id, restored.stats)
            round(owner, true).refresh(false)
            assertEquals(specs.size + 2, calls)
            HomeRefreshState.clearAccount(owner)
            val cleared = round(owner, false)
            cleared.refresh(false)
            assertTrue(cleared.stats.isEmpty())
        } finally { clear() }
    }

    @Test fun failedPublicReadPreservesCacheButEmptyClearsItAndOtherSessionsStayInMemory() = runTest {
        val owner = "home-public-result"
        HomeRefreshState.clearAccount(owner)
        try {
            var tick = 1_000_000L
            var count = 0
            val feeds = listOf(
                HomeFeed(HomeFeedSpec.CALENDAR) {
                    when (++count) {
                        1 -> HomeStat("第 3 周")
                        2 -> error("offline")
                        else -> null
                    }
                },
                HomeFeed(HomeFeedSpec.TERM_REPORT) { HomeStat("report") },
                HomeFeed(HomeFeedSpec.COMMUNITY) { HomeStat("post") },
            )
            fun round(online: Boolean) = PublicHomeRound(
                feeds, { true }, { online }, { tick }, HomeRefreshState(owner, clock = { tick }),
            )
            suspend fun restored(): Map<String, HomeStat> {
                val offline = round(false)
                offline.refresh(false)
                return offline.stats
            }
            round(true).refresh(false)
            val expected = mapOf(AppRoute.SchoolCalendar.id to HomeStat("第 3 周"))
            assertEquals(expected, restored())
            tick += PublicHomeCards.CALENDAR_MS
            round(true).refresh(false)
            assertEquals(expected, restored())
            tick += HomeRefreshPolicy.FAILURE_RETRY_MS
            round(true).refresh(false)
            assertEquals(3, count)
            assertTrue(restored().isEmpty())
            val rejected = HomeRefreshState(owner, publishIfCurrent = {}, clock = { tick })
            rejected.complete(feeds.first(), HomeStat("stale"), tick)
            assertTrue(restored().isEmpty())
        } finally { HomeRefreshState.clearAccount(owner) }
    }

    @Test fun explicitClearDropsOnlyTheOwnersPublicCacheAndRejectsAnOlderRound() = runTest {
        val owner = "clear-home-fixture"
        val other = "clear_home_fixture"
        fun clear() = listOf(owner, other).forEach { HomeRefreshState.clearAccount(it) }
        clear()
        try {
            val key = AppRoute.CampusBus.id
            val entry = HomeStat("下一班 09:30")
            val feed = HomeFeed(HomeFeedSpec.BUS) { entry }
            val state = HomeRefreshState(owner)
            val round = PublicHomeRound(listOf(feed), { true }, { true }, state = state)
            round.refresh(false)
            val second = HomeRefreshState(other)
            second.complete(feed, entry, 1L)
            val prefs = com.xjtu.toolbox.platform.keyValueStore(
                "home_refresh" + com.xjtu.toolbox.account.AccountContext.scheduleSuffix(owner), retainCorruptCopy = false,
            )
            prefs.putString("keep", "preference")
            prefs.putString("keep#written_at", "2")
            val privateStamp = MobileHomeSummaries.stampKey(AppRoute.Judge.id)
            prefs.putString(privateStamp, "123")
            val bytes = prefs.getString(MobileHomeSummaries.summaryKey(key))!!.encodeToByteArray().size.toLong()
            assertTrue(bytes > 0L)
            assertEquals(bytes, HomeRefreshState.visitCache(owner, false))
            assertEquals(0L, HomeRefreshState.visitCache("", true))
            assertEquals(entry, round.stats[key])
            assertEquals(bytes, HomeRefreshState.visitCache(owner, true))
            assertNull(round.stats[key])
            state.complete(feed, HomeStat("迟到"), 2L)
            assertNull(round.stats[key])
            assertEquals(0L, HomeRefreshState.visitCache(owner, false))
            assertNull(prefs.getString(MobileHomeSummaries.stampKey(key)))
            assertNull(prefs.getString(MobileHomeSummaries.summaryKey(key) + "#written_at"))
            assertEquals("preference", prefs.getString("keep"))
            assertEquals("2", prefs.getString("keep#written_at"))
            assertEquals("123", prefs.getString(privateStamp))
            assertEquals(bytes, HomeRefreshState.visitCache(other, false))
            assertEquals(entry, second.stats[key])
            round.refresh(false)
            assertEquals(entry, round.stats[key])
        } finally { clear() }
    }

    @Test fun restartHonorsOnlyTheOwnersStampWithCachedContent() = runTest {
        val owners = listOf("home-test", "home_test")
        fun clear() = owners.forEach { HomeRefreshState.clearAccount(it) }
        clear()
        try {
            var tick = 100_000_000L
            var calls = 0
            val feeds = listOf(HomeFeed(AppRoute.Lms(), HomeRefreshPolicy.LMS_MS) {
                calls++
                if (calls == 1) error("transient")
                HomeStat("ok")
            })
            suspend fun refresh(account: String, cached: Boolean = true) {
                val state = HomeRefreshState(account) { cached }
                PublicHomeRound(feeds, { true }, { true }, { tick }, state).refresh(false)
            }
            refresh(owners[0])
            tick += HomeRefreshPolicy.FAILURE_RETRY_MS - 1
            refresh(owners[0])
            assertEquals(1, calls)
            refresh(owners[1])
            assertEquals(2, calls)
            tick++
            refresh(owners[0])
            refresh(owners[0])
            assertEquals(3, calls)
            refresh(owners[0], cached = false)
            assertEquals(4, calls)
            HomeRefreshState.clearAccount(owners[0])
            HomeRefreshState(owners[0], publishIfCurrent = {}).mark(AppRoute.Lms().id, tick)
            refresh(owners[0])
            refresh(owners[1])
            assertEquals(5, calls)
        } finally {
            clear()
        }
    }
}
