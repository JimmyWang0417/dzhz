package com.xjtu.toolbox.home

import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.DiscussionQuery
import com.xjtu.toolbox.community.DiscussionSort
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.RoomInfo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.termreport.TermReportEnv
import com.xjtu.toolbox.termreport.TermReportStore
import com.xjtu.toolbox.termreport.YearReportSchedule
import com.xjtu.toolbox.termreport.YearReportStore
import com.xjtu.toolbox.termreport.termStatus
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.datetime.number

private const val MINUTE_MS = 60_000L
private const val DAY_MS = 24 * 60 * MINUTE_MS

/** 卡片明细最多给几条：最大的卡放得下这么多，小卡能放几条画几条。 */
internal const val HOME_TILE_LINES = 8

/** 不用登录学校的来源。通知由各端自己登记：抓取连着系统通知和小组件，各端不同。 */
fun publicHomeSources(
    bus: BusSource,
    yellowPages: YellowPageSource,
    calendar: SchoolCalendarSource,
    rooms: EmptyRoomSource,
    reports: TermReportEnv,
): List<HomeStatSource> = listOf(
    HomeStatSource(AppRoute.EmptyRoom, 10 * MINUTE_MS) { freeRooms(rooms) },
    HomeStatSource(AppRoute.CampusBus, 10 * MINUTE_MS) { nextBus(bus) },
    // 取回来的整份目录存在缓存里，卡片直接读它
    HomeStatSource(AppRoute.YellowPage, 7 * DAY_MS) { yellowPages.getData(); HomeStat() },
    HomeStatSource(AppRoute.SchoolCalendar, DAY_MS) { schoolCalendar(calendar) },
    HomeStatSource(AppRoute.TermReport, DAY_MS) { termReport(reports) },
    HomeStatSource(AppRoute.Community, 30 * MINUTE_MS) { latestPosts() },
)

/** 今天的下一班；末班也发走了就没有。 */
private suspend fun nextBus(bus: BusSource): HomeStat? {
    val now = nowOnCampus()
    fun minutes(run: BusRun) = (run.time.substringBefore(':').toIntOrNull() ?: 0) * 60 + (run.time.substringAfter(':', "0").toIntOrNull() ?: 0)
    val next = bus.runs(now.date).filter { minutes(it) >= now.hour * 60 + now.minute }.minByOrNull(::minutes) ?: return null
    return HomeStat(next.time, DataStrings.current.homeBusNextDetail(next.from, next.to, next.seatsLeft))
}

private suspend fun schoolCalendar(calendar: SchoolCalendarSource): HomeStat? {
    val strings = DataStrings.current
    val today = todayOnCampus()
    val terms = calendar.terms()
    val term = terms.firstOrNull { it.currentWeek(today) > 0 } ?: terms.firstOrNull { it.startDate > today } ?: return null
    val events = term.events.filter { it.endDate >= today }.sortedBy { it.startDate }.take(HOME_TILE_LINES)
    return HomeStat(
        term.currentWeek(today).takeIf { it > 0 }?.let { strings.homeWeekLabel(it) } ?: strings.homeTermNotStarted,
        term.termName,
        events.map { HomeLine("${it.startDate.month.number}/${it.startDate.day} · ${it.name}") },
    )
}

/** 年度手账没看过就先亮它，揭晓前一个月倒数；其余时候说学期手账。刚结束的学期还没生成时写「已就绪」，进了新学期也照样提醒。 */
private suspend fun termReport(env: TermReportEnv): HomeStat {
    val strings = DataStrings.current
    val year = YearReportSchedule.availableYear()
    if (year >= FIRST_YEAR_REPORT && year !in YearReportStore.years(env)) return HomeStat(strings.homeAnnualReport, strings.homeYearLabel(year))
    val today = todayOnCampus()
    val left = (YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
    if (today.year >= FIRST_YEAR_REPORT && left in 1..30) {
        return HomeStat(if (left == 1) strings.homeRevealTomorrow else strings.homeRevealInDays(left), strings.homeAnnualReportYear(today.year))
    }
    val status = termStatus()
    val ended = status.ended ?: return status.current?.let { (term, week) ->
        HomeStat(strings.homeWeekProgress(week, term.weeks), strings.homeRevealAfterTerm)
    } ?: HomeStat(strings.homeNotReadyYet, strings.homeGeneratedAfterTerm)
    return HomeStat(if (ended.code in TermReportStore.codes(env)) strings.homeReportReviewable else strings.homeReportReady, ended.name)
}

private const val FIRST_YEAR_REPORT = 2026

/** 没登录 GitHub 时没有。 */
private suspend fun latestPosts(): HomeStat? {
    val strings = DataStrings.current
    val session = SecureGithubSession.get()
    if (session.login.value == null) return null
    val posts = session.repository.list(CommunityRepo.OWNER, CommunityRepo.NAME, null, DiscussionQuery(sort = DiscussionSort.CREATED))
        .getOrThrow().items.sortedByDescending { it.createdAt }.take(HOME_TILE_LINES)
    val first = posts.firstOrNull() ?: return null
    return HomeStat(first.title, strings.homeCommunityLatest, posts.map {
        HomeLine(
            it.title, "app:${AppRoute.CommunityPost(it.number).id}",
            listOfNotNull(it.author, strings.homeCommunityReplies(it.comments)).joinToString(" · "), badge = "${it.comments}",
        )
    })
}

/**
 * 此刻（当前或下一节）空着的教室，用户在空教室页常看的楼排前面。只读公开的当天教室表，
 * 表本身当天只下一次。晚上最后一节之后没有。
 */
private suspend fun freeRooms(source: EmptyRoomSource): HomeStat? {
    val now = nowOnCampus()
    val minute = now.hour * 60 + now.minute
    val section = XjtuTime.getAllTimes().firstOrNull { (_, time) -> time.end.hour * 60 + time.end.minute > minute }?.first ?: return null
    val choices = keyValueStore("empty_room")
    val campus = (choices.getString("empty_room_last_campus") ?: UsualCampus.of().campus).takeIf { it in CAMPUS_BUILDINGS } ?: UsualCampus.DEFAULT
    val rooms = source.rooms(
        campus, CAMPUS_BUILDINGS[campus].orEmpty().toSet(), source.availableDates().first(), direct = false, force = false,
    ) { _, _ -> }
    val free = rooms.filter { it.status.getOrNull(section - 1) == 0 }
    if (free.isEmpty()) return null
    val usual = choices.getString("empty_room_last_buildings_$campus").orEmpty().split('|').filter { it.isNotBlank() }
    fun freeUntil(room: RoomInfo) = (section..room.status.size).takeWhile { room.status[it - 1] == 0 }.last()
    val picks = free.sortedWith(
        compareByDescending<RoomInfo> { room -> usual.any { room.name.startsWith(it) } }.thenByDescending(::freeUntil).thenBy { it.name },
    ).take(HOME_TILE_LINES)
    val strings = DataStrings.current
    return HomeStat(
        strings.homeEmptyRoomCount(free.size),
        strings.homeEmptyRoomSection(campus.removeSuffix("校区"), section), // l10n-ignore
        picks.map { HomeLine(it.name, "app:${AppRoute.EmptyRoom.id}", strings.homeEmptyRoomUntil(freeUntil(it))) },
    )
}
