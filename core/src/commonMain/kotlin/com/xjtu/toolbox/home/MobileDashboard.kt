package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.widget.BalanceCard
import com.xjtu.toolbox.widget.BalanceCardStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.formatFixed
import kotlin.time.Clock
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.time.Instant

data class MobileDashboard(
    val schedule: MobileHomeSchedule = MobileHomeSchedule(),
    val stats: Map<String, HomeStat> = emptyMap(),
    val mealHint: String? = null,
    val previewLoaded: Boolean = false,
)

// An optional source may complete without a value (for example an unavailable shelf).
// Do not hold the first home update forever or convert cancellation into a result.
private fun <T> localRows(io: CoroutineDispatcher, read: () -> Flow<List<T>>): Flow<List<T>> =
    flow { emitAll(read()) }.flowOn(io).onEmpty { emit(emptyList()) }.catch { failure ->
        if (failure is CancellationException || failure !is Exception) throw failure
        emit(emptyList())
    }

private data class CachedTerm(
    val schedule: ScheduleCache.TermSchedule?,
    val holidays: Map<LocalDate, String>,
)

private suspend fun <T> localOr(fallback: T, read: suspend () -> T): T = try {
    read()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    fallback
}

/** 首屏只读现有缓存。个人摘要只在会话内保留，不能把流水或成绩复制到另一份文件。 */
internal class HomePreview private constructor(
    private val stats: Map<String, HomeStat>,
    private val date: LocalDate?,
    private val version: Long,
    private val balance: Float?,
    private val savedAt: Long,
) {
    private class Pushed(val revision: Long, val summaries: Map<String, CachedHomeStat>)
    private var pushed by mutableStateOf<Pushed?>(null)

    /** 只读功能页已经发布的会话摘要。公开源和校园卡仍由各自的缓存与时限负责。 */
    internal suspend fun readPushed(
        cache: ScheduleCacheStore, type: AccountType, revision: Long, current: () -> Boolean,
        clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    ) {
        if (this === Empty || !current()) return
        val summaries = withContext(Dispatchers.Default) {
            val available = AppServices.visibleFor(type).mapTo(hashSetOf()) { it.route.id }
            val result = mutableMapOf<String, CachedHomeStat>()
            for (spec in HomeFeedSpec.entries) {
                if (spec.loginType == null || spec == HomeFeedSpec.CAMPUS_CARD || spec.route.id !in available) continue
                currentCoroutineContext().ensureActive()
                if (!current()) break
                val local = HomePreviewCache(cache, clock)
                val stat = localOr(null) { MobileHomeSummaries.read(local, spec.route.id) } ?: continue
                result[spec.route.id] = CachedHomeStat(stat, local.validThrough)
            }
            result
        }
        if (current()) pushed = Pushed(revision, summaries)
    }

    class Display(
        val initialStats: () -> Map<String, HomeStat>,
        val publicStats: Map<String, HomeStat>,
        val card: MobileHomeCardCache,
    )

    fun display(
        public: Map<String, HomeStat>, snapshot: CampusCardSnapshot?, today: LocalDate,
        revision: Long, now: Long = Clock.System.now().toEpochMilliseconds(),
    ): Display {
        val initial = if (today == date && revision == version) stats else emptyMap()
        val amount = balance?.takeIf {
            snapshot == null && savedAt > 0 && now - savedAt in 0L..MobileHomeSummaries.PUSHED_TTL_MS && it.isFinite()
        }
        val card = amount?.let { MobileHomeCardCache(it, -1f, hasBalance = true) }
            ?: MobileHomeCardCache.fromSnapshot(snapshot, today)
        val visible = if (amount == null) public else public +
            (AppRoute.CampusCard.id to HomeStat("¥" + formatFixed(amount, 2), "上次余额"))
        return Display({
            val session = pushed?.takeIf { it.revision == revision }?.summaries.orEmpty()
                .filterValues { now <= it.validThrough }.mapValues { it.value.stat }
            buildMap {
                putAll(visible)
                putAll(session)
                MobileHomeSummaries.mergeScheduleStats(this, initial)
                if (snapshot != null) put(AppRoute.CampusCard.id, MobileHomeSummary.cardStat(snapshot))
            }
        }, visible, card)
    }

    companion object {
        val Empty = HomePreview(emptyMap(), null, 0L, null, 0L)

        suspend fun read(
            account: String, cache: ScheduleCacheStore, today: LocalDate, revision: Long, current: () -> Boolean,
            balance: (String) -> BalanceCard = { BalanceCardStore(it).current(today) },
        ): HomePreview {
            if (account.isBlank() || account == com.xjtu.toolbox.account.DEMO_ACCOUNT_ID || !current()) return Empty
            val amount = localOr(null) { balance(account) }
            if (!current()) return Empty
            // 公开卡片的有效期和清理信号由 HomeRefreshState 跟踪，不能复制到静态快照中.
            // Prefer the complete account-bound snapshot. The schedule-only calculation remains
            // the fallback for first run, old installations, and an empty snapshot.
            val snapshot = localOr(emptyMap()) { MobileHomeSummaries.readSnapshot(cache) }
            val schedule = localOr(emptyMap<String, HomeStat>()) {
                HomeScheduleStats.of(cache, ScheduleCache.readCurrentTerm(cache), today, rememberCourseNames = false)
            }
            currentCoroutineContext().ensureActive()
            return if (!current()) Empty else HomePreview(
                snapshot.takeIf { it.isNotEmpty() } ?: schedule,
                today, revision, amount?.balance, amount?.cacheTime ?: 0L,
            )
        }
    }
}

/** 课表和余额按账号预读一次。会话内摘要在现有缓存变更时更新，不另设轮询。 */
@Composable
internal fun rememberHomePreview(
    owner: Any, account: String?, cache: ScheduleCacheStore, revision: StateFlow<Long>, current: () -> Boolean,
    accountType: AccountType? = null,
): HomePreview = key(owner, account, accountType) {
    if (account.isNullOrBlank() || !current()) {
        HomePreview.Empty
    } else {
        produceState(HomePreview.Empty) {
            val loaded = withContext(Dispatchers.Default) {
                HomePreview.read(account, cache, com.xjtu.toolbox.util.todayOnCampus(), revision.value, current)
            }
            if (current()) value = loaded
            if (accountType != null && loaded !== HomePreview.Empty) {
                revision.collectLatest { version -> loaded.readPushed(cache, accountType, version, current) }
            }
        }.value
    }
}

/** 缓存快照和订阅随账号一起销毁。只观察可见页面，系统日历按日期和变更信号读取。 */
@Composable
fun rememberMobileDashboard(
    owner: Any?,
    accountId: String?,
    now: LocalDateTime,
    revision: Any?,
    calendarRevision: Any?,
    io: CoroutineDispatcher,
    cache: () -> ScheduleCacheStore?,
    custom: () -> CustomCourseStore,
    calendar: suspend (Instant, Instant) -> List<SystemCalendarEvent>,
    holidays: (ScheduleCacheStore) -> Map<LocalDate, String>,
    snapshot: () -> CampusCardSnapshot?,
    notices: () -> List<NoticeCard.Entry>,
    shelf: () -> Flow<List<Jiaocai1ShelfRecord>>,
    initialStats: () -> Map<String, HomeStat> = { emptyMap() },
    publicStats: Map<String, HomeStat> = emptyMap(),
    current: () -> Boolean,
): MobileDashboard = key(owner, accountId) {
    val visible = LocalPageVisible.current.value
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val games = remember(GameStore.version) { MobileHomeSummaries.recentGames() }
    val store = remember(owner, accountId) { cache() }
    if (store == null) {
        if (current()) MobileDashboard(stats = MobileHomeSummaries.publicDashboard(now, publicStats, games))
        else MobileDashboard()
    } else {
        val loadedTerm by produceState<CachedTerm?>(null, revision, now, visible) {
            if (visible && current()) {
                val loaded = withContext(io) {
                    // 两份本地缓存独立读取。即使课表尚未同步，首屏也能先列出假期。
                    CachedTerm(
                        localOr(null) { ScheduleCache.readCurrentTermSchedule(store) },
                        localOr(emptyMap()) { holidays(store) },
                    )
                }
                if (current()) value = loaded
            }
        }
        val term = loadedTerm?.schedule
        val days = loadedTerm?.holidays.orEmpty()
        val code = term?.code
        val own = key(code, visible) {
            produceState<List<CustomCourse>?>(if (accountId != null && code != null) null else emptyList()) {
                if (visible && accountId != null && code != null && current()) {
                    localRows(io) { custom().observeByTerm(accountId, code) }.collect { if (current()) value = it }
                }
            }.value
        }
        // 通知小组件已有按订阅筛选的标题和链接。和课表、书架并行读取，首屏和完整首页共享这次读取。
        val noticeRows by produceState<List<NoticeCard.Entry>?>(null, visible, revision, now, publicStats) {
            if (visible && current()) {
                val rows = withContext(io) { localOr(emptyList<NoticeCard.Entry>()) { notices() } }
                if (current()) value = rows
            }
        }
        val shelfRows by produceState<List<Jiaocai1ShelfRecord>?>(null, visible) {
            if (visible && current()) {
                localRows(io, shelf).collect { if (current()) value = it }
            }
        }
        val events = key(visible, lifecycle, now.date, calendarRevision, term?.start) {
            produceState(emptyList<SystemCalendarEvent>()) {
                if (visible && accountId != null && term?.start != null) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        try {
                            val (from, to) = HomeHero.calendarWindow(now.date)
                            if (current()) {
                                val rows = withContext(io) { localOr(emptyList()) { calendar(from, to) } }
                                if (current()) value = rows
                            }
                            awaitCancellation()
                        } finally {
                            value = emptyList()
                        }
                    }
                }
            }.value
        }
        val books = shelfRows
        val entries = noticeRows
        val result by produceState<MobileDashboard?>(null, visible, revision, now, loadedTerm, own, books, events, publicStats, games, entries) {
            if (!visible || !current() || loadedTerm == null || own == null || books == null || entries == null) return@produceState
            val schedule = term
            val fresh = withContext(io) {
                val card = localOr(null) { snapshot() }
                val agenda = schedule?.let {
                    localOr(null) { TermAgenda.fromCache(store, it.code, own.map(CustomCourse::toCourseItem), days) }
                }
                MobileDashboard(
                    schedule = HomeHero.mobileFocus(schedule, own, events, days.keys, now),
                    stats = MobileHomeSummaries.dashboard(
                        store, schedule?.code, card, entries, books,
                        agenda, days, now, publicStats, games,
                    ),
                    mealHint = localOr(null) { mobileMealHint(card, now) },
                    previewLoaded = true,
                )
            }
            if (current()) value = fresh
        }
        // 预读和公开卡片可能晚于第一次组合，早于书架或自建课订阅。完整数据到达后不再使用首屏摘要。
        if (!current()) MobileDashboard() else result ?: MobileDashboard(
            stats = MobileHomeSummaries.firstFrame(initialStats(), games, books, entries, now, days),
            previewLoaded = false,
        )
    }
}
