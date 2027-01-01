package com.xjtu.toolbox.notification

import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.notice.l10n.NoticeStringsTable
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number

/** 列表里的一组属于哪段时间，也是组的身份。各段互不重叠，组名各不相同。 */
internal sealed interface NoticePeriod {
    /** 单独的一天：今天、昨天，以及日期写在今天之后的。 */
    data class Day(val daysAgo: Int) : NoticePeriod
    /** 这个自然周里昨天以前的几天，周一算第一天。 */
    data object ThisWeek : NoticePeriod
    data object LastWeek : NoticePeriod
    /** 上周以前的按月分，[first] 是当月一日。 */
    data class Month(val first: LocalDate) : NoticePeriod
    /** 整个来源都没写日期的，见 [NoDate]。 */
    data object Undated : NoticePeriod

    /** 一组里不止一天：每条要另外写日期。 */
    val spansDays: Boolean get() = this == ThisWeek || this == LastWeek || this is Month

    fun title(strings: NoticeStringsTable): String = when (this) {
        is Day -> when (daysAgo) {
            1 -> strings.dayYesterday
            0 -> strings.dayToday
            -1 -> strings.dayTomorrow
            else -> strings.relDaysLater(-daysAgo)
        }
        ThisWeek -> strings.dayThisWeek
        LastWeek -> strings.relLastWeek
        is Month -> L10nFormat.yearMonth(first)
        Undated -> strings.dateUnknown
    }
}

internal data class NoticeGroup(val period: NoticePeriod, val notices: List<Notification>)

internal fun noticePeriod(notice: Notification, today: LocalDate): NoticePeriod {
    val date = notice.date
    if (date == NoDate) return NoticePeriod.Undated
    val daysAgo = date.daysUntil(today)
    if (daysAgo <= 1) return NoticePeriod.Day(daysAgo)
    val monday = today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    return when {
        date >= monday -> NoticePeriod.ThisWeek
        date >= monday.minus(7, DateTimeUnit.DAY) -> NoticePeriod.LastWeek
        else -> NoticePeriod.Month(LocalDate(date.year, date.month.number, 1))
    }
}

/** 整个来源都没写日期、也没有相邻的可以参照时用的日期：排在最后，单独一组。 */
internal val NoDate = LocalDate(1, 1, 1)

/**
 * 给刚取回的一页里没写日期的安排位置。同一来源里有写了日期的，取数时已经跟着相邻那条走了（见 [settleUndated]）；
 * 整页都没写的，接在这个来源上一页翻到的那天（[reached]）后面，没有上一页就是 [NoDate]。
 */
internal fun placeUndated(
    fetched: List<Notification>,
    reached: Map<NotificationSource, LocalDate> = emptyMap(),
): List<Notification> {
    val datedSources = fetched.filter { it.dated }.mapTo(HashSet()) { it.source }
    return fetched.map { if (it.dated || it.source in datedSources) it else it.copy(date = reached[it.source] ?: NoDate) }
}

/**
 * 已加载的里面可以显示的，新的在前。
 *
 * 几个来源一起翻页，更新慢的那个一页就翻到很久以前；全显示出来的话，别的来源下一页会插在中间。
 * 所以只显示到各来源都翻到了的那天（[reached] 里最晚的），更早的等翻到了再放出来，新的总接在末尾。
 * [NoDate] 的比不出早晚，不压。
 */
internal fun settledNotices(notices: List<Notification>, reached: Map<NotificationSource, LocalDate>): List<Notification> {
    val until = reached.values.maxOrNull()
    return notices.filter { until == null || it.date >= until || it.date == NoDate }.sortedByDescending { it.date }
}

/**
 * 又翻了一页 [fetched] 之后各来源翻到了哪天，翻完的从此不再等。
 * 这一页没取到的照旧等着；上一页也没取到（在 [missed] 里）的不等了，免得一直压着别的来源。
 */
internal fun advanceReached(
    current: Map<NotificationSource, LocalDate>,
    fetched: MergedNotificationPage,
    missed: Set<NotificationSource>,
): Map<NotificationSource, LocalDate> = current.mapNotNull { (source, date) ->
    val next = fetched.reached[source]
    val own = fetched.items.filter { it.source == source }
    when {
        next != null -> source to minOf(date, next)
        source in fetched.skipped -> if (source in missed) null else source to date
        // 整页都没写日期，说不出翻到了哪天
        fetched.hasMore && own.isNotEmpty() && own.none { it.dated } -> source to date
        else -> null
    }
}.toMap()

/** 按日期分组，新的在前；组内保持原来的先后。按整份列表分，翻页后同一段时间的仍是一组。 */
internal fun groupNotices(notices: List<Notification>, today: LocalDate): List<NoticeGroup> =
    notices.groupBy { noticePeriod(it, today) }
        .map { (period, items) -> NoticeGroup(period, items) }
        .sortedByDescending { it.notices.first().date }
