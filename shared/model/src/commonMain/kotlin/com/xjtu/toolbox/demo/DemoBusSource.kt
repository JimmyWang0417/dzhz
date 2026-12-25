package com.xjtu.toolbox.demo

import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.bus.BusStop
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

object DemoBusSource : BusSource, com.xjtu.toolbox.cache.DemoData {
    override suspend fun runs(date: LocalDate): List<BusRun> {
        val demand = date.dayOfWeek.ordinal
        val outbound = run("1号线", "创新港班车", 45, 30 + demand, listOf(
            BusStop("思源南广场", "07:10", "东侧校车停靠点"),
            BusStop("阳光小区", "07:30", "西门对面"),
            BusStop("创新港涵英楼", "08:10"),
        ))
        val inbound = run("1号线返程", "创新港班车", 45, 45, listOf(
            BusStop("创新港涵英楼", "17:30"),
            BusStop("阳光小区", "18:10"),
            BusStop("思源南广场", "18:30"),
        ))
        val evening = run("创新港直达", "创新港班车", 45, 38 + demand, listOf(
            BusStop("思源南广场", "19:00"),
            BusStop("创新港涵英楼", "19:55"),
        ))
        if (date.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) return listOf(inbound, evening)
        val shuttle = run("雁塔至兴庆", "兴庆班车", 30, 14 + demand, listOf(
            BusStop("医学行政楼", "12:20"),
            BusStop("思源中心", "12:45"),
        ))
        return listOf(outbound, shuttle, inbound, evening)
    }

    private fun run(line: String, category: String, seats: Int, usedSeats: Int, stops: List<BusStop>) = BusRun(
        lineName = line,
        time = checkNotNull(stops.first().time),
        category = category,
        seats = seats,
        usedSeats = usedSeats,
        plate = "",
        from = stops.first().name,
        to = stops.last().name,
        stops = stops,
    )
}
