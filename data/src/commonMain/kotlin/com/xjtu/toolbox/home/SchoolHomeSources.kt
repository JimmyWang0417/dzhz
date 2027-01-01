package com.xjtu.toolbox.home

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.coupon.CouponApi
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponRecord
import com.xjtu.toolbox.coupon.countByExpiry
import com.xjtu.toolbox.coupon.earliestExpiry
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.iclassface.IclassfaceApi
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.judge.QmsJudgeApi
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.library.INACTIVE_BOOKING_STATUSES
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.library.SeatOccupancy
import com.xjtu.toolbox.library.hintText
import com.xjtu.toolbox.library.suggestSeat
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.loadLmsHome
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlin.math.round
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS

/** 到期提醒的提前量。再早天天念叨，真该用的时候人已经不看了。 */
private const val COUPON_WARN_DAYS = 3

/** 要登录的来源里，各端做法不同的几处。 */
interface SchoolHomePorts {
    val accountId: String

    /** 账号没换才执行 [block]，执行完之前也换不了。写提醒、待办和游标都经过它。 */
    fun publishIfCurrent(block: () -> Unit)

    /** 取余额和流水写进本机，卡片直接读那一份。没写成返回 false。 */
    suspend fun refreshCard(site: SiteChannel): Boolean

    fun fitness(site: SiteChannel): FitnessSource

    fun library(site: SiteChannel): LibraryService

    /** 拿到最新的「我的预约」，[askedAt] 是这次查询发出的时刻。 */
    suspend fun publishBooking(booking: MyBookingInfo?, askedAt: Long)

    fun degree(): DegreeSource

    /** 拉一次学校待办，合并进本机的作业截止。 */
    suspend fun collectHomework(site: SiteChannel)

    /** 本机还有没交的作业时再问一次学校，返回有没有新布置或改了截止的。 */
    suspend fun homeworkChanged(open: suspend () -> SiteChannel): Boolean

    /** 加餐券里有时限的那件事，没有是 null。 */
    fun onCouponAlert(text: String?) {}

    /** 本周新出现的考勤异常。 */
    fun onAttendanceAlert(text: String) {}
}

/** 要登录学校的来源，全程静默。[undergraduate] 为 false 时没有快速考勤。 */
fun schoolHomeSources(host: HomeStatsHost, ports: SchoolHomePorts, undergraduate: Boolean): List<HomeStatSource> = listOfNotNull(
    school(AppRoute.CampusCard, 5 * MINUTE_MS, LoginType.CAMPUS_CARD) { site -> HomeStat().takeIf { ports.refreshCard(site) } },
    school(AppRoute.Attendance, 2 * DAY_MS, LoginType.ATTENDANCE) { site -> weekAttendance(ports, AttendanceApi(site)) },
    school(AppRoute.Fitness, 2 * HOUR_MS, LoginType.FITNESS) { site -> latestFitness(ports.fitness(site)) },
    school(AppRoute.JwappScore, DAY_MS, LoginType.JWAPP) { site -> scores(ports, host.local.cache, JwappApi(site)) },
    HomeStatSource(
        AppRoute.Library, 10 * MINUTE_MS, LoginType.LIBRARY,
        // 待签到、待返座有时限，过了就释放座位，查得勤一些
        ttlNow = {
            val waiting = InboxStore.load(ports.accountId).todos[InboxCategories.LIBRARY]
            if (waiting.isNullOrEmpty()) 10 * MINUTE_MS else 2 * MINUTE_MS
        },
        fetch = { site -> booking(ports, ports.library(checkNotNull(site))) },
    ),
    // 要逐门课查活动，比别的都贵，一天一次；作业单独用一个请求盯着
    HomeStatSource(
        AppRoute.Lms(), HomeRefreshPolicy.LMS_MS, LoginType.LMS, changed = ports::homeworkChanged,
        fetch = { site ->
            val api = LmsApi(checkNotNull(site))
            loadLmsHome(api::getMyCourses, api::getCourseActivities, host::isCurrent) { ports.collectHomework(site) }
        },
    ),
    school(AppRoute.Judge, 7 * DAY_MS, LoginType.QMS) { site ->
        val (todo, done) = QmsJudgeApi(site).questionnaires()
        ports.publishIfCurrent { JudgeStatus.publishTodo(todo.size, ports.accountId) }
        JudgeStatus.stat(todo.size, done.size)
    },
    school(AppRoute.Iclassface, 10 * MINUTE_MS, LoginType.ICLASSFACE) { site -> lastSwipe(IclassfaceApi(site)) }.takeIf { undergraduate },
    school(AppRoute.Coupon, 6 * HOUR_MS, LoginType.COUPON) { site -> coupons(ports, CouponApi(site, canActivate = false)) },
    HomeStatSource(AppRoute.DegreeProgress, DAY_MS, LoginType.JWXT) { degreeProgress(ports.degree()) },
)

private fun school(route: AppRoute, ttlMs: Long, login: LoginType, fetch: suspend (SiteChannel) -> HomeStat?) =
    HomeStatSource(route, ttlMs, login) { site -> fetch(checkNotNull(site)) }

/** 取不到就算了的附加内容。 */
private suspend fun <T> optional(read: suspend () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** 「已修 / 要求」写成「112/160」，不加空格：卡片把 8 个字以内的短值排成大字，加了就放不下。 */
private suspend fun degreeProgress(source: DegreeSource): HomeStat {
    val raw = source.fetch()
    // 抛出去：留着上次的数，半小时后再试，不显示「0/160」
    check(!raw.gradesMissing) { "成绩没取到" } // l10n-ignore
    // 重修只算一次、只算通过的；没有课程号的按课名区分，别全并成一门
    val earned = raw.grades.filter { it.passed }.distinctBy { it.code.ifEmpty { "NAME:" + it.name } }.sumOf { it.credit }
    return HomeStat(listOfNotNull(earned, raw.required).joinToString("/", transform = ::creditText), DataStrings.current.homeCreditEarned(raw.planName))
}

/** 保留 .5，整数不带 .0；四舍五入到十分位，避免浮点累加截断。 */
internal fun creditText(value: Double): String {
    val tenths = round(value * 10).toLong()
    return if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10.0}"
}

/** 最近一个有成绩的学年。三年都没有的就是没有；有一年没查成又没找到别的，算失败。 */
private suspend fun latestFitness(source: FitnessSource): HomeStat? {
    var failure: Exception? = null
    for ((index, year) in orderedFitnessYears(source.years()).take(3).withIndex()) {
        if (index > 0) delay(1_500)
        try {
            val score = source.score(year.yearNum)
            if (score.hasResults()) return fitnessHomeStat(year.name, score)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error
        }
    }
    failure?.let { throw it }
    return null
}

private suspend fun lastSwipe(api: IclassfaceApi): HomeStat {
    val strings = DataStrings.current
    val last = api.fetchRecords().firstOrNull() ?: return HomeStat(strings.homeIclassNoneToday, strings.homeIclassNoRecord)
    return HomeStat(last.time, last.location)
}

/** 新出的分记进游标和收纳，和后台成绩检查共用，同一门只报一次。卡片只说本学期：还没出就写没出，不拿上学期的顶上。 */
private suspend fun scores(ports: SchoolHomePorts, cache: ScheduleCacheStore, api: JwappApi): HomeStat? {
    val terms = api.getGrade()
    val total = terms.sumOf { it.scoreList.size }
    if (total == 0) return null
    var fresh = 0
    ports.publishIfCurrent {
        fresh = publishGradeChange(terms, ports.accountId) { GradeCursorStore.addPending(it, ports.accountId) }
    }
    checkSessionGuard()
    val strings = DataStrings.current
    val latest = terms.maxByOrNull { it.termCode }
    val current = optional { api.getCurrentTerm() }?.takeIf { it.isNotBlank() } ?: ScheduleCache.readCurrentTerm(cache)
    val shown = if (current == null) latest else terms.firstOrNull { it.termCode == current }
    val count = shown?.scoreList?.size ?: 0
    val recent = (shown ?: latest)?.scoreList.orEmpty().take(HOME_TILE_LINES).map { HomeLine("${it.courseName.take(10)}  ${it.score}") }
    return when {
        fresh > 0 -> HomeStat(strings.homeScoreNewCount(fresh), strings.homeScoreTotalUpdated(total), recent)
        count > 0 -> HomeStat(strings.homeScoreCount(count), strings.homeScoreTerm(shown?.termName.orEmpty()), recent)
        current != null -> HomeStat(strings.homeNoneShort, strings.homeScoreNotOut, recent)
        else -> HomeStat(strings.homeScoreCount(total), strings.homeScoreTotal(total), recent)
    }
}

/**
 * 查当前预约。有座位的由 [SchoolHomePorts.publishBooking] 记进本机，卡片读那一份，取消、隔天都跟着变；这里只写没有座位时说什么。
 * 查失败要抛出去，不能当成没有预约把待办和提醒清掉。
 * 在图书馆自助机上约的座位不经过本 App，这里是唯一能发现它的地方。
 */
private suspend fun booking(ports: SchoolHomePorts, library: LibraryService): HomeStat? {
    val askedAt = Clock.System.now().toEpochMilliseconds()
    val booking = library.fetchMyBooking().getOrThrow()
    ports.publishBooking(booking, askedAt)
    checkSessionGuard()
    if (booking == null) return lastSeat(ports, library)
    // 刚用过图书馆的，接着按正常间隔查，新约的座位才发现得了
    if (booking.statusText in INACTIVE_BOOKING_STATUSES) return lastSeat(ports, library) ?: HomeStat()
    return bookingHomeStat(booking)
}

/** 有座位的是空的，卡片读本机的座位记录。 */
internal fun bookingHomeStat(booking: MyBookingInfo): HomeStat =
    if (!booking.seatId.isNullOrBlank()) HomeStat()
    else HomeStat(
        DataStrings.current.homeLibReserved,
        listOf(booking.area, booking.statusText).filterNot { it.isNullOrBlank() }.joinToString(" · ").ifBlank { null },
    )

/** 没有预约时说说上次约的座位。和账号同校区才顺带看一眼那个区域，看不到就只报座位号；从没约过是 null。 */
private suspend fun lastSeat(ports: SchoolHomePorts, library: LibraryService): HomeStat? {
    val strings = DataStrings.current
    val suffix = AccountContext.suffixFor(ports.accountId)
    val last = LibraryLastSeat.load(suffix) ?: return null
    val campus = LibraryLastSeat.accountCampus(suffix)
    val states = if (campus?.id != last.campusId) null else optional {
        library.getSeatLayout(last.areaCode).seats.associate { it.seatId to SeatOccupancy.of(it) }
    }
    val hint = suggestSeat(last, campus, states).hintText()
    val seats = hint.links.map { (label, seatId) ->
        HomeLine(label, LibraryLastSeat.link(last, seatId), strings.homeLibAdjacentEmpty.takeIf { hint.lead.isNotEmpty() })
    }
    return HomeStat(strings.homeLibNotReserved, hint.summary, seats + listOfNotNull(hint.tail.takeIf { it.isNotEmpty() }?.let { HomeLine(it) }))
}

/** 待领取的排在快到期的前面：没领的点一下就有，快到期的要专门跑一趟去用。 */
private suspend fun coupons(ports: SchoolHomePorts, api: CouponApi): HomeStat {
    // 两样都拿到才算数：缺的一半当成 0 张，「有券没领」的待办会被当成办完
    val available = api.queryCoupons(CouponFilter.AVAILABLE, pageSize = 20).records
    val usable = api.queryCoupons(CouponFilter.USABLE, pageSize = 20).records
    val now = Clock.System.now().toEpochMilliseconds()
    // 有效期解析不出的不参与：猜错日期催用户用券，比不催更糟
    val soonest = usable.earliestExpiry(now)
    val daysLeft = soonest?.let { (campusDateTimeOf(it).date.toEpochDays() - campusDateTimeOf(now).date.toEpochDays()).toInt() }
    val expiring = soonest?.takeIf { daysLeft != null && daysLeft <= COUPON_WARN_DAYS }
    val strings = DataStrings.current
    ports.publishIfCurrent {
        InboxStore.setTodos(InboxCategories.COUPON, couponTodos(available, expiring, daysLeft ?: 0, now), ports.accountId)
        ports.onCouponAlert(
            when {
                available.isNotEmpty() -> strings.homeCouponPendingMsg(available.size)
                expiring == null -> null
                daysLeft == 0 -> strings.homeCouponExpiringTodayNote
                else -> strings.homeCouponExpiringDaysNote(daysLeft ?: 0)
            },
        )
    }
    if (available.isEmpty() && usable.isEmpty()) return HomeStat(strings.homeNoneShort, strings.homeCouponNoneSub, count = 0)
    return HomeStat(
        if (available.isNotEmpty()) strings.homeCouponPendingCount(available.size) else strings.homeCouponUsableCount(usable.size),
        listOfNotNull(
            if (available.isNotEmpty() && usable.isNotEmpty()) strings.homeCouponAlsoUsable(usable.size) else null,
            daysLeft?.let { if (it == 0) strings.homeCouponTodayExpire else strings.homeCouponDaysExpire(it) },
        ).joinToString(" · ").ifBlank { null },
        count = available.size + usable.size,
    )
}

/** 没领的按到期时间各记一条：一批到期后，别的批次还能领，待办要留着。 */
private fun couponTodos(available: List<CouponRecord>, expiring: Long?, daysLeft: Int, now: Long): List<InboxItem> {
    val strings = DataStrings.current
    fun todo(id: String, text: String, at: Long) =
        OwnInbox.todo(InboxCategories.COUPON, id, strings.homeCouponTitle, text, AppRoute.Coupon.id, expiresAt = at)
    return available.countByExpiry(now).map { (at, count) ->
        todo(if (at == 0L) "coupon:pending" else "coupon:pending:$at", strings.homeCouponPendingMsg(count), at)
    } + listOfNotNull(
        expiring?.let { todo("coupon:expiring", if (daysLeft == 0) strings.homeCouponExpiringToday else strings.homeCouponExpiringDays(daysLeft), it) },
    )
}

/** 直接用考勤系统自己的「本周统计」：学校对「本周」的定义以它为准。 */
private suspend fun weekAttendance(ports: SchoolHomePorts, api: AttendanceApi): HomeStat {
    val strings = DataStrings.current
    val courses = api.getKqtjCurrentWeek()
    if (courses.isEmpty()) return HomeStat(strings.homeAttNoneWeek, strings.homeAttNoStats)
    val total = courses.sumOf { it.total }
    if (total == 0) return HomeStat(strings.homeAttNoneWeek, strings.homeAttNoRecords)
    val ok = courses.sumOf { it.actualCount }
    val abnormal = courses.sumOf { it.abnormalCount }
    ports.publishIfCurrent { reportAbnormal(ports, courses, abnormal) }
    return HomeStat(
        "${ok * 100 / total}%",
        if (abnormal > 0) strings.homeAttWeekAbnormal(ok, total, abnormal) else strings.homeAttWeekOk(ok, total),
        courses.sortedByDescending { it.abnormalCount }.take(HOME_TILE_LINES).map {
            HomeLine(
                "${it.subjectName} · " +
                    if (it.abnormalCount > 0) strings.homeAttLateAbsent(it.lateCount, it.absenceCount)
                    else strings.homeAttActualNormal(it.actualCount, it.total),
            )
        },
    )
}

/** 次数变多了才提醒：一次缺勤会在统计里挂一整周，每轮都报就成了骚扰。第一次只记基线。 */
private fun reportAbnormal(ports: SchoolHomePorts, courses: List<CourseAttendanceStat>, abnormal: Int) {
    val store = keyValueStore("attendance_watch" + AccountContext.suffixFor(ports.accountId))
    val seen = store.getInt("abnormal_seen", -1)
    store.putInt("abnormal_seen", abnormal)
    if (seen < 0 || abnormal <= seen) return
    val strings = DataStrings.current
    val worst = courses.filter { it.abnormalCount > 0 }.maxByOrNull { it.abnormalCount }
    val text = if (worst != null) strings.homeAttAbnormalSubject(worst.subjectName) else strings.homeAttAbnormalMore(abnormal - seen)
    ports.onAttendanceAlert(text)
    InboxStore.post(OwnInbox.attendance(text), ports.accountId)
}
