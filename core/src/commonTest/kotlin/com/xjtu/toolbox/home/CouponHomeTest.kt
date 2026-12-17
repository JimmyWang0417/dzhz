package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.coupon.*
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class CouponHomeTest {
    private val today = LocalDate.parse("2026-12-29")
    private fun page(vararg dates: String) = CouponPage(
        dates.map { CouponRecord("id", "key", "", "", 0, 0, 0, "", it, "") }, 100,
    )

    private fun source(query: (CouponFilter) -> CouponPage) = object : CouponSource {
        override suspend fun queryCoupons(filter: CouponFilter, page: Int, pageSize: Int): CouponPage {
            assertEquals(1, page)
            assertEquals(20, pageSize)
            return query(filter)
        }
        override suspend fun getCouponDetail(showCardId: String): CouponDetail = error("unexpected detail")
        override suspend fun activateCoupon(showCardId: String): Unit = error("background activation")
        override suspend fun loadImage(url: String): ByteArray = error("unexpected image")
    }

    @Test fun bothRemindersUsePageSizeAndExpireAtCampusMidnight() = runTest {
        val calls = mutableListOf<CouponFilter>()
        val result = assertNotNull(CouponHome.load(source {
            calls += it
            if (it == CouponFilter.AVAILABLE) page("", "")
            else page("2026-12-28", "invalid", "2027-01-01 23:59")
        }, { true }) { today })
        assertEquals(listOf(CouponFilter.AVAILABLE, CouponFilter.USABLE), calls)
        assertEquals(HomeStat("2 张待领", "另有 3 张可用 · 最近 3 天后到期", count = 5), result.stat)
        assertEquals("有 2 张加餐券没领", result.alert)
        assertEquals(listOf("coupon:pending", "coupon:expiring"), result.todos.map { it.id })
        assertEquals("2027-01-02T00:00", campusDateTimeOf(result.todos.last().expiresAt).toString())
    }

    @Test fun expiryAndEmptyStatesDoNotInventReminders() = runTest {
        suspend fun status(vararg end: String) = assertNotNull(CouponHome.load(source {
            if (it == CouponFilter.AVAILABLE) page() else page(*end)
        }, { true }) { today })
        assertEquals("有加餐券今天就到期了", status("2026-12-29").alert)
        assertTrue(status("2027-01-02").todos.isEmpty())
        assertNull(status("invalid", "2026-12-28").alert)
        assertEquals(HomeStat("暂无", "没有可领或可用的券", count = 0), status().stat)
    }

    @Test fun failedOrStaleReadsAndCancellationDoNotCommit() = runTest {
        var calls = 0
        var current = true
        assertNull(CouponHome.load(source { calls++; current = false; page("") }, { current }))
        assertEquals(1, calls)
        assertNull(CouponHome.load(source { error("fixture") }, { true }))
        assertFailsWith<CancellationException> {
            CouponHome.load(source { throw CancellationException() }, { true })
        }
    }

    @Test fun onlyValidatedSitesCanRefreshEarlyAndPageWritesWin() = runTest {
        val store = keyValueStore("test_coupon_round")
        store.clear()
        val account = "coupon-fixture"
        val cache = KeyValueScheduleCacheStore(store)
        val pageSummary = MobileHomeSummaries.coupons(cache)
        var tick = 1000L
        var validated = false
        var calls = 0
        val feed = CouponHomeFeed(account, cache, source {
            if (++calls == 4) pageSummary.publish("页面更新", null, 8)
            page("")
        }, { true }, { it() })
        val round = PublicHomeRound(listOf(feed.entry()), { true }, { true }, { tick }) {
            assertEquals(LoginType.COUPON, it)
            validated
        }
        try {
            round.refresh(false)
            assertEquals(2, pageSummary.entry()?.badge)
            assertTrue(round.stats.isEmpty())
            tick += 30_000
            round.refresh(true)
            assertEquals(2, calls)
            validated = true
            round.refresh(false, AppRoute.Coupon)
            assertEquals(4, calls)
            assertEquals(8, pageSummary.entry()?.badge)
            assertEquals("页面更新", MobileHomeSummaries.collect(cache)[AppRoute.Coupon.id]?.value)
        } finally {
            store.clear()
            InboxStore.clearAccount(account)
        }
    }
}
