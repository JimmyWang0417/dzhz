package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibraryCountdownRules
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.weekdayXingqiZh
import com.xjtu.toolbox.util.withXianAreaCode
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageData
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number

/** 存在本机、各端存法不同的内容，按账号一份。全都只读磁盘，不联网。 */
interface HomeLocalData {
    val accountId: String?
    val cache: ScheduleCacheStore

    /** 校园卡的余额和近期流水；没查过是 null。 */
    fun card(): HomeCardMoney?

    /** 最近一次查到的座位。 */
    fun seat(): LibrarySeatFact?

    fun seatTimer(): LibraryBookingTimer?

    /** 所选来源的最近几条通知。 */
    fun notices(): List<NoticeCard.Entry> = emptyList()

    /** 教材书架；没有书架的端是 null。 */
    suspend fun shelf(): HomeShelf? = null

    suspend fun agenda(): TermAgenda?

    fun holidays(): Map<LocalDate, String>
}

class HomeCardMoney(val balance: Double, val transactions: List<Transaction>)

/** [count] 是书架上一共几本，[books] 是最近读的几本。 */
class HomeShelf(val count: Int, val books: List<Book>) {
    /** [lastPage] 从 0 开始，0 是还没开始读。 */
    class Book(val title: String, val lastPage: Int, val pages: Int)
}

/** 黄页格优先列这几处的电话。 */
private val COMMON_OFFICES = listOf("保卫处", "校医院", "教务处", "学生处", "后勤") // l10n-ignore

/**
 * 首页各格此刻的内容，键是 [AppRoute.id]。全部来自本机，没有内容的格子不在里面。
 * [failureNotices] 为 false 时不带「同步失败」「需要短信验证」这类说明，只看有没有真内容。
 */
suspend fun collectHomeStats(
    local: HomeLocalData,
    store: HomeStatStore,
    failureNotices: Boolean = true,
): Map<String, HomeStat> = withContext(Dispatchers.IO) {
    val strings = DataStrings.current
    val cache = local.cache
    val now = nowOnCampus()
    val out = LinkedHashMap<String, HomeStat>()

    fun lines(key: String, value: String, detail: String?, lines: List<HomeLine>) {
        if (lines.isNotEmpty()) out[key] = (out[key] ?: HomeStat(value, detail)).copy(lines = lines)
    }

    for (id in HomeStatRoutes.SUMMARIES) store.read(id, failureNotices)?.let { out[id] = it }
    section { seatHomeStat(local.seat(), local.seatTimer())?.let { out[AppRoute.Library.id] = it } }
    section { local.card()?.let { out[AppRoute.CampusCard.id] = MobileHomeSummary.cardStat(it.balance, it.transactions) } }
    section { out += HomeScheduleStats.of(cache, ScheduleCache.readCurrentTerm(cache), now.date) }
    section { noticeHomeStat(local.notices().take(4), now.date)?.let { out[AppRoute.Notification.id] = it } }
    section {
        val shelf = local.shelf() ?: return@section
        lines(
            AppRoute.Jiaocai.id, strings.homeBookshelfCount(shelf.count), strings.homeBookshelfLabel,
            shelf.books.map { book ->
                HomeLine(book.title + if (book.pages > 0 && book.lastPage > 0) strings.homeBookshelfProgress(book.lastPage + 1, book.pages) else "")
            },
        )
    }
    section {
        val offices = cache.readStaleAs<YellowPageData>(YellowPageApi.CACHE_KEY)?.departments.orEmpty().filter { it.phoneItems.isNotEmpty() }
        val picks = COMMON_OFFICES.mapNotNull { name -> offices.firstOrNull { name in it.name } }.distinct().ifEmpty { offices.take(4) }
        lines(AppRoute.YellowPage.id, "", null, picks.map {
            val phone = it.phoneItems.first()
            HomeLine(it.name, "tel:" + it.dialNumber(phone), phone.withXianAreaCode())
        })
    }
    section {
        val games = GameStore.recentRoutes().mapNotNull { id -> GameStore.titles[id]?.let { HomeLine(it, "app:$id", GameStore.summary(id)) } }
        games.firstOrNull()?.let { out[AppRoute.Games.id] = HomeStat(strings.homeGamesContinue(it.text), strings.homeGamesRecent, games) }
    }
    section {
        val agenda = local.agenda()
        out[AppRoute.SchoolCalendar.id] = calendarHomeStat(out[AppRoute.SchoolCalendar.id], agenda?.weekOf(now.date), local.holidays(), now.date)
        if (agenda?.start != null) HomeScheduleStats.withToday(out[AppRoute.Schedule.id], agenda, now)?.let { out[AppRoute.Schedule.id] = it }
    }
    // 用户一完成验证，说明马上撤掉，不等下一轮刷新
    if (failureNotices && CasGate.needsVerification(local.accountId)) {
        HomeStatRoutes.SCHOOL.filter(store::isVerificationPending).forEach { out[it.id] = verificationHomeStat(out[it.id]) }
    }
    out
}

/** 一格读坏了不连累其他格。 */
private inline fun section(read: () -> Unit) {
    try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
    }
}

/** 座位号，下面是区域和倒计时。昨天查到的预约不算。 */
fun seatHomeStat(
    seat: LibrarySeatFact?,
    timer: LibraryBookingTimer?,
    now: Long = Clock.System.now().toEpochMilliseconds(),
): HomeStat? {
    if (seat == null || !seat.active || campusDateTimeOf(seat.at).date != campusDateTimeOf(now).date) return null
    val countdown = timer?.takeIf { it.seatId == seat.seat }?.let { LibraryCountdownRules.summaryText(it, now) }
    val detail = listOf(seat.area, countdown ?: seat.status).filter { it.isNotBlank() }.joinToString(" · ")
    return HomeStat(seat.seat, detail.ifBlank { null })
}

/** 大字和第一条明细是同一句，大卡据此只画一遍。来源写在说明里，不占标题的宽度；窄卡不写。 */
private fun noticeHomeStat(notices: List<NoticeCard.Entry>, today: LocalDate): HomeStat? {
    val newest = notices.firstOrNull() ?: return null
    val lines = notices.map { HomeLine(it.shortTitle(today), it.link, it.labelledSource?.displayName, badge = "") }
    val source = newest.source?.takeIf { newest.labelledSource == null }?.displayName
    return HomeStat(lines.first().text, source ?: DataStrings.current.homeNoticeLatestSelected, lines)
}

/** [week] 是本机课表算出的教学周，比校历页存的准；校历没列事项时列最近三个假期。 */
private fun calendarHomeStat(saved: HomeStat?, week: Int?, holidays: Map<LocalDate, String>, today: LocalDate): HomeStat {
    val strings = DataStrings.current
    val weekLabel = week?.takeIf { it > 0 }?.let { strings.homeWeekLabel(it) }
    val date = strings.homeMonthDay(today.month.number, today.day)
    val stat = saved?.copy(value = weekLabel ?: saved.value)
        ?: HomeStat(weekLabel ?: date, date + " · " + weekdayXingqiZh(today.dayOfWeek.isoDayNumber))
    if (stat.lines.isNotEmpty()) return stat
    // 假期表逐日展开，只取每段的第一天
    val starts = holidays.keys.sorted().filter { it > today && holidays[it.minus(1, DateTimeUnit.DAY)] != holidays[it] }.take(3)
    return stat.copy(lines = starts.map {
        HomeLine(strings.homeHolidayCountdown(holidays[it].orEmpty(), it.month.number, it.day, (it.toEpochDays() - today.toEpochDays()).toInt()))
    })
}
