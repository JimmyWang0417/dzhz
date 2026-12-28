package com.xjtu.toolbox.bus

import com.xjtu.toolbox.notification.TimedReminder
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable

/** 桌面卡片只看哪些车：和校车页的搜索、分类是同一套。都空着就是全部。 */
@Serializable
data class BusCardFilter(val query: String = "", val category: String? = null) {
    val isEmpty: Boolean get() = query.isBlank() && category == null
    val label: String get() = listOfNotNull(category?.removeSuffix("班车"), query.trim().ifEmpty { null }).joinToString(" ")

    /** 有几天上游不给分类，校车页拿线路名顶上，这里也认。 */
    fun pick(runs: List<BusRun>): List<BusRun> = BusRules.search(runs, query).filter { category == null || it.category == category || it.lineName == category }
}

/** 桌面校车卡片的数据：选中的筛选，和当天的时刻表。时刻表对谁都一样，不分账号。 */
object BusCardStore {
    private const val FILTER = "filter"
    private const val DAY = "day"
    private val store by lazy { keyValueStore("bus_card") }

    @Serializable
    private data class Day(val date: String, val runs: List<BusRun>)

    var filter: BusCardFilter
        get() = store.getString(FILTER)?.let { runCatching { AppJson.decodeFromString<BusCardFilter>(it) }.getOrNull() } ?: BusCardFilter()
        set(value) = store.putString(FILTER, if (value.isEmpty) null else AppJson.encodeToString(value))

    /** [date] 这天的时刻表；没存过返回 null，空列表是这天没有车。 */
    fun runs(date: LocalDate): List<BusRun>? = store.getString(DAY)
        ?.let { runCatching { AppJson.decodeFromString<Day>(it) }.getOrNull() }?.takeIf { it.date == date.toString() }?.runs

    /** 只留一天的；余座过一会儿就不准了，不存。 */
    fun save(date: LocalDate, runs: List<BusRun>) =
        store.putString(DAY, AppJson.encodeToString(Day(date.toString(), runs.map { it.copy(seats = 0, usedSeats = 0) })))
}

/** 发车前提醒一次。 */
object BusReminders {
    const val AHEAD_MINUTES = 15

    fun idOf(date: LocalDate, run: BusRun) = "bus:${date}_${run.time}_${run.lineName}_${run.plate}"

    /** [run] 这班车的提醒；发车时间认不出来是 null。 */
    fun of(date: LocalDate, run: BusRun): TimedReminder? {
        val time = runCatching { LocalTime.parse(run.time) }.getOrNull() ?: return null
        val departs = LocalDateTime(date, time).toInstant(CampusTimeZone).toEpochMilliseconds()
        return TimedReminder(
            id = idOf(date, run), title = "${run.time} ${BusRules.shortLineName(run.lineName)}快发车了",
            text = "${run.from} → ${run.to}", at = departs - AHEAD_MINUTES * 60_000L, until = departs, route = "campus_bus",
        )
    }
}
