package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponPage
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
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
        private const val PENDING = "coupon:pending"
        private const val EXPIRING = "coupon:expiring"

        /** 领取页可能在上次提示后已经领券。只说明历史查询结果，不生成实时数量、角标或领取操作。 */
        internal fun cached(inbox: InboxData, now: Long): CachedHomeStat? {
            val visible = cachedHomeTodos(inbox, InboxCategories.COUPON, HomeFeedSpec.COUPON, now)
            val pending = visible.singleOrNull { it.id == PENDING && it.expiresAt == 0L }
            val todo = pending ?: visible.singleOrNull { it.id == EXPIRING && it.expiresAt > now } ?: return null
            val at = campusDateTimeOf(todo.time)
            val checked = CoreStrings.current.couponHomeDateLabel(at.date.monthNumber, at.date.dayOfMonth) + minuteOfDayText(at.hour * 60 + at.minute)
            val until = todo.time + TTL_MS - 1
            if (pending != null) return CachedHomeStat(HomeStat(CoreStrings.current.couponHomeUnclaimedCouponsLastCheck, checked), until)
            val end = campusDateTimeOf(todo.expiresAt - 1).date
            if (at.date.daysUntil(end) !in 0..WARN_DAYS) return null
            return CachedHomeStat(
                HomeStat(CoreStrings.current.couponHomeCouponsExpiringSoonLastCheck, CoreStrings.current.couponHomeExpiresChecked(end.monthNumber, end.dayOfMonth, checked)),
                minOf(until, todo.expiresAt - 1),
            )
        }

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
                } catch (error: Exception) {
                    if (homeRefreshFailure(error) != HomeRefreshFailure.RETRY) throw error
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
            val pendingTitle = CoreStrings.current.homeCouponPendingMsg(pending)
            val todos = buildList {
                if (pending > 0) add(OwnInbox.todo(InboxCategories.COUPON, PENDING, CoreStrings.current.homeCouponTitle,
                    pendingTitle, AppRoute.Coupon.id))
                if (soonest != null && days != null && days <= WARN_DAYS) {
                    add(OwnInbox.todo(InboxCategories.COUPON, EXPIRING, CoreStrings.current.homeCouponTitle,
                        if (days == 0) CoreStrings.current.homeCouponExpiringToday else CoreStrings.current.homeCouponExpiringDays(days), AppRoute.Coupon.id,
                        expiresAt = soonest.plus(1, DateTimeUnit.DAY).atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()))
                }
            }
            val alert = when {
                pending > 0 -> pendingTitle
                days == 0 -> CoreStrings.current.homeCouponExpiringTodayNote
                days != null && days <= WARN_DAYS -> CoreStrings.current.homeCouponExpiringDaysNote(days)
                else -> null
            }
            val stat = if (pending == 0 && count == 0) HomeStat(CoreStrings.current.homeNoneShort, CoreStrings.current.homeCouponNoneSub, count = 0)
            else HomeStat(
                if (pending > 0) CoreStrings.current.homeCouponPendingCount(pending) else CoreStrings.current.homeCouponUsableCount(count),
                listOfNotNull(
                    if (pending > 0 && count > 0) CoreStrings.current.homeCouponAlsoUsable(count) else null,
                    days?.let { if (it == 0) CoreStrings.current.homeCouponTodayExpire else CoreStrings.current.homeCouponDaysExpire(it) },
                ).joinToString(" · ").ifBlank { null },
                count = pending + count,
            )
            return CouponHome(stat, alert, todos)
        }
    }
}
