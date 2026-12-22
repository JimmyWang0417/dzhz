package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.iclassface.CheckinRecord
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.coupon.*
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.judge.*
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.beijingEpochMs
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

    @Test fun cachedCouponOnlyShowsThePreviousQueryAndStopsAtExpiryOrSixHours() = runTest {
        val at = beijingEpochMs("2026-12-29 23:59:00")
        val result = assertNotNull(CouponHome.load(source {
            if (it == CouponFilter.AVAILABLE) page("") else page("2026-12-29")
        }, { true }) { today })
        val category = InboxCategories.COUPON
        val rows = result.todos.map { it.copy(time = at, title = "不可复制", body = "私人内容") }
        val data = InboxData(todos = mapOf(category to rows))
        val pending = assertNotNull(CouponHome.cached(data, at))
        assertEquals(HomeStat("上次有待领券", "12月29日 23:59"), pending.stat)
        assertEquals(at + CouponHome.TTL_MS - 1, pending.validThrough)
        assertNull(CouponHome.cached(data, at - 1))
        assertNull(CouponHome.cached(data, at + CouponHome.TTL_MS))
        assertNull(CouponHome.cached(data.copy(off = setOf(category)), at))
        val expiryOnly = data.copy(ignored = setOf("coupon:pending"))
        val expiring = assertNotNull(CouponHome.cached(expiryOnly, at))
        assertEquals(HomeStat("上次有临期券", "12月29日到期 · 查询于12月29日 23:59"), expiring.stat)
        assertEquals(at + 60_000 - 1, expiring.validThrough)
        assertNull(CouponHome.cached(expiryOnly, at + 60_000))
        assertNull(CouponHome.cached(InboxData(), at))
    }

    @Test fun offlineCouponHintUsesOnlyTheCurrentAccountAndDoesNotSuppressLiveOrPageData() = runTest {
        val account = "coupon-home-offline"
        val other = "coupon-home-other"
        val store = keyValueStore("coupon-home-offline-test")
        val cache = KeyValueScheduleCacheStore(store)
        val route = AppRoute.Coupon
        fun clear() {
            store.clear()
            for (owner in listOf(account, other)) {
                HomeRefreshState.clearAccount(owner)
                InboxStore.clearAccount(owner)
            }
        }
        clear()
        try {
            val sample = assertNotNull(CouponHome.load(source {
                if (it == CouponFilter.AVAILABLE) page("") else page()
            }, { true }) { today })
            sample.publishTodos(account)
            var now = sample.todos.single().time
            val before = InboxStore.load(account)
            val version = cache.revision.value
            var online = false
            var queries = 0
            var failing = true
            val feed = HomeFeed(HomeFeedSpec.COUPON) {
                queries++
                CouponHome.load(source {
                    if (failing) error("temporary")
                    page()
                }, { true }) { today }?.stat
            }
            fun newState(owner: String) = HomeRefreshState(owner, clock = { now }, learningCache = cache)
            val wrong = newState(other)
            wrong.restorePublic(listOf(feed))
            assertNull(wrong.stats[route.id])
            val state = newState(account)
            val round = PublicHomeRound(listOf(feed), { true }, { online }, { now }, state)
            round.refresh(false)
            assertEquals("上次有待领券", round.stats[route.id]?.value)
            assertNull(state.last(route.id))
            assertEquals(0L, HomeRefreshState.visitCache(account, false))
            assertEquals(version, cache.revision.value)
            assertEquals(before, InboxStore.load(account))
            assertEquals(0, queries)
            online = true
            round.refresh(false)
            assertEquals(1, queries)
            assertEquals("上次有待领券", round.stats[route.id]?.value)
            assertNotNull(state.last(route.id))
            val page = HomeStat("暂无", count = 0)
            MobileHomeSummaries.publish(cache, route, page)
            val visible = MobileHomeSummaries.dashboard(cache, null, null, emptyList(), emptyList(),
                null, emptyMap(), campusDateTimeOf(now), round.stats, games = null)
            assertEquals(page, visible[route.id])
            failing = false
            now += HomeRefreshPolicy.FAILURE_RETRY_MS - 1
            round.refresh(false)
            assertEquals(1, queries)
            now++
            round.refresh(false)
            assertEquals(2, queries)
            online = false
            round.refresh(false, route)
            assertNull(round.stats[route.id])
        } finally {
            clear()
        }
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

    @Test fun degreeAndFitnessUseEmptyBackoffAndKeepNewerPageResults() = runTest {
        val store = keyValueStore("test_home_degree_fitness")
        val cache = KeyValueScheduleCacheStore(store)
        store.clear()
        try {
            for (route in listOf(AppRoute.DegreeProgress, AppRoute.Fitness)) {
                var calls = 0
                var tick = 100_000_000L
                val load: suspend () -> HomeStat? = {
                    when (++calls) {
                        1 -> error("ordinary failure")
                        2 -> null
                        else -> {
                            MobileHomeSummaries.push(cache, route, "详情更新")
                            error("late failure")
                        }
                    }
                }
                val feeds = AccountHomeFeeds("academic-fixture", cache, source { error("unexpected coupon") },
                    { true }, { it() }, degree = load, fitness = load)
                val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == route }
                val round = PublicHomeRound(listOf(feed), { true }, { true }, { tick })
                for (expected in 1..2) {
                    MobileHomeSummaries.push(cache, route, "旧摘要")
                    round.refresh(false)
                    assertNull(MobileHomeSummaries.read(cache, route.id))
                    tick += HomeRefreshPolicy.EMPTY_RETRY_MS - 1
                    round.refresh(false)
                    assertEquals(expected, calls)
                    tick++
                }
                round.refresh(false)
                assertEquals("详情更新", MobileHomeSummaries.read(cache, route.id)?.value)
            }
        } finally { store.clear() }
    }

    @Test fun degreeAndFitnessNeverEraseSummariesOnLoginFailureOrCancellation() = runTest {
        class Expired : Exception(), com.xjtu.toolbox.error.SessionExpiredFailure
        class Switched : Exception(), com.xjtu.toolbox.error.AccountSwitchedFailure
        class Deferred : Exception(), com.xjtu.toolbox.error.SiteAuthenticationDeferred
        val store = keyValueStore("test_home_auth_guard")
        val cache = KeyValueScheduleCacheStore(store)
        store.clear()
        try {
            for (failure in listOf(Expired(), Switched(), Deferred(), CancellationException())) {
                val feeds = AccountHomeFeeds("auth-fixture", cache, source { error("unexpected coupon") },
                    { true }, { it() }, degree = { throw failure }, fitness = { throw failure })
                for (route in listOf(AppRoute.DegreeProgress, AppRoute.Fitness)) {
                    val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == route }
                    MobileHomeSummaries.push(cache, route, "已缓存")
                    val caught = assertFails { feed.read() }
                    assertEquals(failure::class, caught::class)
                    assertEquals("已缓存", MobileHomeSummaries.read(cache, route.id)?.value)
                }
            }
        } finally { store.clear() }
    }

    @Test fun scoreFailuresKeepSummariesUntilConfirmedEmptyAndUseTheFailureInterval() = runTest {
        val store = keyValueStore("test_score_round")
        val cache = KeyValueScheduleCacheStore(store)
        val route = AppRoute.JwappScore
        var calls = 0
        var failures = 0
        var tick = 100_000_000L
        var termReads = 0
        val feeds = AccountHomeFeeds("score-fixture", cache, source { error("unexpected coupon request") },
            { true }, { it() }, scores = {
                loadScoreHome(
                    grades = {
                        when (++calls) {
                            1 -> error("ordinary fetch failure")
                            3 -> MobileHomeSummaries.push(cache, route, "页面更新")
                        }
                        emptyList()
                    },
                    currentTerm = { termReads++; "unexpected" },
                    cachedTerm = { error("empty grades must not read term cache") },
                    onGradeFailure = { failures++ },
                )
            })
        val feed = feeds.entries(AccountType.UNDERGRADUATE).single { it.route == route }
        val round = PublicHomeRound(listOf(feed), { true }, { true }, { tick })
        store.clear()
        try {
            MobileHomeSummaries.push(cache, route, "旧摘要")
            round.refresh(false)
            assertEquals("旧摘要", MobileHomeSummaries.read(cache, route.id)?.value)
            tick += HomeRefreshPolicy.FAILURE_RETRY_MS - 1
            round.refresh(false)
            assertEquals(1, calls)
            tick++
            round.refresh(false)
            assertNull(MobileHomeSummaries.read(cache, route.id))
            tick += HomeRefreshPolicy.EMPTY_RETRY_MS - 1
            round.refresh(false)
            assertEquals(2, calls)
            tick++
            round.refresh(false)
            assertEquals(3, calls)
            assertEquals(1, failures)
            assertEquals(0, termReads)
            assertEquals("页面更新", MobileHomeSummaries.read(cache, route.id)?.value)
        } finally { store.clear() }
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
