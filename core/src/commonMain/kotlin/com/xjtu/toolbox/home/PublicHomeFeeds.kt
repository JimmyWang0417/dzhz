package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.community.GithubSession
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** 保留一份公开源供详情和首页使用。生命周期与当前账号绑定，切号时不迁移内存结果。 */
class PublicHomeFeeds(
    val bus: BusSource,
    val calendar: SchoolCalendarSource,
    val yellowPage: YellowPageSource,
    val rooms: EmptyRoomSource,
    val notices: suspend (PublicHomeCards) -> HomeStat?,
) {
    internal fun entries(cards: PublicHomeCards) = listOf(
        HomeFeed(HomeFeedSpec.NOTICES) { notices(cards) },
        HomeFeed(HomeFeedSpec.EMPTY_ROOM) { cards.emptyRoom(rooms) },
        HomeFeed(HomeFeedSpec.BUS) { cards.bus(bus) },
        HomeFeed(HomeFeedSpec.YELLOW_PAGE) { cards.yellowPage(yellowPage) },
        HomeFeed(HomeFeedSpec.CALENDAR) { cards.calendar(calendar) },
    )
}

interface MobileHomeFeed {
    val route: AppRoute
    val ttlMs: Long
    val loginType: LoginType?
    val ttlNow: (() -> Long)?

    /** 隐藏的搜索入口也可有摘要，但不为当前身份不可用的服务登录。 */
    fun appliesTo(type: AccountType): Boolean {
        val audience = AppServices.all.firstOrNull { it.route.id == route.id }?.audience
        return audience == null || audience == type
    }

    fun interval(force: Boolean, focus: AppRoute?, validated: (LoginType) -> Boolean): Long {
        val site = loginType
        val early = (force || route.id == focus?.id) && (site == null || validated(site))
        val ttl = try {
            ttlNow?.invoke() ?: ttlMs
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 缓存不可读时使用该源默认间隔，后续源仍能刷新。
            ttlMs
        }
        return HomeRefreshPolicy.interval(ttl, early)
    }

    companion object {
        /**
         * 一轮里的先后：整轮串行，排前面的先出结果。
         * 首页最常看的（成绩、课程、图书馆座位、校园卡）在前；不常看或经常连不上的
         * （刷卡记录）靠后；加餐券最后。不在表里的排最末。
         */
        private val runOrder: List<AppRoute> = listOf(
            AppRoute.CampusCard, AppRoute.Attendance, AppRoute.Fitness, AppRoute.JwappScore, AppRoute.Library, AppRoute.Lms(),
            AppRoute.Judge, AppRoute.Notification,
            AppRoute.Iclassface, AppRoute.Coupon, AppRoute.EmptyRoom,
        )

        fun hasCardFor(feeds: List<MobileHomeFeed>, route: AppRoute): Boolean =
            feeds.any { it.route.id == route.id }

        fun <T : MobileHomeFeed> ordered(feeds: List<T>): List<T> =
            feeds.sortedWith(compareBy<T> { it.loginType != null }.thenBy { feed ->
                runOrder.indexOf(feed.route).takeIf { it >= 0 } ?: Int.MAX_VALUE
            })
    }
}

internal class HomeFeed(
    override val route: AppRoute,
    override val ttlMs: Long,
    override val loginType: LoginType? = null,
    override val ttlNow: (() -> Long)? = null,
    val enabled: () -> Boolean = { true },
    val read: suspend () -> HomeStat?,
) : MobileHomeFeed {
    constructor(
        spec: HomeFeedSpec,
        account: String? = null,
        enabled: () -> Boolean = { true },
        read: suspend () -> HomeStat?,
    ) : this(spec.route, spec.ttlMs, spec.loginType, spec.dynamicInterval { account }, enabled, read)
}

internal class PublicHomeRound(
    private val feeds: List<HomeFeed>,
    private val current: () -> Boolean,
    private val online: () -> Boolean?,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val state: HomeRefreshState = HomeRefreshState(clock = clock),
    private val validated: (LoginType) -> Boolean = { false },
) {
    private val lock = state.lock
    val stats get() = state.stats
    suspend fun observeExpiry() = state.observeExpiry()
    suspend fun observeAcademicNotices() = state.observeAcademicNotices()

    fun hasCardFor(route: AppRoute): Boolean = MobileHomeFeed.hasCardFor(feeds, route)

    suspend fun refresh(force: Boolean, from: AppRoute? = null) {
        if (from != null && !hasCardFor(from)) return
        if (force || from != null) lock.lock() else if (!lock.tryLock()) return
        try {
            if (!current()) return
            state.restorePublic(feeds, from?.id)
            if (!current()) return
            val now = clock()
            val connected by lazy { online() != false }
            for (feed in MobileHomeFeed.ordered(feeds)) {
                val key = feed.route.id
                val interval = if (feed.ttlNow == null) feed.interval(force, from, validated)
                else withContext(Dispatchers.Default) { feed.interval(force, from, validated) }
                if (!HomeRefreshPolicy.due(now, state.last(key), interval)) continue
                currentCoroutineContext().ensureActive()
                if (!current()) return
                if (!feed.enabled()) continue
                if (!connected) return
                val stat = try {
                    feed.read()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when (homeRefreshFailure(e)) {
                        HomeRefreshFailure.STOP -> return
                        HomeRefreshFailure.SKIP -> continue
                        HomeRefreshFailure.RETRY -> Unit
                    }
                    currentCoroutineContext().ensureActive()
                    if (!current()) return
                    val stillOnline = online() != false
                    state.failed(feed, stillOnline, clock())
                    if (!stillOnline) return
                    continue
                }
                currentCoroutineContext().ensureActive()
                if (!current()) return
                if (!feed.enabled()) continue
                state.complete(feed, stat, clock())
            }
        } finally {
            lock.unlock()
        }
    }
}

/** 队列只保留最近一次返回，先过滤无卡片的页面，避免覆盖正在等待的详情刷新。 */
internal fun MobileHomeRefresh.requestReturn(from: AppRoute, round: PublicHomeRound, discussions: PublicHomeRound?) {
    if (round.hasCardFor(from) || discussions?.hasCardFor(from) == true) request(force = false, from = from)
}

@Composable
fun rememberPublicHomeStats(
    feeds: PublicHomeFeeds,
    requests: MobileHomeRefresh,
    enabled: Boolean,
    isCurrent: () -> Boolean,
    isOnline: () -> Boolean?,
    currentRoute: () -> AppRoute,
    accountFeeds: AccountHomeFeeds?,
    accountType: AccountType,
    validated: (LoginType) -> Boolean = { false },
    community: GithubSession? = null,
    termReport: (suspend () -> HomeStat?)? = null,
): Map<String, HomeStat> {
    if (!enabled) return emptyMap()
    val current by rememberUpdatedState(isCurrent)
    val online by rememberUpdatedState(isOnline)
    val ready by rememberUpdatedState(validated)
    val report by rememberUpdatedState(termReport)
    val round = remember(feeds, accountFeeds, accountType, termReport != null) {
        val reports = if (termReport == null) emptyList() else listOf(
            HomeFeed(HomeFeedSpec.TERM_REPORT) { report?.invoke() },
        )
        val entries = feeds.entries(PublicHomeCards()) + reports + accountFeeds?.entries(accountType).orEmpty()
        PublicHomeRound(entries, { current() }, { online() },
            state = accountFeeds?.refreshState ?: HomeRefreshState(), validated = { ready(it) })
    }
    // GitHub logout discards only its summary. It must not reset campus TTLs or restart login.
    val githubLogin = community?.login?.collectAsState()?.value
    val discussions = remember(community, githubLogin) {
        if (community == null || githubLogin == null) null
        else CommunityHome.round(community, githubLogin) { online() }
    }
    LaunchedEffect(discussions) { discussions?.refresh(false) }
    key(round) {
        val scope = rememberCoroutineScope()
        LaunchedEffect(round) { round.observeExpiry() }
        LaunchedEffect(round) { round.observeAcademicNotices() }
        LaunchedEffect(round) { round.refresh(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            scope.launch { round.refresh(false) }
            if (discussions != null) scope.launch { discussions.refresh(false) }
        }
        RefreshHomeOnReturn(currentRoute) { requests.requestReturn(it, round, discussions) }
        ConsumeHomeRefresh(requests, onError = { /* 公开源刷新失败时保留上次内容。 */ }) {
            round.refresh(it.force, it.from)
            discussions?.refresh(it.force, it.from)
        }
    }
    if (!current()) return emptyMap()
    return if (discussions != null && community?.login?.value == githubLogin) {
        round.stats + discussions.stats
    } else round.stats
}
