package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.isSeatedInside
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.datetime.atStartOfDayIn

/** Timing shared by Android's scheduler and HarmonyOS bulletin delivery. */
object AutoQuietPolicy {
    private const val MINUTE_MS = 60_000L
    const val SCHEDULE_MARGIN_MS = 3 * MINUTE_MS
    const val LIBRARY_REFRESH_MS = 30 * MINUTE_MS
    const val LIBRARY_STALE_MS = 90 * MINUTE_MS
    private const val LIBRARY_CLOSE_MS = 23 * 60 * MINUTE_MS

    fun libraryUntil(nowMs: Long, confirmedAt: Long): Long? {
        if (confirmedAt > nowMs) return null
        return minOf(confirmedAt + LIBRARY_STALE_MS, libraryCloseAt(confirmedAt)).takeIf { it > nowMs }
    }

    private fun libraryCloseAt(confirmedAt: Long): Long = campusDateTimeOf(confirmedAt).date
        .atStartOfDayIn(CampusTimeZone).toEpochMilliseconds() + LIBRARY_CLOSE_MS

    /** 这条确认是不是今天这一趟的：过了 [LIBRARY_STALE_MS] 只是不再算在馆，当天闭馆前仍值得去问。 */
    fun libraryVisitOpen(nowMs: Long, confirmedAt: Long): Boolean =
        confirmedAt <= nowMs && nowMs < libraryCloseAt(confirmedAt)

    /** 该不该现在去问人还在不在馆。确认过期后也继续问：手机久放时后台任务会被推迟，过期不等于人走了。 */
    fun libraryRefreshDue(nowMs: Long, confirmedAt: Long, attemptedAt: Long?): Boolean =
        libraryVisitOpen(nowMs, confirmedAt) && nowMs >= nextRefresh(nowMs, confirmedAt, attemptedAt)

    private fun nextRefresh(nowMs: Long, confirmedAt: Long, attemptedAt: Long?): Long =
        maxOf(confirmedAt, attemptedAt?.takeIf { it <= nowMs } ?: confirmedAt) + LIBRARY_REFRESH_MS

    fun libraryUntil(nowMs: Long, booking: LibrarySeatFact?, seatedAtDesk: Boolean): Long? {
        if (booking == null || !booking.active || !isSeatedInside(booking.status, seatedAtDesk)) return null
        return libraryUntil(nowMs, booking.at)
    }

    /** A query can retain scan evidence for the same reservation, but only a new scan can renew it. */
    fun retainedDeskConfirmation(
        previous: LibrarySeatFact?,
        current: LibrarySeatFact?,
        confirmedAt: Long?,
    ): Long? = confirmedAt?.takeIf {
        previous != null && current != null &&
            previous.status == "已预约" && current.status == "已预约" &&
            previous.seat == current.seat && previous.area.isNotBlank() && previous.area == current.area
    }

    fun libraryConfirmedAt(booking: LibrarySeatFact?, deskConfirmedAt: Long?): Long? =
        when (booking?.status) {
            "使用中" -> booking.at.takeIf { booking.active }
            "已预约" -> deskConfirmedAt?.takeIf { booking.active && it <= booking.at }
            else -> null
        }

    fun libraryRefreshAt(nowMs: Long, confirmedAt: Long, attemptedAt: Long?): Long? {
        // 已过 90 分钟就停止按在馆处理，但到闭馆前仍可重新确认，不能漏排下一次复查。
        if (!libraryVisitOpen(nowMs, confirmedAt)) return null
        return nextRefresh(nowMs, confirmedAt, attemptedAt).takeIf { it < libraryCloseAt(confirmedAt) }
    }

    /** The exclusive end of the current quiet window, evaluated before the platform checks screen state. */
    fun bulletinUntil(
        enabled: Boolean,
        important: Boolean,
        nowMs: Long,
        items: List<DynamicScheduleItem>,
        booking: LibrarySeatFact?,
        seatedAtDesk: Boolean = false,
        focusUntilMs: Long? = null,
    ): Long? {
        if (important || !enabled) return combineBulletinDeadlines(nowMs, important, null, focusUntilMs)
        val scheduleUntil = items.asSequence()
            .filter { nowMs >= it.startAt - SCHEDULE_MARGIN_MS && nowMs < it.endAt + SCHEDULE_MARGIN_MS }
            .maxOfOrNull { it.endAt + SCHEDULE_MARGIN_MS }
        val campusUntil = listOfNotNull(scheduleUntil, libraryUntil(nowMs, booking, seatedAtDesk)).maxOrNull()
        return combineBulletinDeadlines(nowMs, important, campusUntil, focusUntilMs)
    }

    fun combineBulletinDeadlines(
        nowMs: Long,
        important: Boolean,
        campusUntilMs: Long?,
        focusUntilMs: Long?,
    ): Long? = if (important) null else listOfNotNull(campusUntilMs, focusUntilMs)
        .maxOrNull()?.takeIf { it > nowMs }
}
