package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponPage
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.*

/** 首页只读待领取、可使用的第一页。领取始终由券页上的用户操作触发。 */
class CouponHome private constructor(
    val stat: HomeStat,
    val alert: String?,
    val todos: List<InboxItem>,
) {
    fun publishTodos(account: String) {
        require(account.isNotBlank())
        InboxStore.setTodos(InboxCategories.COUPON, todos, account)
    }

    companion object {
        const val TTL_MS = 6 * 60 * 60 * 1000L
        private const val WARN_DAYS = 3

        suspend fun load(
            source: CouponSource,
            current: () -> Boolean,
            today: () -> LocalDate = { todayOnCampus() },
        ): CouponHome? {
            suspend fun query(filter: CouponFilter): CouponPage? {
                currentCoroutineContext().ensureActive()
                if (!current()) return null
                return try {
                    source.queryCoupons(filter, pageSize = 20)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            }
            val available = query(CouponFilter.AVAILABLE)
            val usable = query(CouponFilter.USABLE)
            currentCoroutineContext().ensureActive()
            if (!current() || (available == null && usable == null)) return null
            val pending = available?.records?.size ?: 0
            val count = usable?.records?.size ?: 0
            val now = today()
            val soonest = usable?.records.orEmpty()
                .mapNotNull { runCatching { LocalDate.parse(it.endDate.take(10)) }.getOrNull() }
                .filter { it >= now }.minOrNull()
            val days = soonest?.let { now.daysUntil(it) }
            val pendingTitle = "有 $pending 张加餐券没领"
            val todos = buildList {
                if (pending > 0) add(OwnInbox.todo(InboxCategories.COUPON, "coupon:pending", "加餐券",
                    pendingTitle, AppRoute.Coupon.id))
                if (soonest != null && days != null && days <= WARN_DAYS) {
                    add(OwnInbox.todo(InboxCategories.COUPON, "coupon:expiring", "加餐券",
                        if (days == 0) "有加餐券今天到期" else "有加餐券 $days 天后到期", AppRoute.Coupon.id,
                        expiresAt = soonest.plus(1, DateTimeUnit.DAY).atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()))
                }
            }
            val alert = when {
                pending > 0 -> pendingTitle
                days == 0 -> "有加餐券今天就到期了"
                days != null && days <= WARN_DAYS -> "有加餐券还有 $days 天到期"
                else -> null
            }
            val stat = if (pending == 0 && count == 0) HomeStat("暂无", "没有可领或可用的券", count = 0)
            else HomeStat(
                if (pending > 0) "$pending 张待领" else "$count 张可用",
                listOfNotNull(
                    if (pending > 0 && count > 0) "另有 $count 张可用" else null,
                    days?.let { if (it == 0) "今天到期" else "最近 $it 天后到期" },
                ).joinToString(" · ").ifBlank { null },
                count = pending + count,
            )
            return CouponHome(stat, alert, todos)
        }
    }
}

/** 券页与后台刷新共用一个账号的缓存。查询途中若券页已有更新，保留页面结果。 */
class CouponHomeFeed(
    private val account: String,
    private val cache: ScheduleCacheStore,
    private val source: CouponSource,
    private val current: () -> Boolean,
    private val publishIfCurrent: (() -> Unit) -> Unit,
) {
    internal fun entry() = HomeFeed(AppRoute.Coupon, CouponHome.TTL_MS, LoginType.COUPON) {
        withContext(Dispatchers.Default) { refresh() }
    }

    private suspend fun refresh(): HomeStat? {
        val before = MobileHomeSummaries.read(cache, AppRoute.Coupon.id)
        val result = CouponHome.load(source, current) ?: return null
        currentCoroutineContext().ensureActive()
        publishIfCurrent {
            if (current() && before == MobileHomeSummaries.read(cache, AppRoute.Coupon.id)) {
                result.publishTodos(account)
                val stat = result.stat
                MobileHomeSummaries.push(cache, AppRoute.Coupon, stat.value, stat.detail, count = stat.count)
            }
        }
        return result.stat
    }
}
