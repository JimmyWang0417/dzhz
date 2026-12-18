package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.schedule.*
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
)

// An optional source may complete without a value (for example an unavailable shelf).
// Do not hold the first home update forever or convert cancellation into a result.
private fun <T> localRows(io: CoroutineDispatcher, read: () -> Flow<List<T>>): Flow<List<T>> =
    flow { emitAll(read()) }.flowOn(io).onEmpty { emit(emptyList()) }.catch { failure ->
        if (failure is CancellationException || failure !is Exception) throw failure
        emit(emptyList())
    }

private data class CachedTerm(val schedule: ScheduleCache.TermSchedule?)

private suspend fun <T> localOr(fallback: T, read: suspend () -> T): T = try {
    read()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    fallback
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
        MobileDashboard(stats = buildMap {
            games?.let { put(AppRoute.Games.id, it) }
            putAll(publicStats)
        })
    } else {
        val first = remember { MobileDashboard(stats = initialStats()) }
        val loadedTerm by produceState<CachedTerm?>(null, revision, now, visible) {
            if (visible && current()) {
                val loaded = withContext(io) { localOr(null) { ScheduleCache.readCurrentTermSchedule(store) } }
                if (current()) value = CachedTerm(loaded)
            }
        }
        val term = loadedTerm?.schedule
        val code = term?.code
        val own = key(code, visible) {
            produceState<List<CustomCourse>?>(if (accountId != null && code != null) null else emptyList()) {
                if (visible && accountId != null && code != null && current()) {
                    localRows(io) { custom().observeByTerm(accountId, code) }.collect { if (current()) value = it }
                }
            }.value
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
        val result by produceState(first, visible, revision, now, loadedTerm, own, books, events, publicStats, games) {
            if (!visible || !current() || loadedTerm == null || own == null || books == null) return@produceState
            val schedule = term
            val fresh = withContext(io) {
                val days = localOr(emptyMap()) { holidays(store) }
                val card = localOr(null) { snapshot() }
                val agenda = schedule?.let {
                    localOr(null) { TermAgenda.fromCache(store, it.code, own.map(CustomCourse::toCourseItem), days) }
                }
                MobileDashboard(
                    schedule = HomeHero.mobileFocus(schedule, own, events, days.keys, now),
                    stats = MobileHomeSummaries.dashboard(
                        store, schedule?.code, card, localOr(emptyList()) { notices() }, books,
                        agenda, days, now, publicStats, games,
                    ),
                    mealHint = localOr(null) { mobileMealHint(card, now) },
                )
            }
            if (current()) value = fresh
        }
        if (current()) result else MobileDashboard()
    }
}
