package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.judge.JudgeSource
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

object CheckinHome {
    const val TTL_MS = 10 * 60 * 1000L

    suspend fun load(source: IclassfaceSource, day: LocalDate = todayOnCampus()): HomeStat {
        val latest = source.fetchRecords(day).firstOrNull()
        return if (latest == null) HomeStat(CoreStrings.current.homeIclassNoneToday, CoreStrings.current.homeIclassNoRecord)
        else HomeStat(latest.time, latest.location)
    }
}

/** 查询途中若详情页已有更新，保留页面结果。身份校验和写入在同一临界区执行。 */
class AccountHomeFeeds(
    private val account: String,
    private val cache: ScheduleCacheStore,
    private val coupons: CouponSource,
    private val canQuery: () -> Boolean,
    private val publishIfCurrent: (() -> Unit) -> Unit,
    private val checkins: IclassfaceSource? = null,
    private val judge: JudgeSource<*>? = null,
    private val lms: (suspend () -> HomeStat?)? = null,
    private val attendance: (suspend () -> List<com.xjtu.toolbox.attendance.CourseAttendanceStat>)? = null,
    private val scores: (suspend () -> ScoreHomeReading)? = null,
    private val degree: (suspend () -> HomeStat?)? = null,
    private val library: (suspend () -> LibraryHomeReading)? = null,
    private val fitness: (suspend () -> HomeStat?)? = null,
    private val campusCard: (suspend () -> HomeStat?)? = null,
    cachedAttendance: (suspend (String, Long) -> CachedHomeStat?)? = null,
    cachedLibrary: ((Long, Long) -> CachedHomeStat?)? = null,
    cachedTermReport: (suspend (Long) -> CachedHomeStat?)? = null,
) {
    internal val refreshState = HomeRefreshState(
        account, publishIfCurrent, learningCache = cache, cachedAttendance = cachedAttendance,
        cachedLibrary = cachedLibrary, cachedTermReport = cachedTermReport,
    ) { MobileHomeSummaries.readStored(cache, it) != null }

    internal fun entries(type: AccountType) = listOfNotNull(
        campusCard?.let { load -> feed(HomeFeedSpec.CAMPUS_CARD) { Result(load()) } },
        attendance?.let { load ->
            feed(HomeFeedSpec.ATTENDANCE) {
                val stats = load()
                Result(attendanceHomeStat(stats)) { publishAttendanceChange(stats, account) }
            }
        },
        scores?.let { load ->
            feed(HomeFeedSpec.SCORES) {
                val reading = load()
                Result { reading.publish(account) }
            }
        },
        degree?.let { load -> feed(HomeFeedSpec.DEGREE) { Result(homeStatOrEmpty(load)) } },
        fitness?.let { load -> feed(HomeFeedSpec.FITNESS) { Result(homeStatOrEmpty(load)) } },
        library?.let { load ->
            feed(HomeFeedSpec.LIBRARY) {
                val previous = InboxStore.load(account).todos[InboxCategories.LIBRARY]
                val result = load()
                Result(result.stat) {
                    if (previous == InboxStore.load(account).todos[InboxCategories.LIBRARY]) {
                        OwnInbox.publishLibrary(result.booking, account)
                    }
                }
            }
        },
        judge?.let { source ->
            feed(HomeFeedSpec.JUDGE) {
                val counts = JudgeStatus.counts(source)
                Result(counts.summary) { JudgeStatus.publishTodo(counts.todo, account) }
            }
        },
        lms?.let { load ->
            feed(HomeFeedSpec.LMS) {
                Result(load())
            }
        },
        checkins?.let { source ->
            feed(HomeFeedSpec.CHECKINS) {
                Result(CheckinHome.load(source))
            }
        },
        feed(HomeFeedSpec.COUPON) {
            CouponHome.load(coupons, canQuery)?.let { result ->
                Result(result.stat) { result.publishTodos(account) }
            }
        },
    ).filter { it.appliesTo(type) }

    private class Result(val publish: () -> HomeStat?) {
        constructor(stat: HomeStat?, sideEffect: () -> Unit = {}) : this({
            sideEffect()
            stat
        })
    }

    private fun feed(
        spec: HomeFeedSpec,
        query: suspend () -> Result?,
    ) = HomeFeed(spec, account, enabled = canQuery) {
        val route = spec.route
        withContext(Dispatchers.Default) {
            if (!canQuery()) return@withContext null
            val before = MobileHomeSummaries.readStored(cache, route.id)
            val result = query() ?: return@withContext null
            currentCoroutineContext().ensureActive()
            if (!canQuery()) return@withContext null
            var summary: HomeStat? = null
            publishIfCurrent {
                if (before == MobileHomeSummaries.readStored(cache, route.id)) {
                    val stat = result.publish()
                    if (spec == HomeFeedSpec.LMS) {
                        check(MobileHomeSummaries.publishChecked(cache, route, stat)) { CoreStrings.current.accountHomeFeedsCouldNotSaveSiyuanSummary }
                    } else MobileHomeSummaries.publish(cache, route, stat)
                    summary = stat
                }
            }
            summary
        }
    }
}
