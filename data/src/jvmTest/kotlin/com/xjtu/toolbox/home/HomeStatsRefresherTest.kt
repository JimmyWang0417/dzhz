package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermAgenda
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

/** 首页后台刷新什么时候取、什么时候停手，三端共用。 */
class HomeStatsRefresherTest {
    private val account = "home_refresh_${Random.nextLong()}"
    private val minute = 60_000L
    private var now = 1_800_000_000_000L
    private val cache = MemoryCache { now }
    private val store = HomeStatStore(cache) { now }

    private var current = true
    private var online = true
    private val validated = mutableSetOf<LoginType>()
    private val opened = mutableListOf<LoginType>()
    private val fetched = mutableListOf<AppRoute>()
    private var afterRound = 0

    @BeforeTest
    fun start() {
        HomeStatsRefresher.firstRunInProcess = false
    }

    @AfterTest
    fun stop() {
        CasGate.recordSuccess(account)
    }

    private object Channel : SiteChannel {
        override val siteName = "site"
        override val loginEpoch = 1L
        override fun token(name: String): String? = null
        override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
        override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply = error("不该联网")
        override suspend fun image(url: String, referer: String?): ByteArray? = null
    }

    private fun source(
        route: AppRoute,
        login: LoginType? = null,
        changed: (suspend (suspend () -> SiteChannel) -> Boolean)? = null,
        fetch: suspend () -> HomeStat? = { HomeStat("新") },
    ) = HomeStatSource(route, 24 * 60 * minute, login, changed = changed) { fetched += route; fetch() }

    private fun refresh(vararg sources: HomeStatSource, force: Boolean = false, openSite: (LoginType) -> Unit = {}) =
        runBlocking { HomeStatsRefresher.refreshDue(host(sources.toList(), openSite), force) }

    private fun host(items: List<HomeStatSource>, openSite: (LoginType) -> Unit = {}, valid: () -> Boolean = { current }) =
        object : HomeStatsHost {
            override val accountId = account
            override val local = NothingLocal(account, cache)
            override val store = this@HomeStatsRefresherTest.store
            override val sources = items
            override val sites = object : HomeSites {
                override val canLogin = true
                override fun recentlyValidated(type: LoginType) = type in validated
                override fun loginEpoch(type: LoginType) = 1L
                override suspend fun open(type: LoginType): SiteChannel {
                    opened += type
                    openSite(type)
                    return Channel
                }
            }
            override fun isCurrent() = valid()
            override fun isOnline() = online
            override suspend fun onChanged() = Unit
            override suspend fun afterRound() {
                this@HomeStatsRefresherTest.afterRound++
            }
        }

    @Test
    fun `正在跑的一轮作废了，新的一轮等它收尾再跑，还有效就跳过`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCurrent = true
        val slow = source(AppRoute.EmptyRoom) { started.complete(Unit); release.await(); HomeStat("旧账号的") }
        val first = async { HomeStatsRefresher.refreshDue(host(listOf(slow), valid = { firstCurrent })) }
        started.await()
        val next = host(listOf(source(AppRoute.Community)))
        assertFalse(HomeStatsRefresher.refreshDue(next))
        firstCurrent = false
        val second = async(start = CoroutineStart.UNDISPATCHED) { HomeStatsRefresher.refreshDue(next) }
        release.complete(Unit)
        first.await()
        assertTrue(second.await())
        assertEquals("新", store.pushed(AppRoute.Community)?.value)
        assertNull(store.pushed(AppRoute.EmptyRoom))
    }

    @Test
    fun `取数途中换了账号，结果不写，后面的也不取`() {
        refresh(source(AppRoute.EmptyRoom) { current = false; HomeStat("上一个账号的") }, source(AppRoute.Community))
        assertEquals(listOf<AppRoute>(AppRoute.EmptyRoom), fetched)
        assertNull(store.pushed(AppRoute.EmptyRoom))
        assertEquals(0, afterRound)
    }

    @Test
    fun `撞上短信验证后这一轮不再登录，验证过了马上补取`() {
        val card = source(AppRoute.CampusCard, LoginType.CAMPUS_CARD)
        val score = source(AppRoute.JwappScore, LoginType.JWAPP)
        val library = source(AppRoute.Library, LoginType.LIBRARY)
        validated += LoginType.LIBRARY
        refresh(card, score, library) { type ->
            if (type == LoginType.CAMPUS_CARD) {
                CasGate.markVerificationRequired(account)
                throw MfaRequiredException("校园卡")
            }
        }
        // 会话还有效的照常取，它不会登录
        assertEquals(listOf(LoginType.CAMPUS_CARD, LoginType.LIBRARY), opened)
        assertEquals(0, afterRound)
        val shown = runBlocking { collectHomeStats(NothingLocal(account, cache), store) }
        assertTrue(AppRoute.JwappScore.id in shown, "没取成的卡片要说明需要短信验证")

        CasGate.recordSuccess(account)
        opened.clear()
        now += 1
        refresh(card, score)
        assertEquals(listOf(LoginType.CAMPUS_CARD, LoginType.JWAPP), opened)
        assertEquals(false, store.isVerificationPending(AppRoute.JwappScore))
    }

    @Test
    fun `失败半小时后重试，旧内容留着`() {
        store.push(AppRoute.Community, HomeStat("旧"))
        val broken = source(AppRoute.Community) { error("连不上") }
        refresh(broken)
        now += 30 * minute - 1
        refresh(broken)
        assertEquals(1, fetched.size)
        now += 1
        refresh(broken)
        assertEquals(2, fetched.size)
        assertEquals("旧", store.pushed(AppRoute.Community)?.value)
    }

    @Test
    fun `取到但没有内容，清掉旧的，一小时后再取`() {
        store.push(AppRoute.Judge, HomeStat("旧"))
        val empty = source(AppRoute.Judge, LoginType.QMS) { null }
        refresh(empty)
        assertNull(store.pushed(AppRoute.Judge))
        now += 60 * minute - 1
        refresh(empty)
        assertEquals(1, fetched.size)
        now += 1
        refresh(empty)
        assertEquals(2, fetched.size)
    }

    @Test
    fun `断网的失败不记，网络回来第一轮就取`() {
        online = false
        val broken = source(AppRoute.EmptyRoom) { error("没有网络") }
        refresh(broken, source(AppRoute.Community))
        assertEquals(listOf<AppRoute>(AppRoute.EmptyRoom), fetched, "没网就停下整轮")
        online = true
        now += 1
        refresh(source(AppRoute.EmptyRoom))
        assertEquals("新", store.pushed(AppRoute.EmptyRoom)?.value)
    }

    @Test
    fun `下拉不为没到期的卡片登录，会话有效的才提前取`() {
        val card = source(AppRoute.CampusCard, LoginType.CAMPUS_CARD)
        refresh(card)
        now += 5 * minute
        refresh(card, force = true)
        assertEquals(1, opened.size)
        validated += LoginType.CAMPUS_CARD
        refresh(card, force = true)
        assertEquals(2, opened.size)
    }

    @Test
    fun `刚打开应用时，没有内容的不等退避，有内容的照常`() {
        store.push(AppRoute.Judge, HomeStat("旧"))
        val judge = source(AppRoute.Judge, LoginType.QMS) { error("维护") }
        val score = source(AppRoute.JwappScore, LoginType.JWAPP) { error("维护") }
        refresh(judge, score)
        fetched.clear()
        now += minute
        HomeStatsRefresher.firstRunInProcess = true
        refresh(judge, score)
        assertEquals(listOf<AppRoute>(AppRoute.JwappScore), fetched)
    }

    @Test
    fun `没到期时先问有没有变化，有才重取，正在歇的不问`() {
        var changed = false
        var asked = 0
        val lms = source(AppRoute.Lms(), LoginType.LMS, changed = { open -> open(); asked++; changed })
        refresh(lms)
        now += 60 * minute
        refresh(lms)
        assertEquals(1 to 1, asked to fetched.size)
        changed = true
        refresh(lms)
        assertEquals(2 to 2, asked to fetched.size)

        refresh(source(AppRoute.Lms(), LoginType.LMS, changed = { changed }) { error("维护") })
        now += minute
        refresh(lms)
        assertEquals(2, asked)
    }

    @Test
    fun `站点在冷却期只跳过它，不记失败`() {
        class Cooling : Exception("冷却中"), SiteAuthenticationDeferred
        refresh(source(AppRoute.Judge, LoginType.QMS) { throw Cooling() }, source(AppRoute.Coupon, LoginType.COUPON))
        assertEquals(listOf<AppRoute>(AppRoute.Judge, AppRoute.Coupon), fetched)
        now += minute
        refresh(source(AppRoute.Judge, LoginType.QMS))
        assertEquals("新", store.pushed(AppRoute.Judge)?.value)
    }

    @Test
    fun `思源同步失败时标明，保存不下也算失败`() {
        val lms = AppRoute.Lms()
        store.push(lms, HomeStat("上次作业", "课程"))
        cache.broken = true
        refresh(source(lms, LoginType.LMS))
        cache.broken = false
        assertEquals("上次作业", store.pushed(lms)?.value)
        assertTrue(store.pushed(lms)?.detail != "课程", "没保存下就要标明")

        store.push(lms, HomeStat("上次作业", "课程"))
        validated += LoginType.LMS
        now += minute
        refresh(source(lms, LoginType.LMS) { error("学堂维护") }, force = true)
        val failed = store.pushed(lms)
        assertEquals("上次作业", failed?.value)
        assertTrue(failed?.detail != "课程", "要写明同步失败")
        assertEquals("课程", store.read(lms.id, failureNotices = false)?.detail)
    }
}

/** 本机什么都没有。 */
internal class NothingLocal(override val accountId: String?, override val cache: ScheduleCacheStore) : HomeLocalData {
    override fun card(): HomeCardMoney? = null
    override fun seat(): LibrarySeatFact? = null
    override fun seatTimer(): LibraryBookingTimer? = null
    override suspend fun agenda(): TermAgenda? = null
    override fun holidays(): Map<LocalDate, String> = emptyMap()
}

internal class MemoryCache(private val now: () -> Long) : ScheduleCacheStore {
    private val items = mutableMapOf<String, Pair<String, Long>>()

    /** 摘要写不进去也删不掉。 */
    var broken = false

    private fun locked(key: String) = broken && key.startsWith("home_stat_") && !key.startsWith("home_stat_at4_") && !key.startsWith("home_stat_rest_")

    override fun readJson(key: String, ttlMs: Long): String? = items[key]?.takeIf { now() - it.second <= ttlMs }?.first
    override fun writeJson(key: String, json: String) { if (!locked(key)) items[key] = json to now() }
    override fun readJsonStale(key: String): String? = items[key]?.first
    override fun dropJson(key: String) { if (!locked(key)) items.remove(key) }
    override fun ageMsOfJson(key: String): Long? = items[key]?.let { now() - it.second }
}
