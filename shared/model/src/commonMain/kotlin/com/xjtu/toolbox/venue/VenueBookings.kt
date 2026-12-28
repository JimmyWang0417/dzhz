package com.xjtu.toolbox.venue

import com.xjtu.toolbox.notification.TimedReminder
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.weather.minutes as slotMinutes
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn

/** 订成了的一段场地：同一块场地连着的几个时段合成一段。 */
data class VenueBooking(
    val orderId: String,
    val venue: String,
    val area: String,
    val date: LocalDate,
    val startMinute: Int,
    val endMinute: Int,
) {
    val begin: Instant get() = date.atStartOfDayIn(CampusTimeZone) + startMinute.minutes
    val end: Instant get() = date.atStartOfDayIn(CampusTimeZone) + endMinute.minutes
}

/** 订单里预订成功的场地，按开始时间排。日期、时段认不出来的跳过。 */
fun List<OrderInfo>.bookings(): List<VenueBooking> = filter { it.status == 1 }.flatMap { order ->
    order.details.mapNotNull { detail ->
        val date = runCatching { LocalDate.parse(detail.date.take(10)) }.getOrNull() ?: return@mapNotNull null
        val (start, end) = detail.slotMinutes()?.takeIf { it.first < it.second } ?: return@mapNotNull null
        VenueBooking(order.orderId, detail.serviceName, detail.areaName, date, start, end)
    }.sortedWith(compareBy({ it.date }, { it.area }, { it.startMinute }))
        .fold(emptyList<VenueBooking>()) { merged, next ->
            val last = merged.lastOrNull()
            if (last != null && last.date == next.date && last.area == next.area && last.endMinute == next.startMinute) {
                merged.dropLast(1) + last.copy(endMinute = next.endMinute)
            } else merged + next
        }
}.sortedBy { it.begin }

/** 合进日程时间轴用的样子，和系统日历的日程走同一条路；靠 [VENUE_CALENDAR] 认出来。 */
fun VenueBooking.toCalendarEvent() = SystemCalendarEvent(
    title = venue.ifBlank { VENUE_CALENDAR }, begin = begin, end = end, allDay = false, location = area, calendarName = VENUE_CALENDAR,
)

const val VENUE_CALENDAR = "体育场馆"

/** 是订好的场地，不是真的系统日历日程（那边的都有编号）。 */
val SystemCalendarEvent.isVenueBooking: Boolean get() = calendarName == VENUE_CALENDAR && eventId == 0L

/** 场馆预约开始前半小时提醒。跟着订单走：[sync] 到的订单重排，没拿到的（只有第一页）不动。 */
object VenueReminders {
    private const val PREFIX = "venue:"
    private const val AHEAD_MS = 30 * 60_000L

    fun sync(account: String?, orders: List<OrderInfo>) = update(account, orders) { id -> orders.any { id.startsWith("$PREFIX${it.orderId}:") } }

    fun clear(account: String?) = update(account, emptyList()) { it.startsWith(PREFIX) }

    /** 提醒存不上不能连累订单缓存。 */
    private fun update(account: String?, orders: List<OrderInfo>, outdated: (String) -> Boolean) {
        if (!TimedReminders.supported || account.isNullOrBlank()) return
        runCatching { TimedReminders.replace(account, orders.bookings().map(::reminderOf), outdated = outdated) }
    }

    internal fun reminderOf(booking: VenueBooking): TimedReminder {
        val begin = booking.begin.toEpochMilliseconds()
        return TimedReminder(
            id = "$PREFIX${booking.orderId}:${booking.area}:${booking.startMinute}",
            title = "${minuteOfDayText(booking.startMinute)} ${booking.venue.ifBlank { VENUE_CALENDAR }}",
            text = listOf("半小时后开始", booking.area).filter { it.isNotBlank() }.joinToString("，"),
            at = begin - AHEAD_MS, until = begin, route = "venue",
        )
    }
}
