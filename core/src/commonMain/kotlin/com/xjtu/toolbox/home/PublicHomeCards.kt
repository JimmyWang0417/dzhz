package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.RoomInfo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.withXianAreaCode
import com.xjtu.toolbox.yellowpage.YellowPageData
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.datetime.LocalDateTime

/** 公开卡片与详情页使用相同的数据源。时间和楼栋偏好均按校园口径读取。 */
class PublicHomeCards(
    private val now: () -> LocalDateTime = { nowOnCampus() },
    private val roomPrefs: () -> KeyValueStore = { keyValueStore("empty_room") },
) {
    companion object {
        const val TILE_LINES = 8
        const val ROOM_MS = 10 * 60 * 1000L
        const val BUS_MS = 10 * 60 * 1000L
        const val CALENDAR_MS = 24 * 60 * 60 * 1000L
        const val YELLOW_PAGE_MS = 7 * CALENDAR_MS

        /** 公开响应和本地缓存共用常用机构顺序与拨号规则。 */
        internal fun yellowPageLines(data: YellowPageData): List<HomeLine> {
            val common = listOf("保卫处", "校医院", "教务处", "学生处", "后勤") // l10n-ignore — 校方机构或校区名称
            val picks = common.mapNotNull { name ->
                data.departments.firstOrNull { name in it.name && it.phoneItems.isNotEmpty() }
            }.distinct().ifEmpty { data.departments.filter { it.phoneItems.isNotEmpty() }.take(4) }
            return picks.map { department ->
                val number = department.phoneItems.first()
                HomeLine(department.name, "tel:" + department.dialNumber(number), number.withXianAreaCode())
            }
        }
    }

    suspend fun notices(
        enabled: Boolean,
        cached: () -> List<String>,
        refresh: suspend () -> com.xjtu.toolbox.notification.NoticeWatchResult,
    ): HomeStat? {
        if (!enabled) {
            val titles = cached()
            return HomeStat(titles.firstOrNull()?.take(16) ?: return null, titles.getOrNull(1)?.take(16))
        }
        val result = refresh()
        val top = result.newestTitle ?: result.titles.firstOrNull() ?: return null
        return HomeStat(top.take(16), result.titles.getOrNull(1)?.take(16) ?: CoreStrings.current.homeNoticeLatestSelected)
    }

    suspend fun bus(source: BusSource): HomeStat? {
        val runs = source.runs(now().date)
        val time = now()
        val nowMinutes = time.hour * 60 + time.minute
        fun minutes(run: BusRun): Int {
            val h = run.time.substringBefore(':').toIntOrNull() ?: 0
            val m = run.time.substringAfter(':', "0").toIntOrNull() ?: 0
            return h * 60 + m
        }
        val next = runs.filter { minutes(it) >= nowMinutes }.minByOrNull(::minutes)
            ?: runs.minByOrNull(::minutes)
            ?: return null
        return HomeStat(next.time, CoreStrings.current.homeBusNextDetail(next.from, next.to, next.seatsLeft))
    }

    suspend fun calendar(source: SchoolCalendarSource): HomeStat? {
        val terms = source.terms()
        val today = now().date
        val term = terms.firstOrNull { it.currentWeek(today) > 0 } ?: terms.firstOrNull { it.startDate > today }
            ?: return null
        val events = term.events.filter { it.endDate >= today }.sortedBy { it.startDate }.take(TILE_LINES)
        return HomeStat(term.currentWeek(today).takeIf { it > 0 }?.let { CoreStrings.current.demoWeekLabel(it) } ?: CoreStrings.current.homeTermNotStarted, term.termName,
            events.map { HomeLine("${it.startDate.monthNumber}/${it.startDate.dayOfMonth} · ${it.name}") })
    }

    suspend fun yellowPage(source: YellowPageSource): HomeStat {
        val data = source.getData()
        return HomeStat(CoreStrings.current.homeDeptCount(data.departments.size), CoreStrings.current.homeCommonPhones, yellowPageLines(data))
    }

    suspend fun emptyRoom(source: EmptyRoomSource): HomeStat? {
        val now = now()
        val minute = now.hour * 60 + now.minute
        val section = XjtuTime.getAllTimes()
            .firstOrNull { (_, t) -> t.end.hour * 60 + t.end.minute > minute }?.first ?: return null
        val prefs = roomPrefs()
        val campus = prefs.getString("empty_room_last_campus")?.takeIf { it in CAMPUS_BUILDINGS }
            ?: "兴庆校区" // l10n-ignore — 校方机构或校区名称
        val buildings = CAMPUS_BUILDINGS[campus].orEmpty()
        val rooms = source.rooms(campus, buildings.toSet(), now.date.toString(), false, false) { _, _ -> }
        val free = rooms.filter { it.status.getOrNull(section - 1) == 0 }
        if (free.isEmpty()) return null
        val favorites = prefs.getString("empty_room_last_buildings_$campus").orEmpty().split('|')
        fun freeUntil(room: RoomInfo): Int =
            (section..room.status.size).takeWhile { room.status[it - 1] == 0 }.lastOrNull() ?: section
        val picks = free.sortedWith(compareByDescending<RoomInfo> { r -> favorites.any { r.name.startsWith(it) && it.isNotBlank() } }
            .thenByDescending { freeUntil(it) }.thenBy { it.name }).take(TILE_LINES)
        // 大字是空着的间数，明细列具体教室：卡片多大都有一个一眼能读的数
        return HomeStat(
            CoreStrings.current.homeEmptyRoomCount(free.size),
            CoreStrings.current.homeEmptyRoomSection(campus.removeSuffix("校区"), section), // l10n-ignore — 校方机构或校区名称
            picks.map { r -> HomeLine(r.name, "app:${AppRoute.EmptyRoom.id}", CoreStrings.current.homeEmptyRoomUntil(freeUntil(r))) },
        )
    }
}
