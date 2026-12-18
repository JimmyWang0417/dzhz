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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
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
        HomeFeed(AppRoute.Notification, HomeRefreshPolicy.NOTICES_MS) { notices(cards) },
        HomeFeed(AppRoute.EmptyRoom, PublicHomeCards.ROOM_MS) { cards.emptyRoom(rooms) },
        HomeFeed(AppRoute.CampusBus, PublicHomeCards.BUS_MS) { cards.bus(bus) },
        HomeFeed(AppRoute.YellowPage, PublicHomeCards.YELLOW_PAGE_MS) { cards.yellowPage(yellowPage) },
        HomeFeed(AppRoute.SchoolCalendar, PublicHomeCards.CALENDAR_MS) { cards.calendar(calendar) },
    )
}

interface MobileHomeFeed {
    val route: AppRoute
    val ttlMs: Long
    val loginType: LoginType?
    val ttlNow: () -> Long

    fun appliesTo(type: AccountType): Boolean =
        loginType != LoginType.ICLASSFACE || type == AccountType.UNDERGRADUATE

    fun interval(force: Boolean, focus: AppRoute?, validated: (LoginType) -> Boolean): Long {
        val site = loginType
        val early = (force || route.id == focus?.id) && (site == null || validated(site))
        return HomeRefreshPolicy.interval(ttlNow(), early)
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
    val read: suspend () -> HomeStat?,
) : MobileHomeFeed {
    override val ttlNow = { ttlMs }
}

internal class PublicHomeRound(
    private val feeds: List<HomeFeed>,
    private val current: () -> Boolean,
    private val online: () -> Boolean?,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val validated: (LoginType) -> Boolean = { false },
) {
    private val lock = Mutex()
    private val stamps = mutableMapOf<String, Long>()
    var stats by mutableStateOf<Map<String, HomeStat>>(emptyMap())
        private set

    suspend fun refresh(force: Boolean, from: AppRoute? = null) {
        if (from != null && feeds.none { it.route.id == from.id }) return
        if (force) lock.lock() else if (!lock.tryLock()) return
        try {
            if (!current()) return
            val now = clock()
            val connected by lazy { online() != false }
            for (feed in MobileHomeFeed.ordered(feeds)) {
                val key = feed.route.id
                val interval = feed.interval(force, from, validated)
                if (!HomeRefreshPolicy.due(now, stamps[key], interval)) continue
                currentCoroutineContext().ensureActive()
                if (!current() || !connected) return
                val stat = try {
                    feed.read()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (!current() || online() == false) return
                    stamps[key] = HomeRefreshPolicy.retryStamp(clock(), feed.ttlMs, failed = true)
                    continue
                }
                currentCoroutineContext().ensureActive()
                if (!current()) return
                if (stat == null) {
                    stats = stats - key
                    stamps[key] = HomeRefreshPolicy.retryStamp(clock(), feed.ttlMs, failed = false)
                } else {
                    // 登录源由功能页与首页共用同一条摘要，不能让旧的刷新结果覆盖页面回写。
                    if (feed.loginType == null) stats = stats + (key to stat)
                    stamps[key] = clock()
                }
            }
        } finally {
            lock.unlock()
        }
    }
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
): Map<String, HomeStat> {
    if (!enabled) return emptyMap()
    val current by rememberUpdatedState(isCurrent)
    val online by rememberUpdatedState(isOnline)
    val ready by rememberUpdatedState(validated)
    val round = remember(feeds, accountFeeds, accountType) {
        val entries = feeds.entries(PublicHomeCards()) + accountFeeds?.entries(accountType).orEmpty()
        PublicHomeRound(entries, { current() }, { online() }, validated = { ready(it) })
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
        LaunchedEffect(round) { round.refresh(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            scope.launch { round.refresh(false) }
            if (discussions != null) scope.launch { discussions.refresh(false) }
        }
        RefreshHomeOnReturn(currentRoute) { requests.request(force = false, from = it) }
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
