package com.xjtu.toolbox.bus

import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.schedule.CalendarEventOrigin
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

class BusTripsTest {
    private val tomorrow = todayOnCampus().plus(DatePeriod(days = 1))

    private fun run(time: String, arrives: String? = null) = BusRun(
        "1号线(思源-创新港)", time, "创新港班车", 45, 30, "陕A", "思源", "创新港", listOf(BusStop("思源", time), BusStop("创新港", arrives)),
    )

    private fun at(date: LocalDate, hour: Int, minute: Int) = campusEpochMsOf(LocalDateTime(date, LocalTime(hour, minute)))

    @Test
    fun `进日程的时段到末站为止，不知道几点到只标发车`() {
        val known = BusTrip(tomorrow, run("08:00", arrives = "08:50")).toCalendarEvent()!!
        assertEquals(at(tomorrow, 8, 0), known.begin.toEpochMilliseconds())
        assertEquals(at(tomorrow, 8, 50), known.end.toEpochMilliseconds())
        assertEquals("思源 → 创新港", known.location)
        assertEquals(CalendarEventOrigin.BUS, known.origin)

        val unknown = BusTrip(tomorrow, run("08:00")).toCalendarEvent()!!
        assertEquals(unknown.begin, unknown.end)
        assertNull(BusTrip(tomorrow, run("待定")).toCalendarEvent())
    }

    @Test
    fun `提醒跟着提前量改，移出日程一起撤`() {
        val account = "bus_trip_reminder"
        val trip = BusTrip(tomorrow, run("08:00"), aheadMinutes = 30)
        BusTrips.put(account, trip)
        assertEquals(listOf(at(tomorrow, 7, 30)), TimedReminders.all(account).map { it.at })

        BusTrips.put(account, trip.copy(aheadMinutes = 45))
        assertEquals(listOf(at(tomorrow, 7, 15)), TimedReminders.all(account).map { it.at })
        assertEquals(listOf(45), BusTrips.all(account).map { it.aheadMinutes })

        BusTrips.put(account, trip.copy(aheadMinutes = null))
        assertEquals(emptyList(), TimedReminders.all(account))
        assertEquals(1, BusTrips.all(account).size)

        BusTrips.put(account, trip)
        BusTrips.cancel(account, trip)
        assertEquals(emptyList(), TimedReminders.all(account))
        assertEquals(emptyList(), BusTrips.all(account))
    }

    @Test
    fun `提醒写明发车时刻，晚到也不会说错还剩几分钟`() {
        val texts = BusTrip.AHEAD_CHOICES.map { ahead ->
            BusTrip(tomorrow, run("08:00"), ahead).reminder()!!.let { "${it.title} ${it.text}" }
        }
        assertEquals(1, texts.distinct().size)
        assertTrue("08:00" in texts.first())
    }

    @Test
    fun `各账号分开存，太久以前的不留`() {
        BusTrips.put("bus_trip_a", BusTrip(todayOnCampus().minus(DatePeriod(days = 31)), run("08:00")))
        BusTrips.put("bus_trip_a", BusTrip(tomorrow, run("09:00")))
        assertEquals(listOf("09:00"), BusTrips.all("bus_trip_a").map { it.run.time })
        assertEquals(emptyList(), BusTrips.all("bus_trip_b"))
    }

    private fun after(days: Int) = todayOnCampus().plus(DatePeriod(days = days))

    /** 明天那班设成每周 [days] 重复，返回它。 */
    private fun repeated(account: String, days: List<Int> = (1..7).toList(), ahead: Int? = null): BusTrip {
        val trip = BusTrip(tomorrow, run("08:00"), ahead)
        BusTrips.put(account, trip)
        return BusTrips.setDays(account, trip, days)
    }

    private fun times(account: String, from: Int, to: Int = from) = BusTrips.between(account, after(from), after(to)).map { it.run.time }

    @Test
    fun `每周重复的只在所选的几天，往后几周也算，避开节假日`() {
        val account = "bus_repeat_days"
        val weekday = tomorrow.dayOfWeek.isoDayNumber
        repeated(account, listOf(weekday))
        assertEquals(listOf(1, 8, 15), (0..20).filter { times(account, it).isNotEmpty() })
        withHolidays(after(8)) {
            assertEquals(listOf(after(1), after(15)), BusTrips.between(account, after(0), after(20)).map { it.date })
        }
    }

    @Test
    fun `选的几天不含打开的那天，那天也照坐`() {
        val account = "bus_repeat_other_day"
        val next = after(2).dayOfWeek.isoDayNumber
        repeated(account, listOf(next))
        assertEquals(listOf(1, 2, 9), (0..14).filter { times(account, it).isNotEmpty() })
    }

    @Test
    fun `换班次和取消只影响当天，换回来、加回来就恢复`() {
        val account = "bus_repeat_one_day"
        val trip = repeated(account, ahead = 30)
        assertEquals(13, TimedReminders.all(account).size)

        BusTrips.change(account, trip, run("09:00"))
        assertEquals(listOf("09:00", "08:00"), times(account, 1, 2))
        assertEquals(at(tomorrow, 8, 30), TimedReminders.all(account).first().at)
        val changed = BusTrips.taking(account, tomorrow, run("09:00"))!!
        BusTrips.change(account, changed, run("08:00"))
        assertEquals(listOf("08:00", "08:00"), times(account, 1, 2))

        BusTrips.cancel(account, trip)
        assertEquals(listOf("08:00"), times(account, 1, 2))
        assertEquals(12, TimedReminders.all(account).size)
        BusTrips.put(account, BusTrip(tomorrow, run("08:00")))
        assertEquals(listOf("08:00", "08:00"), times(account, 1, 2))
    }

    @Test
    fun `全部日子去掉后变回单次，提醒只剩那一天`() {
        val account = "bus_repeat_stop"
        val trip = repeated(account, ahead = 30)
        val single = BusTrips.setDays(account, trip, emptyList())
        assertNull(single.repeatId)
        assertEquals(listOf("08:00"), times(account, 0, 14))
        assertEquals(1, TimedReminders.all(account).size)
        assertEquals(emptyList(), BusTrips.repeats(account))
    }

    @Test
    fun `时刻表没有这班车就不算，停开通知一次，放假不通知`() {
        val account = "bus_repeat_check"
        repeated(account)
        notifying {
            BusTrips.check(account, after(2), emptyList())
            assertEquals(emptyList(), times(account, 2))
            assertEquals(emptyList(), notices(account))

            repeat(2) { BusTrips.check(account, tomorrow, listOf(run("07:00"), run("09:00"))) }
            assertEquals(emptyList(), times(account, 1))
            assertTrue("07:00、09:00" in notices(account).single().text)
            assertEquals(listOf("08:00"), times(account, 3))

            BusTrips.check(account, tomorrow, listOf(run("08:00")))
            assertEquals(listOf("08:00"), times(account, 1))
        }
    }

    private fun notices(account: String) = TimedReminders.all(account).filter { it.id.startsWith("bus_gone:") }

    private fun notifying(block: () -> Unit) {
        val supported = TimedReminders.supported
        TimedReminders.supported = true
        try {
            block()
        } finally {
            TimedReminders.supported = supported
        }
    }

    private fun withHolidays(vararg dates: LocalDate, block: () -> Unit) {
        val old = BusTrips.holidays
        BusTrips.holidays = { dates.toSet() }
        try {
            block()
        } finally {
            BusTrips.holidays = old
        }
    }

    @Test
    fun `后天就查到停开，到前一天才通知，只通知一次`() {
        val account = "bus_repeat_notice"
        repeated(account)
        notifying {
            BusTrips.check(account, after(2), listOf(run("09:00")))
            assertEquals(emptyList(), notices(account))
            repeat(2) { BusTrips.check(account, after(2), listOf(run("09:00")), today = after(1)) }
            assertEquals(1, notices(account).size)
            TimedReminders.remove(account, notices(account).single().id)
            BusTrips.check(account, after(2), listOf(run("09:00")), today = after(1))
            assertEquals(emptyList(), notices(account))
        }
    }

    @Test
    fun `夜里查到的停开早上再通知，赶不上的马上通知`() {
        val account = "bus_repeat_night"
        val night = Instant.fromEpochMilliseconds(at(todayOnCampus(), 23, 30))
        repeated(account)
        val early = BusTrip(tomorrow, run("06:30"))
        BusTrips.put(account, early)
        BusTrips.setDays(account, early, (1..7).toList())
        notifying {
            BusTrips.check(account, tomorrow, listOf(run("09:00")), now = night)
            val found = notices(account).associate { it.until to (it.at to it.immediate) }
            assertEquals(at(tomorrow, 7, 0) to false, found[at(tomorrow, 8, 0)])
            assertEquals(night.toEpochMilliseconds() to true, found[at(tomorrow, 6, 30)])
        }
    }

    @Test
    fun `同一班一天只有一条，单次和重复、重复和重复都合到一起`() {
        val account = "bus_repeat_once"
        val dated = listOf(1, 2, 3).map { BusTrip(after(it), run("08:00").copy(plate = "陕$it"), 30) }
        dated.forEach { BusTrips.put(account, it) }
        BusTrips.setDays(account, dated[0], listOf(after(1), after(2)).map { it.dayOfWeek.isoDayNumber })
        assertEquals(listOf("08:00", "08:00", "08:00"), times(account, 1, 3))
        assertEquals(3, TimedReminders.all(account).count { it.at < at(after(4), 0, 0) })

        BusTrips.setDays(account, dated[2], listOf(after(3).dayOfWeek.isoDayNumber))
        assertEquals(3, BusTrips.repeats(account).single().days.size)
        assertEquals(listOf("08:00", "08:00", "08:00"), times(account, 1, 3))
        assertEquals(listOf(tomorrow), BusTrips.upcoming(account, Clock.System.now()).map { it.date })
    }

    @Test
    fun `改过提醒再改日子，用的是改后的提醒`() {
        val account = "bus_repeat_ahead"
        val opened = BusTrip(tomorrow, run("08:00"), 15)
        BusTrips.put(account, opened)
        BusTrips.setAhead(account, opened, 30)
        val daily = BusTrips.setDays(account, opened, (1..7).toList())
        assertEquals(30, BusTrips.repeats(account).single().aheadMinutes)

        BusTrips.setAhead(account, daily, 45)
        BusTrips.change(account, daily, run("09:00"))
        assertEquals(listOf(45, 45), BusTrips.between(account, after(1), after(2)).map { it.aheadMinutes })
        BusTrips.setDays(account, daily, emptyList())
        assertEquals(listOf(45), BusTrips.all(account).map { it.aheadMinutes })
    }

    @Test
    fun `每周只坐一天的，取消这一天后列出下周那天`() {
        val account = "bus_repeat_next"
        BusTrips.cancel(account, repeated(account, listOf(tomorrow.dayOfWeek.isoDayNumber)))
        assertEquals(listOf(after(8)), BusTrips.upcoming(account, Clock.System.now()).map { it.date })
    }

    @Test
    fun `核对的是当天改坐的那班`() {
        val account = "bus_repeat_changed"
        BusTrips.change(account, repeated(account), run("09:00"))
        notifying {
            BusTrips.check(account, tomorrow, listOf(run("09:00")))
            assertEquals(emptyList(), notices(account))
            assertEquals(listOf("09:00"), times(account, 1))

            BusTrips.check(account, tomorrow, listOf(run("08:00")))
            assertTrue("09:00" in notices(account).single().title)
            assertEquals(emptyList(), times(account, 1))
        }
    }

    @Test
    fun `过去取消的那天不会再冒出来`() {
        val account = "bus_repeat_past"
        // 存的时候会丢掉太久以前的单次，所以直接写一份存了很久的重复
        val repeat = BusRepeat("old", run("08:00"), (1..7).toList(), since = after(-100), off = listOf(after(-60), after(-2)))
        keyValueStore("bus_trips" + AccountContext.suffixFor(account)).putString("repeats", AppJson.encodeToString(listOf(repeat)))
        BusTrips.put(account, BusTrip(tomorrow, run("10:00")))
        assertEquals(listOf("08:00"), times(account, -2, -1))
        assertEquals(listOf("08:00"), times(account, -60, -59))
    }

    @Test
    fun `节假日不提醒、不列出、不通知停开`() {
        val account = "bus_repeat_holiday"
        withHolidays(after(2)) {
            repeated(account, ahead = 30)
            assertEquals(12, TimedReminders.all(account).size)
            notifying { BusTrips.check(account, after(2), listOf(run("09:00")), today = after(1)) }
            assertEquals(emptyList(), notices(account))
        }
    }

    @Test
    fun `提醒时刻已过的不补发`() {
        val account = "bus_trip_late"
        val departs = (Clock.System.now() + 10.minutes).toLocalDateTime(CampusTimeZone)
        BusTrips.put(account, BusTrip(departs.date, run(departs.time.toString().take(5)), 30))
        assertEquals(1, BusTrips.all(account).size)
        assertEquals(emptyList(), TimedReminders.all(account))
    }

    @Test
    fun `旧版本存下的单次能读出`() {
        val account = "bus_trip_old"
        val saved = """[{"date":"$tomorrow","run":{"lineName":"1号线(思源-创新港)","time":"08:00","category":"创新港班车","seats":45,"usedSeats":30,"plate":"陕A","from":"思源","to":"创新港","stops":[]},"aheadMinutes":30}]"""
        keyValueStore("bus_trips" + AccountContext.suffixFor(account)).putString("items", saved)
        assertEquals(listOf("08:00"), times(account, 1))
        assertEquals(listOf<Int?>(30), BusTrips.all(account).map { it.aheadMinutes })
    }

    @Test
    fun `停开通知在班次恢复、当天取消或改坐、停止重复后撤掉`() {
        val undo = listOf<(String, BusTrip) -> Unit>(
            { account, _ -> BusTrips.check(account, tomorrow, listOf(run("08:00"))) },
            { account, trip -> BusTrips.change(account, trip, run("09:00")) },
            { account, trip -> BusTrips.setDays(account, trip, listOf(after(2).dayOfWeek.isoDayNumber)) },
            { account, trip -> BusTrips.setDays(account, trip, emptyList()) },
        )
        notifying {
            undo.forEachIndexed { index, act ->
                val account = "bus_repeat_undo_$index"
                val trip = repeated(account)
                BusTrips.check(account, tomorrow, listOf(run("09:00")))
                assertEquals(1, notices(account).size)
                act(account, trip)
                assertEquals(emptyList(), notices(account), "第 $index 种")
                assertEquals(emptyList(), BusTrips.repeats(account).flatMap { it.noticed })
            }
        }
    }

    @Test
    fun `单次换成当天已在重复的那班，返回的是重复那条`() {
        val account = "bus_trip_into_repeat"
        val id = repeated(account).repeatId
        val single = BusTrip(tomorrow, run("09:00"))
        BusTrips.put(account, single)
        assertEquals(id, BusTrips.change(account, single, run("08:00")).repeatId)
        assertEquals(listOf("08:00"), times(account, 1))
    }

    @Test
    fun `节假日单独留下的那天，取消后能再加回来`() {
        val account = "bus_repeat_holiday_kept"
        withHolidays(tomorrow) {
            BusTrips.cancel(account, repeated(account))
            assertEquals(emptyList(), times(account, 1))
            BusTrips.put(account, BusTrip(tomorrow, run("08:00")))
            assertEquals(listOf("08:00"), times(account, 1))
        }
    }

    @Test
    fun `并入没设提醒的重复时，沿用单次的提醒`() {
        val account = "bus_repeat_merge_ahead"
        repeated(account, listOf(tomorrow.dayOfWeek.isoDayNumber))
        val single = BusTrip(after(2), run("08:00"), 30)
        BusTrips.put(account, single)
        BusTrips.setDays(account, single, listOf(after(2).dayOfWeek.isoDayNumber))
        assertEquals(30, BusTrips.repeats(account).single().aheadMinutes)
    }
}
