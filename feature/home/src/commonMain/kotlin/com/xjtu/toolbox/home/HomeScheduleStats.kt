package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.widget.ScheduleCards
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.number

/** 首页那几格「只从课表族缓存本地推算」的状态：教学周、下一场考试、本学期课数与教材册数。 */
object HomeScheduleStats {
    /** A complete account snapshot takes precedence. Never populate course history during preview. */
    fun preview(snapshot: Map<String, HomeStat>, cache: ScheduleCacheStore, today: LocalDate): Map<String, HomeStat> =
        snapshot.ifEmpty { of(cache, ScheduleCache.readCurrentTerm(cache), today, rememberCourseNames = false) }


    fun of(
        cache: ScheduleCacheStore,
        termCode: String?,
        today: LocalDate = com.xjtu.toolbox.util.todayOnCampus(),
        rememberCourseNames: Boolean = true,
    ): Map<String, HomeStat> {
        if (termCode.isNullOrBlank()) return emptyMap()
        val strings = HomeStrings.current
        val out = LinkedHashMap<String, HomeStat>()

        // ── 校历 / 教学周：由学期开始日期本地推算，不需要网络 ──
        runCatching {
            ScheduleCache.readStartDate(cache, termCode)?.let { start ->
                // 向下取整：开学前几天是第 0 周，不显示
                val week = com.xjtu.toolbox.schedule.TermWeeks.weekOf(start, today)
                if (week in 1..30) {
                    out[AppRoute.SchoolCalendar.id] = HomeStat(strings.scheduleStatWeek(week), strings.scheduleStatTerm(termCode))
                }
            }
        }

        // ── 考试：最近一场 + 倒计时，7 天内扎堆时写场数 ──
        // 单独一项：首页 Hero 的考试格读它，不挤占「日程」那一格
        val now = if (today == com.xjtu.toolbox.util.todayOnCampus()) com.xjtu.toolbox.util.nowOnCampus()
        else LocalDateTime(today, LocalTime(0, 0))
        ScheduleCache.readExams(cache, termCode)
            ?.let { examStat(it, now) }
            ?.let { out[EXAM_KEY] = it }

        // ── 日程：本学期有多少门课。下节课和考试都在 Hero 里，这一格只给学期概况，
        // 否则假期/短学期里它永远是空的，看着像功能坏了。
        runCatching {
            val courses = ScheduleCache.readCourses(cache, termCode, rememberCourseNames)
            if (!courses.isNullOrEmpty()) {
                out[AppRoute.Schedule.id] = HomeStat(strings.scheduleStatCourses(courses.size), strings.scheduleStatTerm(termCode))
            }
        }

        // ── 教材：本学期册数 ──
        val books = ScheduleCache.readTextbooks(cache, termCode, Long.MAX_VALUE)?.size ?: 0
        if (books > 0) out[AppRoute.Jiaocai.id] = HomeStat(strings.scheduleStatBooks(books), strings.scheduleStatTextbooksDetail)

        return out
    }

    /**
     * 「日程」格子的明细：今天还没上完的课；一节不剩时写放假、没课还是上完了，和桌面小组件同一套说法。
     * [current] 是 [of] 给的学期概况，本学期没有教务课时为 null。课表没落过盘又没有自建日程可列时原样返回，不说「没课」。
     */
    fun withToday(current: HomeStat?, agenda: TermAgenda, now: LocalDateTime): HomeStat? {
        val today = now.date
        val minute = now.hour * 60 + now.minute
        val summer = XjtuTime.isSummerTime(today.month.number)
        val courses = agenda.coursesOn(today).map { it to it.clockMinutes(summer) }
        val left = courses
            .filter { (_, clock) -> clock.second > minute }
            .map { (course, clock) -> "${minuteOfDayText(clock.first)}  ${course.courseName}" }
            .sorted()
        if (left.isEmpty() && !agenda.synced) return current
        val lines = left.ifEmpty { listOf(ScheduleCards.idleToday(agenda.holidays[today], courses.isNotEmpty())) }
        return (current ?: HomeStat(HomeStrings.current.dateToday)).copy(lines = lines.map { HomeLine(it) })
    }
}

/** 7 天内有两场以上时，考试格改说「近 7 天 N 场」。 */
private const val EXAM_CLUSTER_DAYS = 7

/**
 * 考试格的内容。[HomeStat.value] 是最近那场的课名；[HomeStat.detail] 第一段是格子的小标题
 * （「还有 3 天」，考试扎堆时是「近 7 天 3 场」），后面几段是时间、考场、座号，进考场前一眼看全。
 * 是否考完、日期怎么解析都按 [ExamCountdown]，和倒计时横幅同一时刻变。
 */
internal fun examStat(exams: List<ExamItem>, now: LocalDateTime): HomeStat? {
    val cd = ExamCountdown
    val next = cd.next(exams, now) ?: return null
    val today = now.date
    val soon = exams.count { e ->
        cd.phaseOf(e, now) != ExamCountdown.ExamPhase.ENDED &&
            cd.parseDate(e.examDate)?.let { (it.toEpochDays() - today.toEpochDays()).toInt() in 0 until EXAM_CLUSTER_DAYS } == true
    }
    val strings = HomeStrings.current
    val e = next.exam
    val clustered = soon >= 2
    val parts = listOfNotNull(
        if (clustered) strings.examClusterLabel(EXAM_CLUSTER_DAYS, soon) else next.label,
        next.label.takeIf { clustered },
        cd.startTimeOf(e)?.let { "${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" },
        e.location.takeIf { it.isNotBlank() },
        e.seatNumber.takeIf { it.isNotBlank() }?.let { strings.examSeat(it) },
    )
    val exam = homeExam(next, parts.first())
    return HomeStat(
        exam.title,
        parts.joinToString(" · "),
        startAt = if (exam.hasClock) exam.startAt.toString() else exam.startAt.date.toString(),
    )
}

/** 最近一场考试。[hasClock] 为 false 时教务只给了日期。 */
data class HomeExam(
    val title: String,
    val startAt: LocalDateTime,
    val hasClock: Boolean,
    /** 「还有 3 天」「近 7 天 2 场」。 */
    val label: String,
    /** 考场与座号。 */
    val place: String? = null,
)

/** 考试表里最近的一场。 */
internal fun homeExam(next: ExamCountdown.Next, label: String): HomeExam {
    val clock = ExamCountdown.startTimeOf(next.exam)
    return HomeExam(
        title = next.exam.courseName.ifBlank { HomeStrings.current.headExamLabel },
        startAt = LocalDateTime(next.date, clock ?: LocalTime(0, 0)),
        hasClock = clock != null,
        label = label,
        place = listOfNotNull(
            next.exam.location.takeIf { it.isNotBlank() },
            next.exam.seatNumber.takeIf { it.isNotBlank() }?.let { HomeStrings.current.examSeat(it) },
        ).joinToString(" · ").ifBlank { null },
    )
}
