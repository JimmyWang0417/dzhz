package com.xjtu.toolbox.bus

import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.schedule.CalendarEventOrigin
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus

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
        BusTrips.remove(account, trip.id)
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
}
