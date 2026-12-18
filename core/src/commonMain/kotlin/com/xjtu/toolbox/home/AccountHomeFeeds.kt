package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.judge.JudgeSource
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.nav.AppRoute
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
        return if (latest == null) HomeStat("今日未刷卡", "还没有签到记录")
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
) {
    internal fun entries(type: AccountType) = listOfNotNull(
        judge?.let { source ->
            feed(AppRoute.Judge, JudgeStatus.TTL_MS, LoginType.QMS) {
                val counts = JudgeStatus.counts(source)
                Result(counts.summary) { JudgeStatus.publishTodo(counts.todo, account) }
            }
        },
        lms?.let { load ->
            feed(AppRoute.Lms(), HomeRefreshPolicy.LMS_MS, LoginType.LMS) {
                Result(load())
            }
        },
        checkins?.let { source ->
            feed(AppRoute.Iclassface, CheckinHome.TTL_MS, LoginType.ICLASSFACE) {
                Result(CheckinHome.load(source))
            }
        },
        feed(AppRoute.Coupon, CouponHome.TTL_MS, LoginType.COUPON) {
            CouponHome.load(coupons, canQuery)?.let { result ->
                Result(result.stat) { result.publishTodos(account) }
            }
        },
    ).filter { it.appliesTo(type) }

    private class Result(val stat: HomeStat?, val publish: () -> Unit = {})

    private fun feed(route: AppRoute, ttl: Long, login: LoginType, query: suspend () -> Result?) =
        HomeFeed(route, ttl, login) {
            withContext(Dispatchers.Default) {
                if (!canQuery()) return@withContext null
                val before = MobileHomeSummaries.read(cache, route.id)
                val result = query() ?: return@withContext null
                currentCoroutineContext().ensureActive()
                if (!canQuery()) return@withContext null
                publishIfCurrent {
                    if (before == MobileHomeSummaries.read(cache, route.id)) {
                        result.publish()
                        val stat = result.stat
                        MobileHomeSummaries.push(cache, route, stat?.value, stat?.detail, stat?.lines.orEmpty(), stat?.count)
                    }
                }
                result.stat
            }
        }
}
