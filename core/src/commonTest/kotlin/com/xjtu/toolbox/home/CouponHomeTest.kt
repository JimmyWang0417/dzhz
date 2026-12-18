package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.iclassface.CheckinRecord
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.coupon.*
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.judge.*
import com.xjtu.toolbox.inbox.InboxCategories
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
        val feed = AccountHomeFeeds(account, cache, source {
            if (++calls == 4) pageSummary.publish("页面更新", null, 8)
            page("")
        }, { true }, { it() })
        val round = PublicHomeRound(feed.entries(AccountType.UNDERGRADUATE), { true }, { true }, { tick }) {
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

    @Test fun checkinsRespectAudienceAndDropResultsAfterAccountChange() = runTest {
        val store = keyValueStore("test_checkin_summary")
        store.clear()
        val cache = KeyValueScheduleCacheStore(store)
        var current = true
        var calls = 0
        val checkins = object : IclassfaceSource {
            override suspend fun fetchRecords(date: LocalDate): List<CheckinRecord> {
                if (++calls == 2) current = false
                return listOf(
                    CheckinRecord("Fixture", "S1", "09:00", "Room $calls", "Card"),
                    CheckinRecord("Fixture", "S1", "08:00", "Room 0", "Card"),
                )
            }
        }
        val feeds = AccountHomeFeeds("fixture", cache, source { error("No coupon request") },
            { current }, { if (current) it() }, checkins)
        try {
            assertFalse(feeds.entries(AccountType.POSTGRADUATE).any { it.route == AppRoute.Iclassface })
            val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == AppRoute.Iclassface }
            assertEquals(600_000L, feed.ttlMs)
            assertEquals(HomeStat("09:00", "Room 1"), feed.read())
            assertNull(feed.read())
            assertEquals(HomeStat("09:00", "Room 1"), MobileHomeSummaries.read(cache, AppRoute.Iclassface.id))
            assertNull(feed.read())
            assertEquals(2, calls)
        } finally {
            store.clear()
        }
    }

    @Test fun lmsRoundUsesSharedIntervalAndCannotOverwriteNewerResults() = runTest {
        val store = keyValueStore("test_lms_round")
        store.clear()
        val cache = KeyValueScheduleCacheStore(store)
        val route = AppRoute.Lms()
        var current = true
        var load: suspend () -> HomeStat? = { HomeStat("资料") }
        val feeds = AccountHomeFeeds("lms-fixture", cache, source { error("unexpected coupon request") },
            { current }, { if (current) it() }, lms = { load() })
        try {
            for (type in listOf(AccountType.POSTGRADUATE, AccountType.UNDERGRADUATE)) {
                val feed = feeds.entries(type).single { it.route == route }
                assertEquals(LoginType.LMS, feed.loginType)
                assertEquals(HomeRefreshPolicy.LMS_MS, feed.interval(true, null) { false })
                assertEquals(30_000L, feed.interval(false, AppRoute.Lms()) { true })
                feed.read()
                assertEquals("资料", MobileHomeSummaries.read(cache, route.id)?.value)
            }
            val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == route }
            load = {
                MobileHomeSummaries.push(cache, route, "页面更新", null)
                HomeStat("旧结果")
            }
            feed.read()
            assertEquals("页面更新", MobileHomeSummaries.read(cache, route.id)?.value)
            load = { null }
            feed.read()
            assertNull(MobileHomeSummaries.read(cache, route.id))
            load = { current = false; HomeStat("上一账号") }
            assertNull(feed.read())
            assertNull(MobileHomeSummaries.read(cache, route.id))
        } finally {
            store.clear()
        }
    }

    @Test fun judgeRefreshAndPageShareTodoCountsAndIgnoreLateAccountResults() = runTest {
        val account = "judge-fixture"
        val store = keyValueStore("test_judge_summary")
        store.clear()
        val cache = KeyValueScheduleCacheStore(store)
        var current = true
        var beforeReturn: () -> Unit = {}
        val judge = object : JudgeSource<String> {
            override val confirmText = ""
            override fun card(q: String): JudgeCard = error("not a screen")
            override suspend fun judge(q: String): Unit = error("no writes during refresh")
            override suspend fun load(): Pair<List<String>, List<String>> {
                beforeReturn()
                return listOf("a", "b") to listOf("c")
            }
        }
        val feeds = AccountHomeFeeds(account, cache, source { error("not a coupon request") },
            { current }, { if (current) it() }, judge = judge)
        try {
            for (type in listOf(AccountType.POSTGRADUATE, AccountType.UNDERGRADUATE)) {
                val feed = feeds.entries(type).single { it.route == AppRoute.Judge }
                assertEquals(604_800_000L, feed.ttlMs)
                assertEquals(HomeStat("2/3 门待评", "共 3 门"), feed.read())
                assertEquals(1, InboxStore.load(account).todos[InboxCategories.JUDGE].orEmpty().size)
            }
            val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == AppRoute.Judge }
            beforeReturn = { JudgeStatus.publish(cache, 0, 3, account) }
            feed.read()
            assertEquals("已评完", MobileHomeSummaries.read(cache, AppRoute.Judge.id)?.value)
            assertTrue(InboxStore.load(account).todos[InboxCategories.JUDGE].isNullOrEmpty())
            JudgeStatus.publish(cache, 0, 0, account)
            beforeReturn = { current = false }
            assertNull(feed.read())
            assertNull(MobileHomeSummaries.read(cache, AppRoute.Judge.id))
            assertTrue(InboxStore.load(account).todos[InboxCategories.JUDGE].isNullOrEmpty())
        } finally {
            InboxStore.clearAccount(account)
            store.clear()
        }
    }

    @Test fun checkinsOnlyReportAnEmptyDayAfterAValidResponse() = runTest {
        var fail = false
        val checkins = object : IclassfaceSource {
            override suspend fun fetchRecords(date: LocalDate): List<CheckinRecord> {
                assertEquals(today, date)
                if (fail) throw CancellationException()
                return emptyList()
            }
        }
        assertEquals(HomeStat("今日未刷卡", "还没有签到记录"), CheckinHome.load(checkins, today))
        fail = true
        assertFailsWith<CancellationException> { CheckinHome.load(checkins, today) }
    }
}
