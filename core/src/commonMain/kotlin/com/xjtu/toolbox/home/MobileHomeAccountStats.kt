package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.degree.DegreeHomeData
import com.xjtu.toolbox.degree.DegreeRaw
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.SeatLayout
import com.xjtu.toolbox.library.SeatOccupancy
import com.xjtu.toolbox.library.hintText
import com.xjtu.toolbox.library.suggestSeat
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** 校方的本周统计已经确定教学周边界，直接使用返回的应到记录。 */
fun attendanceHomeStat(stats: List<CourseAttendanceStat>): HomeStat {
    if (stats.isEmpty()) return HomeStat(CoreStrings.current.homeAttNoneWeek, CoreStrings.current.homeAttNoStats)
    val total = stats.sumOf { it.total }
    if (total == 0) return HomeStat(CoreStrings.current.homeAttNoneWeek, CoreStrings.current.homeAttNoRecords)
    val attended = stats.sumOf { it.actualCount }
    val abnormal = stats.sumOf { it.abnormalCount }
    return HomeStat(
        "${attended * 100 / total}%",
        CoreStrings.current.homeAttWeekOk(attended, total) + if (abnormal > 0) CoreStrings.current.mobileHomeAccountStatsExceptions(abnormal) else "",
        stats.sortedByDescending { it.abnormalCount }.take(PublicHomeCards.TILE_LINES).map {
            val detail = if (it.abnormalCount > 0) CoreStrings.current.homeAttLateAbsent(it.lateCount, it.absenceCount)
                else CoreStrings.current.homeAttActualNormal(it.actualCount, it.total)
            HomeLine("${it.subjectName} · $detail")
        },
    )
}

/** Called inside the account publication guard, never on a failed or empty weekly query. */
fun publishAttendanceChange(stats: List<CourseAttendanceStat>, account: String?): String? {
    if (stats.sumOf { it.total } == 0) return null
    val store = com.xjtu.toolbox.platform.keyValueStore(
        "attendance_watch" + com.xjtu.toolbox.account.AccountContext.suffixFor(account),
    )
    val abnormal = stats.sumOf { it.abnormalCount }
    val previous = store.getInt("abnormal_seen", -1)
    val alert = if (previous >= 0 && abnormal > previous) {
        val worst = stats.filter { it.abnormalCount > 0 }.maxByOrNull { it.abnormalCount }
        val text = worst?.let { CoreStrings.current.homeAttAbnormalSubject(it.subjectName) } ?: CoreStrings.current.homeAttAbnormalMore(abnormal - previous)
        InboxStore.post(OwnInbox.attendance(text), account)
        text
    } else null
    store.putInt("abnormal_seen", abnormal)
    return alert
}

/** 沿用首页成绩的空结果退避。没有成绩时不查学期，也不推进成绩游标。 */
suspend fun loadScoreHome(
    grades: suspend () -> List<TermScore>,
    currentTerm: suspend () -> String,
    cachedTerm: () -> String?,
    onGradeFailure: (Exception) -> Unit = {},
): ScoreHomeReading {
    // 查询失败由外层记录失败退避，不能当作教务确认的空表清掉已有成绩或未读提醒。
    val terms = try {
        grades().also { currentCoroutineContext().ensureActive() }
    } catch (error: Exception) {
        if (homeRefreshFailure(error) == HomeRefreshFailure.RETRY) {
            currentCoroutineContext().ensureActive()
            onGradeFailure(error)
        }
        throw error
    }
    if (terms.none { it.scoreList.isNotEmpty() }) return ScoreHomeReading(terms, null)
    val term = optionalHomeRead(read = currentTerm)?.takeIf { it.isNotBlank() } ?: cachedTerm()
    return ScoreHomeReading(terms, term)
}

/** 查询结果先留在内存，发布时才推进当前账号的游标。 */
class ScoreHomeReading(private val terms: List<TermScore>, private val currentTerm: String?) {
    fun publish(account: String?, onNew: (Int) -> Unit = {}): HomeStat? =
        scoreHomeStat(terms, currentTerm, newCount = publishGradeChange(terms, account, onNew))
}

fun scoreHomeStat(terms: List<TermScore>, currentTerm: String?, newCount: Int = 0): HomeStat? {
    val total = terms.sumOf { it.scoreList.size }
    if (total == 0) return null
    val latest = terms.maxByOrNull { it.termCode }
    val shown = if (currentTerm != null) terms.firstOrNull { it.termCode == currentTerm } else latest
    val shownCount = shown?.scoreList?.size ?: 0
    val recent = (shown ?: latest)?.scoreList.orEmpty().take(PublicHomeCards.TILE_LINES)
        .map { HomeLine("${it.courseName.take(10)}  ${it.score}") }
    return when {
        newCount > 0 -> HomeStat(CoreStrings.current.homeScoreNewCount(newCount), CoreStrings.current.homeScoreTotalUpdated(total), recent)
        shownCount > 0 -> HomeStat(CoreStrings.current.homeScoreCount(shownCount), CoreStrings.current.demoTermLabel(shown?.termName.orEmpty()), recent)
        currentTerm != null -> HomeStat(CoreStrings.current.homeNoneShort, CoreStrings.current.homeScoreNotOut, recent)
        else -> HomeStat(CoreStrings.current.homeScoreCount(total), CoreStrings.current.judgeTotalCount(total), recent)
    }
}

fun degreeHomeStat(data: DegreeRaw): HomeStat? =
    if (data.gradesMissing) null else degreeHomeStat(DegreeHomeData(data.planName, data.required, data.grades))

fun degreeHomeStat(data: DegreeHomeData): HomeStat {
    val earned = data.grades.filter { it.passed }.distinctBy { it.code.ifEmpty { "NAME:" + it.name } }
        .sumOf { it.credit }
    fun credits(n: Double) = com.xjtu.toolbox.util.formatFixed(n, 1).removeSuffix(".0")
    val value = data.required?.let { "${credits(earned)}/${credits(it)}" } ?: credits(earned)
    return HomeStat(value, CoreStrings.current.mobileHomeAccountStatsAllEarnedCredits(data.planName))
}

const val LIBRARY_REFRESH_MS = 10 * 60_000L

fun libraryRefreshInterval(account: String?): Long {
    val pending = InboxStore.load(account).todos[InboxCategories.LIBRARY]
    return if (pending.isNullOrEmpty()) LIBRARY_REFRESH_MS else 2 * 60_000L
}

fun bookingHomeStat(booking: MyBookingInfo): HomeStat = HomeStat(
    booking.seatId?.takeIf { it.isNotBlank() } ?: CoreStrings.current.demoBooked,
    listOfNotNull(booking.area, booking.statusText).filter { it.isNotBlank() }
        .joinToString(" · ").ifBlank { null },
)

/** 智能卡片只记录上次观察到的座位，不能据此判断空座、未预约，也不能恢复任何操作链接。 */
fun cachedLibraryHome(
    seat: LibrarySeatFact, activatedAt: Long, now: Long, interval: Long,
): CachedHomeStat? {
    if (!seat.active || seat.status.isBlank() || seat.at <= 0L || seat.at < activatedAt ||
        now - seat.at !in 0L..interval
    ) return null
    val today = campusDateTimeOf(now).date
    if (campusDateTimeOf(seat.at).date != today) return null
    val nextDay = campusEpochMsOf(LocalDateTime(today.plus(1, DateTimeUnit.DAY), LocalTime(0, 0)))
    val summary = bookingHomeStat(MyBookingInfo(seat.seat, seat.area, seat.status, emptyMap()))
    return CachedHomeStat(
        summary.copy(detail = CoreStrings.current.mobileHomeAccountStatsLastChecked(campusClockText(seat.at), summary.detail.orEmpty())),
        minOf(seat.at + interval, nextDay - 1),
    )
}

data class LibraryHomeReading(val booking: MyBookingInfo?, val stat: HomeStat?)

suspend fun loadLibraryHome(
    accountSuffix: String,
    booking: suspend () -> Result<MyBookingInfo?>,
    layout: suspend (String) -> SeatLayout,
): LibraryHomeReading {
    val current = booking().getOrThrow()
    val stat = current?.let(::bookingHomeStat) ?: lastSeatHomeStat(accountSuffix, layout)
    return LibraryHomeReading(current, stat)
}

/** 只有预约接口明确返回空时才查上次座位。布局暂不可用时仍可展示本地座位。 */
private suspend fun lastSeatHomeStat(
    accountSuffix: String,
    layout: suspend (String) -> SeatLayout,
): HomeStat? {
    val last = LibraryLastSeat.load(accountSuffix) ?: return null
    val campus = LibraryLastSeat.accountCampus(accountSuffix)
    val seats = if (campus?.id == last.campusId) {
        optionalHomeRead { layout(last.areaCode).seats.associate { it.seatId to SeatOccupancy.of(it) } }
    } else null
    val text = suggestSeat(last, campus, seats).hintText()
    val lines = text.links.map { (label, id) ->
        HomeLine(label, LibraryLastSeat.link(last, id), CoreStrings.current.homeLibAdjacentEmpty.takeIf { text.lead.isNotEmpty() })
    }
    return HomeStat(CoreStrings.current.homeLibNotReserved, text.summary, lines + listOfNotNull(text.tail.takeIf { it.isNotEmpty() }?.let { HomeLine(it) }))
}

/** 可选读取允许回退，取消和切号始终结束当前刷新。 */
private suspend fun <T> optionalHomeRead(
    onFailure: (Exception) -> Unit = {},
    read: suspend () -> T,
): T? = try {
    read().also { currentCoroutineContext().ensureActive() }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    if (homeRefreshFailure(e) != HomeRefreshFailure.RETRY) throw e
    currentCoroutineContext().ensureActive()
    onFailure(e)
    null
}

/** 学业进度和体测沿用 APK 的空结果退避，登录异常留给刷新轮次处理，保留原摘要。 */
suspend fun homeStatOrEmpty(read: suspend () -> HomeStat?): HomeStat? =
    optionalHomeRead(onFailure = { if (it is SessionExpiredFailure) throw it }, read = read)

suspend fun loadFitnessHome(source: FitnessSource): HomeStat? {
    var failure: Exception? = null
    for ((index, year) in orderedFitnessYears(source.years()).take(3).withIndex()) {
        if (index != 0) delay(1_500L)
        val score = try {
            source.score(year.yearNum)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (error is SessionExpiredFailure || homeRefreshFailure(error) != HomeRefreshFailure.RETRY) throw error
            failure = error
            continue
        }
        if (score.hasResults()) return fitnessHomeStat(year.name, score)
    }
    failure?.let { throw it }
    return null
}

/** 同一个账号的余额与流水由详情和首页共读；只把完整区间写成完整快照。 */
suspend fun refreshHomeCampusCard(
    source: CampusCardSource,
    accountId: String,
    isCurrent: () -> Boolean,
    today: LocalDate = todayOnCampus(),
): HomeStat? {
    if (!isCurrent()) return null
    val from = today.minus(29, DateTimeUnit.DAY)
    val card = source.card()
    currentCoroutineContext().ensureActive()
    if (!isCurrent()) return null
    val transactions = try {
        source.allTransactions(from, today, maxPages = 10)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        if (homeRefreshFailure(error) != HomeRefreshFailure.RETRY) throw error
        if (isCurrent()) source.persistCard(card, accountId)
        throw error
    }
    currentCoroutineContext().ensureActive()
    if (!isCurrent()) return null
    source.persist(card, transactions, from, today, accountId)
    currentCoroutineContext().ensureActive()
    if (!isCurrent()) return null
    return MobileHomeSummary.cardStat(CampusCardSnapshot(card, transactions))
}
