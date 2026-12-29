package com.xjtu.toolbox.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeScheduleStats
import com.xjtu.toolbox.jiaocai.JiaocaiBook
import com.xjtu.toolbox.jiaocai.JiaocaiSource
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks
import com.xjtu.toolbox.jiaocai.toJiaocaiTermTextbooks
import com.xjtu.toolbox.jwapp.CjcxScore
import com.xjtu.toolbox.jwapp.JwxtScoreSupplement
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.score.formatTwoDecimals
import com.xjtu.toolbox.schedule.LocalUseSavedCourseColors
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import com.xjtu.toolbox.ui.components.LocalReportToPidaiEnabled

val DEMO_UNAVAILABLE: String get() = CoreStrings.current.demoUnavailable

private val demoRoutes = setOf<AppRoute>(
    AppRoute.Main, AppRoute.Schedule, AppRoute.JwappScore, AppRoute.CampusCard,
    AppRoute.Attendance, AppRoute.SchoolCourse, AppRoute.Jiaocai, AppRoute.Accounts, AppRoute.Settings,
    AppRoute.StudentInfo, AppRoute.Agent, AppRoute.Notification, AppRoute.Tips, AppRoute.Feedback, AppRoute.Zyxf,
    AppRoute.Library, AppRoute.SchoolCalendar, AppRoute.CampusBus, AppRoute.EmptyRoom, AppRoute.DegreeProgress,
)

fun AppRoute.isAvailableInDemo(): Boolean = this in demoRoutes || this is AppRoute.Lms || this is AppRoute.NoticeDetail || this is AppRoute.CampusMap

class DemoTextbooks(private val host: DemoScheduleHost) : JiaocaiSource, JiaocaiTermTextbooks {
    private suspend fun books() = checkNotNull(host.session.source).textbooks(host.student.studentId)

    override suspend fun currentTerm() = books().toJiaocaiTermTextbooks()

    override suspend fun search(keyword: String) = books().filter {
        it.textbookName.contains(keyword, true) || it.courseName.contains(keyword, true) || it.author.contains(keyword, true)
    }.map { JiaocaiBook(id = it.courseCode, title = it.textbookName, author = it.author, summary = it.courseName) }

    override suspend fun fetchSsno(book: JiaocaiBook): String? {
        showBriefMessage(DEMO_UNAVAILABLE)
        return null
    }
}

class DemoScoreSupplement(private val student: DemoStudent) : JwxtScoreSupplement {
    override suspend fun preciseScores(): List<CjcxScore> = emptyList()
    override suspend fun reportedGrades() = student.gradeReport()
}

fun DemoScheduleHost.homeStats(today: LocalDate = todayOnCampus()): Map<String, HomeStat> {
    val term = schoolCalendar.currentTerm
    val stats = HomeScheduleStats.of(cache(student.studentId), term.id, today, rememberCourseNames).toMutableMap()
    val strings = CoreStrings.current
    val week = term.currentWeek(today)
    if (week > 0) stats[AppRoute.SchoolCalendar.id] = HomeStat(strings.demoWeekLabel(week), strings.demoTermLabel(term.id))
    else stats.remove(AppRoute.SchoolCalendar.id)
    stats[AppRoute.CampusCard.id] = HomeStat("¥${formatTwoDecimals(student.cardInfo.balance)}")
    // 和真实账号一样只报座位预约；没有预约就不出这张卡（不编「在借」，#949）
    val booking = library.bookingInfo()
    if (booking != null) {
        val seat = booking.seatId.orEmpty()
        val label = if (seat.isEmpty()) strings.demoBooked else strings.demoSeatBooked(seat)
        stats[AppRoute.Library.id] = HomeStat(label, booking.area)
    } else stats.remove(AppRoute.Library.id)
    return stats
}

suspend fun DemoScheduleHost.nextUp(now: LocalDateTime) = currentSchedule().let { schedule ->
    val custom = customCourses.getByTerm(login.accountId, schedule.term).map { it.toCourseItem() }
    HomeHero.find(schedule.courses + custom, schedule.start, now = now, route = AppRoute.Schedule)
}

/** Keep sample view models and snapshots out of a real account's application scope. */
@Composable
fun AccountPageScope(session: Any?, demo: Boolean, content: @Composable () -> Unit) = key(session) {
    val owner = remember(session) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    if (demo) {
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides owner,
            LocalReportToPidaiEnabled provides false,
            LocalUseSavedCourseColors provides false,
            content = content,
        )
    } else {
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
    }
}

fun demoTipRouteIds(): Set<String> = demoRoutes.mapTo(mutableSetOf(AppRoute.Lms().id)) { it.id }
