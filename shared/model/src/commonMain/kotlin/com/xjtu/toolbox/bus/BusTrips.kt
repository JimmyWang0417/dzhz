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
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

/**
 * 用户要坐的一班车。时刻表只查得到近几天，要显示的在选的时候一起存下。
 * [aheadMinutes] 是提前多久提醒，null 是不提醒。[repeatId] 是它属于哪一条 [BusRepeat]，单次的是 null。
 */
@Serializable
data class BusTrip(val date: LocalDate, val run: BusRun, val aheadMinutes: Int? = null, val repeatId: String? = null) {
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

/**
 * 按周重复的一班车：[days] 是星期几（1–7，周一是 1），从 [since] 起算，不逐天存。
 * 某一天坐的不是 [run] 时，另存一条带 [id] 的 [BusTrip] 盖过那一天；提醒以这里的 [aheadMinutes] 为准。
 */
@Serializable
data class BusRepeat(
    val id: String,
    /** 车牌、座位每天不同，不存。 */
    val run: BusRun,
    val days: List<Int>,
    val since: LocalDate,
    val aheadMinutes: Int? = null,
    /** 用户取消的日子。 */
    val off: List<LocalDate> = emptyList(),
    /** 那天要坐的车不在时刻表里：放假、停开。 */
    val absent: List<LocalDate> = emptyList(),
    /** 已经为停开发过通知的日子。 */
    val noticed: List<LocalDate> = emptyList(),
) {
    internal fun plans(date: LocalDate): Boolean =
        date >= since && date.dayOfWeek.isoDayNumber in days && date !in off && date !in absent
}

/** 一个账号存着的全部。哪天坐什么只从 [on] 出，同一班一天只有一条。 */
private data class BusPlan(val items: List<BusTrip>, val repeats: List<BusRepeat>) {
    fun on(date: LocalDate, holidays: Set<LocalDate>): List<BusTrip> =
        (repeats.mapNotNull { trip(it, date, holidays) } + items.filter { it.date == date && it.repeatId == null })
            .distinctBy { Triple(it.run.time, it.run.lineName, it.run.from) }

    /** [repeat] 在 [date] 要坐的那一班。节假日不坐，除非那天是单独留下的。 */
    fun trip(repeat: BusRepeat, date: LocalDate, holidays: Set<LocalDate>): BusTrip? {
        if (date in repeat.off || date in repeat.absent) return null
        val run = items.firstOrNull { it.repeatId == repeat.id && it.date == date }?.run
            ?: repeat.run.takeIf { repeat.plans(date) && date !in holidays } ?: return null
        return BusTrip(date, run, repeat.aheadMinutes, repeat.id)
    }

    fun repeat(id: String?): BusRepeat? = id?.let { repeats.firstOrNull { item -> item.id == it } }

    fun with(repeat: BusRepeat): BusPlan =
        copy(repeats = if (repeat(repeat.id) == null) repeats + repeat else repeats.map { if (it.id == repeat.id) repeat else it })

    /** 换成 [repeat]，[day] 那天原来坐的 [run] 不因为换了日子而消失。 */
    fun with(repeat: BusRepeat, day: LocalDate, run: BusRun?, holidays: Set<LocalDate>): BusPlan {
        val next = with(repeat)
        return if (run == null || next.trip(repeat, day, holidays) != null) next else next.copy(items = next.items + BusTrip(day, run, repeatId = repeat.id))
    }

    /** 去掉重复班次本来就会算出来的那些；单次的只留到 [oldest]，重复班次逐天的改动留到 [oldestChange]。 */
    fun tidy(oldest: LocalDate, oldestChange: LocalDate, holidays: Set<LocalDate>): BusPlan = BusPlan(
        items = items.filter { item ->
            item.date >= (if (item.repeatId == null) oldest else oldestChange) && repeats.none { repeat ->
                val covers = item.repeatId == repeat.id || (item.repeatId == null && items.none { it.repeatId == repeat.id && it.date == item.date })
                covers && item.date !in holidays && repeat.plans(item.date) && BusRules.sameDeparture(repeat.run, item.run)
            }
        },
        repeats = repeats.map { item ->
            item.copy(
                off = item.off.filter { it >= oldestChange }, absent = item.absent.filter { it >= oldestChange },
                // 那天取消了、不在所选的日子里了，就不再算通知过
                noticed = item.noticed.filter { it >= oldestChange && trip(item.copy(absent = item.absent - it), it, holidays) != null },
            )
        },
    )
}

/**
 * 各账号要坐的车，存在本机。提醒是其中一项设置，跟着一起排、一起撤。
 * 改动都从 [edit] 走，按编号找现存的那条来改：页面手里的那份可能已经旧了。
 */
object BusTrips {
    private const val ITEMS = "items"
    private const val REPEATS = "repeats"
    private const val CHECKED = "checked"
    private const val AHEAD = "ahead"
    private const val KEEP_DAYS = 30

    /** 重复班次逐天的改动要留满一个学期：日程往回翻时，取消过的、停开的不能又冒出来。 */
    private const val KEEP_CHANGE_DAYS = 200

    /** 每条重复往后找多久的下一班，要长过一个假期。 */
    private const val LIST_DAYS = 56

    /** 提醒提前排多少天，随每天的核对往后挪；条数也有上限，给场馆的提醒留位置。 */
    private const val REMIND_DAYS = 14
    private const val REMIND_MAX = 24
    private const val TRIP_REMINDER = "bus:"
    private const val GONE_REMINDER = "bus_gone:"

    /** 停开通知避开夜里，早上这个点再发。 */
    private const val MORNING_HOUR = 7
    private const val NIGHT_HOUR = 23
    private val lock = Any()
    private val arranging = Any()
    private val changes = MutableStateFlow(0)

    /** 有增减时加一，日程页据此重读。 */
    val revision = changes.asStateFlow()

    /** 某个账号存着的法定节假日，各端启动时接上。 */
    @Volatile
    var holidays: (account: String) -> Set<LocalDate> = { emptySet() }

    /** 从没有重复的班次变成有，或者反过来：宿主据此排、撤每天的核对。 */
    @Volatile
    var onRepeatingChanged: () -> Unit = {}

    private fun store(account: String) = keyValueStore("bus_trips" + AccountContext.suffixFor(account))

    private fun holidaysOf(account: String, plan: BusPlan): Set<LocalDate> =
        if (plan.repeats.isEmpty()) emptySet() else runCatching { holidays(account) }.getOrDefault(emptySet())

    /** 单独存着的：单次的，和重复里改坐别的班次的那几天。 */
    fun all(account: String): List<BusTrip> = plan(account).items

    fun repeats(account: String): List<BusRepeat> = plan(account).repeats

    fun repeat(account: String, id: String?): BusRepeat? = plan(account).repeat(id)

    /** [from] 到 [to]（含）每天要坐的车。 */
    fun between(account: String, from: LocalDate, to: LocalDate): List<BusTrip> = between(account, plan(account), from, to)

    private fun between(account: String, plan: BusPlan, from: LocalDate, to: LocalDate): List<BusTrip> {
        if (plan.items.isEmpty() && plan.repeats.isEmpty()) return emptyList()
        val holidays = holidaysOf(account, plan)
        return generateSequence(from) { it.plus(DatePeriod(days = 1)) }.takeWhile { it <= to }.flatMap { plan.on(it, holidays) }.toList()
    }

    /** [now] 之后要坐的，先发的在前；每条重复只给最近的一天。 */
    fun upcoming(account: String, now: Instant, today: LocalDate = todayOnCampus()): List<BusTrip> {
        val seen = HashSet<String>()
        return between(account, today, today.plus(DatePeriod(days = LIST_DAYS)))
            .mapNotNull { trip -> trip.departure?.takeIf { it > now }?.let { it to trip } }
            .sortedBy { it.first }.map { it.second }.filter { it.repeatId == null || seen.add(it.repeatId) }
    }

    /** 那天要坐的是不是 [run] 这班；车牌每天可能不同，按线路、起点和时刻认。 */
    fun taking(account: String, date: LocalDate, run: BusRun): BusTrip? =
        between(account, date, date).firstOrNull { BusRules.sameDeparture(it.run, run) }

    /** 单独加一班，已经加过的换成这份。取消过的那天再加回来，就恢复重复。 */
    fun put(account: String, trip: BusTrip) = edit(account) { plan, holidays ->
        val cancelled = plan.repeats.firstOrNull {
            trip.date in it.off && trip.date !in holidays && BusRules.sameDeparture(it.run, trip.run) && it.copy(off = emptyList()).plans(trip.date)
        }
        if (cancelled != null) plan.with(cancelled.copy(off = cancelled.off - trip.date))
        else plan.copy(items = plan.items.filterNot { it.repeatId == null && it.sameAs(trip) } + trip.copy(repeatId = null))
    }

    /** 取消 [trip] 这一天；是重复的，别的日子照旧。 */
    fun cancel(account: String, trip: BusTrip) = edit(account) { plan, holidays ->
        BusPlan(
            items = plan.items.filterNot { it.sameAs(trip) },
            repeats = plan.repeats.map { repeat ->
                if (plan.trip(repeat, trip.date, holidays)?.sameAs(trip) == true) repeat.copy(off = repeat.off + trip.date) else repeat
            },
        )
    }

    /** 日程里的一条只带着编号和日期。 */
    fun cancel(account: String, id: String, date: LocalDate) {
        between(account, date, date).firstOrNull { it.id == id }?.let { cancel(account, it) }
    }

    /** [trip] 那天改坐 [run]，别的日子不变；换回原来那班就去掉这天的改动。返回改完的样子。 */
    fun change(account: String, trip: BusTrip, run: BusRun): BusTrip {
        edit(account) { plan, _ ->
            val repeat = plan.repeat(trip.repeatId)
            val old = plan.items.firstOrNull { if (repeat == null) it.repeatId == null && it.sameAs(trip) else it.repeatId == repeat.id && it.date == trip.date }
            if (repeat == null && old == null) return@edit plan
            val rest = plan.items.filterNot { it === old || (it.repeatId == null && it.sameAs(trip.copy(run = run))) }
            val next = plan.copy(items = rest + BusTrip(trip.date, run, old?.aheadMinutes, repeat?.id))
            if (repeat == null) next else next.with(repeat.copy(absent = repeat.absent - trip.date, noticed = repeat.noticed - trip.date))
        }
        // 那天已经有重复的坐这一班，就并到那一条里了
        return taking(account, trip.date, run) ?: trip.copy(run = run)
    }

    /**
     * 改 [trip] 每周在哪几天重复，空的就是不重复。返回它现在的样子，页面接着显示这一条。
     * 打开的那天总是留着：不在所选的几天里、赶上节假日也照坐。
     */
    fun setDays(account: String, trip: BusTrip, days: List<Int>): BusTrip {
        val wanted = days.filter { it in 1..7 }.distinct().sorted()
        var now = trip
        edit(account) { plan, holidays ->
            val old = plan.repeat(trip.repeatId)
            if (old != null) {
                val run = plan.trip(old, trip.date, holidays)?.run
                if (wanted.isNotEmpty()) return@edit plan.with(old.copy(days = wanted), trip.date, run, holidays)
                now = BusTrip(trip.date, run ?: trip.run, old.aheadMinutes)
                return@edit BusPlan(items = plan.items.filterNot { it.repeatId == old.id } + now, repeats = plan.repeats - old)
            }
            val single = plan.items.firstOrNull { it.repeatId == null && it.sameAs(trip) }
            if (single == null || wanted.isEmpty()) return@edit plan
            // 同一班已经有重复的，并进那一条，不另开一条
            val same = plan.repeats.firstOrNull { BusRules.sameDeparture(it.run, single.run) }
            val repeat = same?.copy(
                days = (same.days + wanted).distinct().sorted(), since = minOf(same.since, single.date),
                aheadMinutes = same.aheadMinutes ?: single.aheadMinutes, off = same.off - single.date,
            ) ?: BusRepeat(
                id = "${single.date}_${single.run.time}_${single.run.lineName}_${single.run.from}",
                run = single.run.copy(plate = "", seats = 0, usedSeats = 0), days = wanted, since = single.date, aheadMinutes = single.aheadMinutes,
            )
            now = single.copy(repeatId = repeat.id)
            plan.copy(items = plan.items - single).with(repeat, single.date, single.run, holidays)
        }
        // 新选的几天还没核对过时刻表
        store(account).putString(CHECKED, null)
        return now
    }

    /** 改提醒；重复的，每一天都跟着改。已经不在了的不再放回去。 */
    fun setAhead(account: String, trip: BusTrip, minutes: Int?) = edit(account) { plan, _ ->
        val repeat = plan.repeat(trip.repeatId)
        if (repeat != null) plan.with(repeat.copy(aheadMinutes = minutes))
        else plan.copy(items = plan.items.map { if (it.repeatId == null && it.sameAs(trip)) it.copy(aheadMinutes = minutes) else it })
    }

    /**
     * 拿 [date] 的时刻表 [runs] 核对重复的班次那天实际要坐的车：没有的不进日程、不提醒，后来又有了就恢复。
     * 整天没有车的是放假，不通知。停开、改点只在当天和前一天通知一次：更远的时刻表可能还没排全。
     */
    fun check(account: String, date: LocalDate, runs: List<BusRun>, now: Instant = Clock.System.now(), today: LocalDate = todayOnCampus()) {
        val tells = runs.isNotEmpty() && TimedReminders.supported && date <= today.plus(DatePeriod(days = 1))
        val notices = mutableListOf<TimedReminder>()
        edit(account) { plan, holidays ->
            plan.copy(repeats = plan.repeats.map { repeat ->
                val open = repeat.copy(absent = repeat.absent - date)
                val trip = plan.trip(open, date, holidays)
                if (trip == null || runs.any { BusRules.sameDeparture(it, trip.run) }) return@map open.copy(noticed = open.noticed - date)
                val notice = if (tells && date !in repeat.noticed) goneNotice(trip, runs, now) else null
                if (notice != null) notices += notice
                open.copy(absent = open.absent + date, noticed = if (notice == null) open.noticed else open.noticed + date)
            })
        }
        notices.forEach { TimedReminders.add(account, it) }
    }

    private fun goneId(repeat: String?, date: LocalDate) = "$GONE_REMINDER$repeat:$date"

    private fun goneNotice(trip: BusTrip, runs: List<BusRun>, now: Instant): TimedReminder? {
        val departs = trip.departure?.takeIf { it > now } ?: return null
        val near = BusRules.nearby(runs, trip.run)
        val at = morningAfter(now).takeIf { it < departs } ?: now
        return TimedReminder(
            id = goneId(trip.repeatId, trip.date),
            title = "${trip.date.month.ordinal + 1}月${trip.date.day}日 ${trip.run.time} 的校车已停开或改点",
            text = "${BusRules.shortLineName(trip.run.lineName)} ${trip.run.from} → ${trip.run.to}，" +
                if (near.isEmpty()) "当日没有相近班次" else "相近班次：${near.joinToString("、") { it.time }}",
            at = at.toEpochMilliseconds(), until = departs.toEpochMilliseconds(), route = "campus_bus", immediate = at == now,
        )
    }

    /** 夜里的挪到早上，白天的就是 [now]。 */
    private fun morningAfter(now: Instant): Instant {
        val time = now.toLocalDateTime(CampusTimeZone)
        val day = when {
            time.hour < MORNING_HOUR -> time.date
            time.hour >= NIGHT_HOUR -> time.date.plus(DatePeriod(days = 1))
            else -> return now
        }
        return LocalDateTime(day, LocalTime(MORNING_HOUR, 0)).toInstant(CampusTimeZone)
    }

    /** 有重复的班次、今天还没核对过，就该去查时刻表。 */
    fun needsCheck(account: String, today: LocalDate = todayOnCampus()): Boolean =
        repeats(account).isNotEmpty() && store(account).getString(CHECKED) != today.toString()

    /** 查今明后三天的时刻表，逐天核对。没查到的下次再查，提醒先按现有的往后排。 */
    suspend fun checkNearDays(account: String, source: BusSource, today: LocalDate = todayOnCampus()) {
        if (!needsCheck(account, today)) return
        arrange(account)
        val days = repeats(account).map { it.id to it.days }
        for (offset in 0..2) {
            val date = today.plus(DatePeriod(days = offset))
            check(account, date, source.runs(date), today = today)
        }
        // 查的途中又改了日子，就留着下次再查
        if (repeats(account).map { it.id to it.days } == days) store(account).putString(CHECKED, today.toString())
    }

    /** 按现在存着的重排提醒，用不上了的停开通知一起撤掉。已经过了点的不补，免得一改设置就响；早就排着、还没来得及响的留下。 */
    private fun arrange(account: String) {
        synchronizedBlock(arranging) {
            val now = Clock.System.now().toEpochMilliseconds()
            val today = todayOnCampus()
            val waiting = TimedReminders.all(account).associate { it.id to it.at }
            val plan = plan(account)
            val notices = plan.repeats.flatMapTo(HashSet()) { repeat -> repeat.noticed.map { goneId(repeat.id, it) } }
            val items = between(account, plan, today, today.plus(DatePeriod(days = REMIND_DAYS - 1))).mapNotNull { it.reminder() }
                .filter { it.at > now || waiting[it.id] == it.at }.sortedBy { it.at }.take(REMIND_MAX)
            TimedReminders.replace(account, items) { it.startsWith(TRIP_REMINDER) || (it.startsWith(GONE_REMINDER) && it !in notices) }
        }
    }

    /** 上次选的提前量，新加的一班照着用；null 是上次选了不提醒。 */
    fun preferredAhead(account: String): Int? =
        (store(account).getString(AHEAD)?.toIntOrNull() ?: BusTrip.AHEAD_CHOICES.first()).takeIf { it > 0 }

    fun preferAhead(account: String, minutes: Int?) = store(account).putString(AHEAD, (minutes ?: 0).toString())

    private fun BusTrip.sameAs(other: BusTrip) = date == other.date && BusRules.sameDeparture(run, other.run)

    private fun plan(account: String): BusPlan = synchronizedBlock(lock) { read(account) }

    private fun read(account: String) = BusPlan(
        items = store(account).getString(ITEMS)?.let { runCatching { AppJson.decodeFromString<List<BusTrip>>(it) }.getOrNull() }.orEmpty(),
        repeats = store(account).getString(REPEATS)?.let { runCatching { AppJson.decodeFromString<List<BusRepeat>>(it) }.getOrNull() }.orEmpty(),
    )

    /** 改完存下，提醒跟着重排。[change] 拿到的是此刻存着的那份和节假日。 */
    private fun edit(account: String, change: (plan: BusPlan, holidays: Set<LocalDate>) -> BusPlan) {
        val today = todayOnCampus()
        val oldest = today.minus(DatePeriod(days = KEEP_DAYS))
        val oldestChange = today.minus(DatePeriod(days = KEEP_CHANGE_DAYS))
        val free = runCatching { holidays(account) }.getOrDefault(emptySet())
        val (old, next) = synchronizedBlock(lock) {
            val old = read(account)
            val next = change(old, free).tidy(oldest, oldestChange, free)
            if (next != old) {
                store(account).putString(ITEMS, if (next.items.isEmpty()) null else AppJson.encodeToString(next.items))
                store(account).putString(REPEATS, if (next.repeats.isEmpty()) null else AppJson.encodeToString(next.repeats))
            }
            old to next
        }
        if (next != old) changes.update { it + 1 }
        arrange(account)
        if (old.repeats.isEmpty() != next.repeats.isEmpty()) onRepeatingChanged()
    }
}
