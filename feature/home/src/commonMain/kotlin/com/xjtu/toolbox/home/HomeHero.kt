package com.xjtu.toolbox.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.weekCalendar
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.schedule.isSystemCalendar
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.WEEKDAY_NAMES_XINGQI_ZH
import com.xjtu.toolbox.util.WEEKDAY_NAMES_ZH
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.toInstant
import com.xjtu.toolbox.notification.freeGapHint
import com.xjtu.toolbox.notification.todayScheduleItems

/** 首页只消费已有日程结果，缓存读取的时机仍由持有缓存的调用方决定。 */
data class MobileHomeSchedule(
    val next: HomeNextUp? = null,
    val weekNumber: Int = 0,
    val loaded: Boolean = false,
    val missing: Boolean = false,
    val freeGap: String? = null,
    val weatherDay: HomeWeatherDay? = null,
)

/** 首页 Hero 里那两项本地推算：「第 N 周」与「下一项安排」。 */
object HomeHero {

    /** 本地昵称优先，其次用刚取到的一网通办姓名，最后才显示当前账号。 */
    fun mobileGreetingName(nickname: String?, userName: String?, accountId: String?): String =
        nickname.orEmpty().ifBlank { userName.orEmpty() }.ifBlank { accountId.orEmpty() }

    /** 首页 Hero 里「第 N 周」认的周次范围：1..25 之外一律当作算不出来（0）。 */
    private const val WEEK_MIN = 1
    private const val WEEK_MAX = 25

    /** 「接下来两周没有安排」那个窗口：从今天起算 15 天（含今天）。 */
    const val LOOKAHEAD_DAYS = 15

    /** 课表和自建日程两周内都空着时「下一项」那句，三端共用；首页据此知道这一格可以让给待办。 */
    const val NOTHING_TITLE = "接下来两周没有安排" // l10n-ignore

    /** 没登录时 Hero 左下角那个图标。 */
    val LOGIN_ICON: ImageVector get() = Icons.AutoMirrored.Filled.Login

    /** 「正在读取今日安排…」。 */
    val LOADING_ICON: ImageVector get() = Icons.Default.CalendarMonth

    /** 「课表还没同步」。 */
    val MISSING_ICON: ImageVector get() = Icons.Default.CloudOff

    /** 「接下来两周没有安排」。 */
    val EMPTY_ICON: ImageVector get() = Icons.Default.EventAvailable

    /** 手机端刊头使用完整星期名，和课表一样按校园日期计算。 */
    fun mobileDateLabel(today: LocalDate): String =
        HomeStrings.current.widgetDateTitle(today.month.ordinal + 1, today.day, WEEKDAY_NAMES_XINGQI_ZH[today.dayOfWeek.ordinal])

    /** 未登录的提示不带日程路由，点击由首页引导到「我的」。 */
    fun mobilePlaceholder(loggedIn: Boolean, loaded: Boolean, scheduleMissing: Boolean): HomeNextUp =
        if (!loggedIn) HomeNextUp(icon = LOGIN_ICON, title = HomeStrings.current.homeLoginForScheduleBalance)
        else placeholder(
            loaded = loaded,
            scheduleMissing = scheduleMissing,
            loadingTitle = HomeStrings.current.homeLoadingToday,
            emptyDetail = HomeStrings.current.homeHeroAskPidaiHelpPlan,
        )

    /**
     * 算不出真正的「下一项」时 Hero 上那句话（三端共用一份）：还在读盘、课表没同步、两周内真没课，三种说法。
     * 「没同步」与「真没课」不是一回事：前者叫人去同步，后者才说「接下来两周没有安排」。点击都进课表页。
     */
    fun placeholder(
        loaded: Boolean,
        scheduleMissing: Boolean,
        loadingTitle: String = HomeStrings.current.heroLoadingSchedule,
        emptyDetail: String = HomeStrings.current.heroEmptyDetail,
    ): HomeNextUp {
        val strings = HomeStrings.current
        return when {
            !loaded -> HomeNextUp(icon = LOADING_ICON, title = loadingTitle)
            scheduleMissing -> HomeNextUp(
                icon = MISSING_ICON,
                title = strings.heroScheduleMissingTitle,
                detail = strings.heroScheduleMissingDetail,
                route = AppRoute.Schedule,
            )
            else -> HomeNextUp(icon = EMPTY_ICON, title = NOTHING_TITLE, detail = emptyDetail, route = AppRoute.Schedule)
        }
    }

    /** 待办顶上「下一项」时的图标。 */
    private val DUE_ICON: ImageVector get() = Icons.Default.TaskAlt

    /** 考试倒计时那一格用的图标（与 `HomeIcons.of(AppRoute.SchoolCalendar)` 同一个）。 */
    val EXAM_ICON: ImageVector get() = Icons.AutoMirrored.Filled.EventNote

    /**
     * 公告分成两组：标记「重要」（CRITICAL）或「必须更新」（FORCE_UPDATE）的排在头卡最上面，
     * 其余的和贴士垫底。两组都保持传入顺序（调用方已按等级排过，#969）。
     */
    fun splitNotices(notices: List<Bulletin>): Pair<List<Bulletin>, List<Bulletin>> {
        val urgent = notices.filter {
            it.level == BulletinLevel.CRITICAL || it.level == BulletinLevel.FORCE_UPDATE
        }
        return urgent to notices.filter { it.level != BulletinLevel.CRITICAL && it.level != BulletinLevel.FORCE_UPDATE }
    }

    /** 教学周。 */
    fun weekNumber(startOfTerm: LocalDate?, today: LocalDate = todayOnCampus()): Int {
        val start = startOfTerm ?: return 0
        return TermWeeks.weekOf(start, today).takeIf { it in WEEK_MIN..WEEK_MAX } ?: 0
    }

    fun calendarWindow(today: LocalDate) = SystemCalendarRules.queryWindow(today, 14)

    /** 平台提供本地数据。当前学期、自建课程、系统日历的合并和去重在此统一。 */
    fun mobileFocus(
        term: ScheduleCache.TermSchedule?,
        custom: List<CustomCourse>,
        events: List<SystemCalendarEvent>,
        holidayDates: Set<LocalDate>,
        now: LocalDateTime,
    ): MobileHomeSchedule {
        val start = term?.start ?: return MobileHomeSchedule(loaded = true, missing = true)
        return mobileSchedule(
            courses = term.courses + custom.map { it.toCourseItem() },
            startOfTerm = start,
            today = now.date,
            holidayDates = holidayDates,
            now = now,
            calendar = calendarSlots(events, custom, start, now.date),
            synced = term.synced,
        )
    }

    /** 课表缓存读完后，用同一套周次和下一项判据组装手机头卡。 */
    fun mobileSchedule(
        courses: List<CourseItem>,
        startOfTerm: LocalDate?,
        today: LocalDate,
        holidayDates: Set<LocalDate> = emptySet(),
        now: LocalDateTime = nowOnCampus(),
        calendar: List<CourseItem> = emptyList(),
        synced: Boolean = true,
    ): MobileHomeSchedule = MobileHomeSchedule(
        next = find(courses + calendar, startOfTerm, holidayDates, now, route = AppRoute.Schedule),
        // 系统日历可成为下一项，空堂只按教务课和自建课计算。
        freeGap = startOfTerm?.takeIf { synced }?.let { start ->
            runCatching {
                val instant = now.toInstant(CampusTimeZone)
                freeGapHint(todayScheduleItems(courses, start, instant, holidayDates), instant.toEpochMilliseconds())
            }.getOrNull()
        },
        weatherDay = if (synced) HomeWeatherDay.from(today, startOfTerm, courses, holidayDates) else null,
        weekNumber = weekNumber(startOfTerm, today),
        loaded = true,
        missing = startOfTerm == null || !synced,
    )

    /** 系统日历仅参加首页下一项，已另存的自建日程沿用一份。 */
    fun calendarSlots(
        events: List<SystemCalendarEvent>,
        saved: List<CustomCourse>,
        start: LocalDate,
        today: LocalDate,
    ): List<CourseItem> {
        val remaining = events.withoutSaved(saved, start)
        if (remaining.isEmpty()) return emptyList()
        val week = TermWeeks.weekOf(start, today)
        return (week..week + 2).flatMap { index ->
            weekCalendar((1..7).map { TermWeeks.dateOf(start, index, it) }, index, remaining).slots
        }
    }

    /** 从 [courses] 里挑出「从现在起还没开始」的那一节。 */
    fun find(
        courses: List<CourseItem>,
        startOfTerm: LocalDate?,
        holidayDates: Set<LocalDate> = emptySet(),
        now: LocalDateTime = nowOnCampus(),
        days: Int = LOOKAHEAD_DAYS,
        /** 点这一格去哪儿；由宿主挑（三端都是「我的课表」那条路由）。 */
        route: AppRoute? = null,
    ): HomeNextUp? {
        val start = startOfTerm ?: return null
        val today = now.date
        for (offset in 0 until days) {
            val targetDate = today.plus(offset, DateTimeUnit.DAY)
            // 放假停的是教务的课，自建日程和系统日历照常提醒
            val isHoliday = holidayDates.contains(targetDate)
            val targetWeek = TermWeeks.weekOf(start, targetDate)
            if (targetWeek <= 0) continue
            val isSummer = XjtuTime.isSummerTime(targetDate.month.ordinal + 1)
            val dayCourses = courses
                .filter { it.dayOfWeek == targetDate.dayOfWeek.ordinal + 1 && it.isInWeek(targetWeek) }
                .filter { !isHoliday || it.isUserCreated || it.isSystemCalendar }
                .sortedBy { it.resolveStartMinute(isSummer) ?: Int.MAX_VALUE }
            for (course in dayCourses) {
                val startMinute = course.resolveStartMinute(isSummer) ?: continue
                val safeStartMinute = startMinute.coerceIn(0, 24 * 60 - 1)
                val startAt = LocalDateTime(targetDate, LocalTime(safeStartMinute / 60, safeStartMinute % 60))
                if (startAt <= now) continue
                val endMinute = course.resolveEndMinute(isSummer)
                val dayLabel = dateLabel(targetDate, today)
                val minutesUntil = startAt.minutesFromEpoch() - now.minutesFromEpoch()
                val strings = HomeStrings.current
                return HomeNextUp(
                    icon = EMPTY_ICON,
                    title = course.courseName,
                    timeLabel = clock(safeStartMinute),
                    timeCaption = when {
                        endMinute == null -> dayLabel
                        endMinute >= 24 * 60 -> strings.heroUntilMidnight
                        else -> strings.heroUntil(clock(endMinute))
                    },
                    eta = eta(minutesUntil),
                    detail = buildString {
                        if (targetDate != today && endMinute != null) append(" · $dayLabel")
                        if (course.location.isNotBlank()) append(" · ${course.location}")
                    }.trimStart(' ', '·').takeIf { it.isNotBlank() },
                    startAt = startAt,
                    route = route,
                )
            }
        }
        return null
    }

    /**
     * 待办 [due] 的截止比 [nextUp] 的开始更早（或 [nextUp] 是 [NOTHING_TITLE]）时换成这条待办，否则 null。
     * 登录、同步这类提示不让；只看 [LOOKAHEAD_DAYS] 之内的截止。
     */
    fun dueLead(nextUp: HomeNextUp?, due: InboxItem?, now: LocalDateTime = nowOnCampus()): HomeNextUp? {
        if (nextUp == null || due == null) return null
        val at = Instant.fromEpochMilliseconds(due.expiresAt).toLocalDateTime(CampusTimeZone)
        val minutesUntil = at.minutesFromEpoch() - now.minutesFromEpoch()
        if (minutesUntil <= 0 || minutesUntil > LOOKAHEAD_DAYS * 24L * 60L) return null
        val earlier = nextUp.title == NOTHING_TITLE || nextUp.startAt?.let { it > at } == true
        if (!earlier) return null
        val dayLabel = dateLabel(at.date, now.date)
        val strings = HomeStrings.current
        return HomeNextUp(
            icon = DUE_ICON,
            title = due.title,
            timeLabel = clock(at.hour * 60 + at.minute),
            timeCaption = if (at.date == now.date) strings.heroDeadline else strings.heroDeadlineOn(dayLabel),
            eta = eta(minutesUntil),
            detail = due.source.takeIf { it.isNotBlank() },
            startAt = at,
            route = AppRoute.Inbox,
        )
    }

    /** 自建日程给的是分钟；教务课程按作息表换算（见 [XjtuTime.getClassTime]）。 */
    private fun CourseItem.resolveStartMinute(isSummer: Boolean): Int? {
        if (startMinuteOfDay in 0 until 24 * 60) return startMinuteOfDay
        val startTime = XjtuTime.getClassTime(startSection, isSummer)?.start ?: return null
        return startTime.hour * 60 + startTime.minute
    }

    /** 同上，取结束那一边；没有结束节次与分钟时返回 null（Hero 上就显示日期而不是「至 HH:MM」）。 */
    private fun CourseItem.resolveEndMinute(isSummer: Boolean): Int? {
        if (endMinuteOfDay in 1..(24 * 60)) return endMinuteOfDay
        val endTime = XjtuTime.getClassTime(endSection, isSummer)?.end ?: return null
        return endTime.hour * 60 + endTime.minute
    }

    /** `HH:MM`（`24:00` 是上限）。 */
    fun clock(minuteOfDay: Int): String = when {
        minuteOfDay >= 24 * 60 -> "24:00"
        minuteOfDay < 0 -> "00:00"
        else -> "${formatTwoDigits(minuteOfDay / 60)}:${formatTwoDigits(minuteOfDay % 60)}"
    }

    /** 「2小时后」/「3天后」那一行倒计时。 */
    fun eta(minutesUntil: Long): String {
        val strings = HomeStrings.current
        if (minutesUntil <= 0) return strings.heroEtaSoon
        if (minutesUntil < 60) return strings.heroEtaMinutes(minutesUntil)
        val hours = minutesUntil / 60
        val remainMinutes = minutesUntil % 60
        if (hours < 24) {
            return if (remainMinutes == 0L) strings.heroEtaHours(hours) else strings.heroEtaHoursMinutes(hours, remainMinutes)
        }
        val days = hours / 24
        val remainHours = hours % 24
        return if (remainHours == 0L) strings.heroEtaDays(days) else strings.heroEtaDaysHours(days, remainHours)
    }

    /** 「今天 / 明天 / 后天 / 周三 / 10月12日」。 */
    fun dateLabel(targetDate: LocalDate, today: LocalDate): String {
        val strings = HomeStrings.current
        return when ((targetDate.toEpochDays() - today.toEpochDays()).toInt()) {
            0 -> strings.dateToday
            1 -> strings.dateTomorrow
            2 -> strings.dateDayAfterTomorrow
            in 3..6 -> L10nFormat.weekdayShort(targetDate.dayOfWeek)
            else -> L10nFormat.monthDay(targetDate)
        }
    }
}
