package com.xjtu.toolbox.home

import com.xjtu.toolbox.lms.unavailableLmsHome
import com.xjtu.toolbox.lms.withLmsDue
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Clock
import kotlin.time.Instant

/** 首页有卡片可取的功能，按一轮里取数的先后排：常看的在前，不常看或常连不上的靠后。 */
object HomeStatRoutes {
    /** 不用登录就能取的。 */
    val PUBLIC: List<AppRoute> = listOf(
        AppRoute.Notification, AppRoute.EmptyRoom, AppRoute.CampusBus, AppRoute.YellowPage,
        AppRoute.SchoolCalendar, AppRoute.TermReport, AppRoute.Community,
    )

    /** 要登录学校的。 */
    val SCHOOL: List<AppRoute> = listOf(
        AppRoute.CampusCard, AppRoute.Attendance, AppRoute.Fitness, AppRoute.JwappScore, AppRoute.Library, AppRoute.Lms(),
        AppRoute.Judge, AppRoute.Iclassface, AppRoute.Coupon, AppRoute.DegreeProgress,
    )

    private val order = (PUBLIC + SCHOOL).withIndex().associate { (index, route) -> route.id to index }

    /** 首页有没有一张卡是从 [route] 这一页取数的。 */
    fun has(route: AppRoute): Boolean = route.id in order

    internal fun orderOf(route: AppRoute): Int = order[route.id] ?: Int.MAX_VALUE

    /** 摘要直接显示在卡片上的。校园卡读余额和流水、黄页读整份目录，都不看摘要。 */
    internal val SUMMARIES: List<String> =
        (PUBLIC + SCHOOL).filter { it != AppRoute.CampusCard && it != AppRoute.YellowPage }.map { it.id }
}

/** 一个来源上次取数的情况。[succeededAt] 没成功过是 0；[rest] 是那之后又有一次没取到内容。 */
internal class HomeFetchLog(val succeededAt: Long, val rest: HomeRest?)

/**
 * 首页各格的摘要和取数记录，按账号一份，存在该账号的 [cache] 里。
 * 首页只读这里，一个请求都不发；谁拿到了数据谁写。
 */
class HomeStatStore(
    private val cache: ScheduleCacheStore,
    internal val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /**
     * 写下 [route] 的摘要；null 或没有大字表示没有可显示的，清掉旧的，免得首页一直挂着不成立的话。
     * 返回盘上是不是真的换成了这一份。
     */
    fun push(route: AppRoute, stat: HomeStat?): Boolean = runCatching {
        val key = SUMMARY + route.id
        val saved = if (stat == null || stat.value.isBlank()) drop(key) else write(key, AppJson.encodeToString(stat))
        // 旧摘要可能还在盘上，换掉或清掉之后才撤失败提示
        saved && (route.id != LMS || drop(LMS_UNAVAILABLE))
    }.getOrDefault(false)

    /** [route] 的摘要，没有或太旧是 null。思源同步失败时附上说明。 */
    fun pushed(route: AppRoute): HomeStat? = read(route.id)

    internal fun read(routeId: String, failureNotices: Boolean = true): HomeStat? {
        val key = SUMMARY + routeId
        val stat = cache.readAs<HomeStat>(key, if (routeId in SHORT_LIVED) SHORT_TTL_MS else TTL_MS)
        if (routeId != LMS) return stat
        if (failureNotices && cache.readJson(LMS_UNAVAILABLE, TTL_MS) != null) {
            return unavailableLmsHome(stat, cache.ageMsOfJson(key)?.let { Instant.fromEpochMilliseconds(now() - it) })
        }
        return stat?.withLmsDue()
    }

    // ── 取数记录 ──

    internal fun log(route: AppRoute): HomeFetchLog {
        val rest = cache.readJson(REST + route.id, Long.MAX_VALUE)?.split('|')?.mapNotNull { it.toLongOrNull() }
        return HomeFetchLog(
            succeededAt = cache.readJson(stampKey(route), Long.MAX_VALUE)?.toLongOrNull() ?: 0L,
            rest = rest?.takeIf { it.size == 2 }?.let { HomeRest(it[0], it[1]) },
        )
    }

    fun markFetched(route: AppRoute) = stamp(route, now())

    /** 让这个来源下一轮就取。 */
    fun invalidate(route: AppRoute) = stamp(route, 0L)

    internal fun markFailed(route: AppRoute) = rest(route, HomeRefreshPolicy.FAILURE_RETRY_MS)

    internal fun markEmpty(route: AppRoute) = rest(route, HomeRefreshPolicy.EMPTY_RETRY_MS)

    private fun stamp(route: AppRoute, at: Long) {
        runCatching {
            cache.writeJson(stampKey(route), at.toString())
            drop(REST + route.id)
        }
    }

    private fun rest(route: AppRoute, forMs: Long) {
        runCatching { cache.writeJson(REST + route.id, "${now()}|$forMs") }
    }

    // ── 等短信验证 ──

    /** 账号在等短信验证，这一项后台没能更新。不是故障：旧摘要留着，卡片上说明要用户点开验证。 */
    internal fun markVerificationPending(route: AppRoute) {
        runCatching { cache.writeJson(VERIFY + route.id, "1") }
    }

    fun isVerificationPending(route: AppRoute): Boolean = cache.readJson(VERIFY + route.id, TTL_MS) != null

    internal fun clearVerificationPending(route: AppRoute) {
        runCatching { cache.dropJson(VERIFY + route.id) }
    }

    /** 思源没同步成。单独记，不覆盖旧摘要，也不刷新它的写入时间。断网的不歇，网络回来第一轮就取。 */
    internal fun markLmsUnavailable(online: Boolean) {
        if (!online) invalidate(AppRoute.Lms())
        runCatching { cache.writeJson(LMS_UNAVAILABLE, "1") }
    }

    // ── 整页快照 ──

    /** 存下这次显示的整页内容，冷启动首帧直接画。 */
    fun saveSnapshot(stats: Map<String, HomeStat>) = cache.writeAs(SNAPSHOT, stats)

    // 缓存接口不报告写没写成，读回来核对
    private fun write(key: String, json: String): Boolean {
        cache.writeJson(key, json)
        return cache.readJsonStale(key) == json
    }

    private fun drop(key: String): Boolean {
        // 有的端整份缓存是一个文件，本来就没有的键不去删，免得白写一次盘
        if (cache.ageMsOfJson(key) == null) return true
        cache.dropJson(key)
        return cache.ageMsOfJson(key) == null
    }

    companion object {
        /** 摘要留 7 天，再旧宁可不显示。 */
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val SNAPSHOT = "home_stats_snapshot"
        private const val SHORT_TTL_MS = 20 * 60 * 1000L
        private const val SUMMARY = "home_stat_"
        private const val STAMP = "home_stat_at4_"
        private const val REST = "home_stat_rest_"
        private const val VERIFY = "home_verify_"
        private const val LMS_UNAVAILABLE = "home_lms_unavailable"
        private val LMS = AppRoute.Lms().id

        /** 说的是此刻的，过一会儿就不成立。比取数间隔长一倍，正在重取时不会先空一下。 */
        private val SHORT_LIVED = setOf(AppRoute.EmptyRoom.id, AppRoute.CampusBus.id)

        fun decodeSnapshot(json: String?): Map<String, HomeStat> =
            json?.let { runCatching { AppJson.decodeFromString<Map<String, HomeStat>>(it) }.getOrNull() }.orEmpty()

        // 旧版可能把活动请求失败误记成思源取到了，那一份时间戳不再沿用
        private fun stampKey(route: AppRoute) = STAMP + route.id + if (route.id == LMS) "_complete_v1" else ""
    }
}
