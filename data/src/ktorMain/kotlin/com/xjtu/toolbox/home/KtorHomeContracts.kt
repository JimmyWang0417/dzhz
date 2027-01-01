package com.xjtu.toolbox.home

import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.RoomInfo
import com.xjtu.toolbox.lms.withLmsDue
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeWatchResult
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.yellowpage.YellowPageData
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

/** 首页摘要的带有效期快照。 */
data class CachedHomeStat(val stat: HomeStat, val validThrough: Long) {
    companion object {
        fun throughCampusDay(stat: HomeStat, now: Long): CachedHomeStat {
            val tomorrow = LocalDateTime(campusDateTimeOf(now).date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
            return CachedHomeStat(stat, campusEpochMsOf(tomorrow) - 1)
        }
    }
}

/** 功能页把最近一次取得的摘要写入账号绑定的缓存，供首页及手账复用。 */
object MobileHomeSummaries {
    private const val PUSHED_PREFIX = "home_stat_"
    const val PUSHED_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    fun summaryKey(routeId: String): String = PUSHED_PREFIX + routeId

    fun read(cache: ScheduleCacheStore, routeId: String): HomeStat? =
        cache.readAs<HomeStat>(summaryKey(routeId), PUSHED_TTL_MS)?.withLmsDue()

    fun push(cache: ScheduleCacheStore, route: AppRoute, stat: HomeStat) {
        cache.writeAs(summaryKey(route.id), stat)
    }

    fun push(
        cache: ScheduleCacheStore,
        route: AppRoute,
        value: String,
        detail: String? = null,
        lines: List<HomeLine> = emptyList(),
        count: Int? = null,
    ) {
        push(cache, route, HomeStat(value = value, detail = detail, lines = lines, count = count))
    }
}

/** 公开卡片与详情页共用的数据源封装。 */
class PublicHomeCards(
    private val now: () -> LocalDateTime = { nowOnCampus() },
    private val roomPrefs: () -> KeyValueStore = { keyValueStore("empty_room") },
) {
    companion object {
        const val TILE_LINES = 8

        internal fun yellowPageLines(data: YellowPageData): List<HomeLine> {
            val common = listOf("保卫处", "校医院", "教务处", "学生处", "后勤") // l10n-ignore — 校方机构或校区名称
            val picks = common.mapNotNull { name ->
                data.departments.firstOrNull { name in it.name && it.phoneItems.isNotEmpty() }
            }.distinct().ifEmpty { data.departments.filter { it.phoneItems.isNotEmpty() }.take(4) }
            return picks.map { department ->
                val number = department.phoneItems.first()
                HomeLine(department.name, "tel:" + department.dialNumber(number), number)
            }
        }
    }

    suspend fun notices(
        enabled: Boolean,
        cached: () -> List<String>,
        refresh: suspend () -> NoticeWatchResult,
    ): HomeStat? {
        if (!enabled) {
            val titles = cached()
            return HomeStat(titles.firstOrNull()?.take(16) ?: return null, titles.getOrNull(1)?.take(16))
        }
        val result = refresh()
        val top = result.newestTitle ?: result.titles.firstOrNull() ?: return null
        return HomeStat(top.take(16), result.titles.getOrNull(1)?.take(16) ?: DataStrings.current.ktorHomeNoticesFeaturedFallback)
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
        return HomeStat(next.time, DataStrings.current.ktorHomeBusDetail(next.from, next.to, next.seatsLeft))
    }

    suspend fun calendar(source: SchoolCalendarSource): HomeStat? {
        val terms = source.terms()
        val today = now().date
        val term = terms.firstOrNull { it.currentWeek(today) > 0 } ?: terms.firstOrNull { it.startDate > today }
            ?: return null
        val events = term.events.filter { it.endDate >= today }.sortedBy { it.startDate }.take(TILE_LINES)
        return HomeStat(
            term.currentWeek(today).takeIf { it > 0 }?.let { CoreStrings.current.demoWeekLabel(it) } ?: DataStrings.current.ktorHomeCalendarNotStarted,
            term.termName,
            events.map { HomeLine("${it.startDate.monthNumber}/${it.startDate.dayOfMonth} · ${it.name}") },
        )
    }

    suspend fun yellowPage(source: YellowPageSource): HomeStat {
        val data = source.getData()
        return HomeStat(DataStrings.current.ktorHomeYellowPageCount(data.departments.size), DataStrings.current.ktorHomeYellowPageDetail, yellowPageLines(data))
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
        val picks = free.sortedWith(
            compareByDescending<RoomInfo> { r -> favorites.any { r.name.startsWith(it) && it.isNotBlank() } }
                .thenByDescending { freeUntil(it) }.thenBy { it.name },
        ).take(TILE_LINES)
        return HomeStat(
            DataStrings.current.ktorHomeEmptyRoomCount(free.size),
            "${campus.removeSuffix("校区")} · 第${section}节", // l10n-ignore — 校方机构或校区名称
            picks.map { r -> HomeLine(r.name, "app:${AppRoute.EmptyRoom.id}", DataStrings.current.ktorHomeEmptyRoomFreeUntil(freeUntil(r))) },
        )
    }
}

/** 公共首页数据源组合。 */
internal class PublicHomeFeeds(
    val notices: suspend (PublicHomeCards) -> HomeStat?,
    val bus: BusSource,
    val calendar: SchoolCalendarSource,
    val yellowPage: YellowPageSource,
    val rooms: EmptyRoomSource,
)
