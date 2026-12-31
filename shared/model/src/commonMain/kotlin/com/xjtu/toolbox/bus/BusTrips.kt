package com.xjtu.toolbox.bus

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.notification.TimedReminder
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.CalendarEventOrigin
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable

/**
 * 用户要坐的一班车。时刻表只查得到近几天，要显示的在选的时候一起存下。
 * [aheadMinutes] 是提前多久提醒，null 是不提醒。
 */
@Serializable
data class BusTrip(val date: LocalDate, val run: BusRun, val aheadMinutes: Int? = null) {
    val id: String get() = idOf(date, run)

    /** 发车时刻；认不出来是 null。 */
    val departure: Instant? get() = timeOn(run.time)

    /** 合进日程时间轴用的样子。上游多数站点没有时刻，不知道几点到的只标发车那一刻。 */
    fun toCalendarEvent(): SystemCalendarEvent? {
        val begin = departure ?: return null
        val end = run.stops.lastOrNull()?.time?.let(::timeOn)?.takeIf { it > begin } ?: begin
        return SystemCalendarEvent(
            title = "校车 ${BusRules.shortLineName(run.lineName)}", begin = begin, end = end, allDay = false,
            location = "${run.from} → ${run.to}", calendarName = "校车", origin = CalendarEventOrigin.BUS, originId = id,
        )
    }

    /** 只写发车时刻，不写还剩几分钟：系统推迟闹钟或补发时，通知会晚到。 */
    internal fun reminder(): TimedReminder? {
        val ahead = aheadMinutes ?: return null
        val departs = departure ?: return null
        return TimedReminder(
            id = id, title = "校车 ${BusRules.shortLineName(run.lineName)} ${run.time} 发车", text = "${run.from} → ${run.to}",
            at = (departs - ahead.minutes).toEpochMilliseconds(), until = departs.toEpochMilliseconds(), route = "campus_bus",
        )
    }

    private fun timeOn(hhmm: String): Instant? =
        runCatching { LocalTime.parse(hhmm) }.getOrNull()?.let { LocalDateTime(date, it).toInstant(CampusTimeZone) }

    companion object {
        /** 能选的提前量（分钟）。 */
        val AHEAD_CHOICES = listOf(15, 30, 45)

        fun idOf(date: LocalDate, run: BusRun) = "bus:${date}_${run.time}_${run.lineName}_${run.plate}"
    }
}

/** 各账号要坐的车，存在本机。提醒是其中一项设置，跟着一起排、一起撤。 */
object BusTrips {
    private const val ITEMS = "items"
    private const val AHEAD = "ahead"
    private const val KEEP_DAYS = 30
    private val lock = Any()
    private val changes = MutableStateFlow(0)

    /** 有增减时加一，日程页据此重读。 */
    val revision = changes.asStateFlow()

    private fun store(account: String) = keyValueStore("bus_trips" + AccountContext.suffixFor(account))

    fun all(account: String): List<BusTrip> = synchronizedBlock(lock) { read(account) }

    fun find(account: String, id: String): BusTrip? = all(account).firstOrNull { it.id == id }

    /** 加入日程，已经加过的改提醒。 */
    fun put(account: String, trip: BusTrip) {
        update(account) { items -> items.filterNot { it.id == trip.id } + trip }
        val reminder = trip.reminder()
        if (reminder == null) TimedReminders.remove(account, trip.id) else TimedReminders.add(account, reminder)
    }

    fun remove(account: String, id: String) {
        update(account) { items -> items.filterNot { it.id == id } }
        TimedReminders.remove(account, id)
    }

    /** 上次选的提前量，新加的一班照着用；null 是上次选了不提醒。 */
    fun preferredAhead(account: String): Int? =
        (store(account).getString(AHEAD)?.toIntOrNull() ?: BusTrip.AHEAD_CHOICES.first()).takeIf { it > 0 }

    fun preferAhead(account: String, minutes: Int?) = store(account).putString(AHEAD, (minutes ?: 0).toString())

    private fun read(account: String): List<BusTrip> =
        store(account).getString(ITEMS)?.let { runCatching { AppJson.decodeFromString<List<BusTrip>>(it) }.getOrNull() }.orEmpty()

    private fun update(account: String, change: (List<BusTrip>) -> List<BusTrip>) {
        val oldest = todayOnCampus().minus(DatePeriod(days = KEEP_DAYS))
        synchronizedBlock(lock) {
            val items = change(read(account)).filter { it.date >= oldest }
            store(account).putString(ITEMS, if (items.isEmpty()) null else AppJson.encodeToString(items))
        }
        changes.update { it + 1 }
    }
}
