package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** 系统日历日程落在某一天的那一段。跨天的日程每天各占一段：开始那天到 24:00，中间整天，结束那天从 0:00 起。 */
data class CalendarDaySlice(
    val event: SystemCalendarEvent,
    val startMinute: Int,
    /** 0 = 不画结束时刻（全天的）。 */
    val endMinute: Int,
    val allDay: Boolean,
    /** 跨几天的日程里这是第几天（从 1 起）/ 一共几天；不跨天时都是 1。 */
    val dayIndex: Int = 1,
    val dayCount: Int = 1,
) {
    /** 「第 2/3 天」；不跨天时 null。 */
    fun spanLabel(): String? = if (dayCount > 1) "第 $dayIndex/$dayCount 天" else null

    /** 只有一个时刻的（提醒类）给半小时，格子才画得出来。 */
    val drawnEndMinute: Int
        get() = if (endMinute > startMinute) endMinute else (startMinute + 30).coerceAtMost(CourseItem.MINUTES_PER_DAY)
}

/**
 * [events] 里和 [day] 这一天（[zone] 的 0 点到次日 0 点）有交集的那些，换成这一天里的分钟段。
 * 零时长的（只有一个时刻）开始时刻落在这一天才算。全天的、以及把这一天整个盖住的定时日程都记成全天。
 */
fun calendarSlicesOn(
    day: LocalDate,
    events: List<SystemCalendarEvent>,
    zone: TimeZone = CampusTimeZone,
): List<CalendarDaySlice> {
    val dayStart = day.atStartOfDayIn(zone)
    val dayEnd = dayStart + 1.days
    fun minuteOf(t: Instant) = t.toLocalDateTime(zone).let { it.hour * 60 + it.minute }
    return events.mapNotNull { e ->
        val overlaps = if (e.end > e.begin) e.begin < dayEnd && e.end > dayStart else e.begin >= dayStart && e.begin < dayEnd
        if (!overlaps) return@mapNotNull null
        // 跨几天：开始那天到最后一天（结束是开区间，正好 0 点结束的不算进那天）
        val firstDay = e.begin.toLocalDateTime(zone).date
        val lastDay = if (e.end > e.begin) (e.end - 1.milliseconds).toLocalDateTime(zone).date else firstDay
        val dayCount = (lastDay.toEpochDays() - firstDay.toEpochDays()).toInt() + 1
        val dayIndex = (day.toEpochDays() - firstDay.toEpochDays()).toInt() + 1
        val wholeDay = e.allDay || (e.begin <= dayStart && e.end >= dayEnd)
        if (wholeDay) return@mapNotNull CalendarDaySlice(e, 0, 0, allDay = true, dayIndex = dayIndex, dayCount = dayCount)
        val start = if (e.begin <= dayStart) 0 else minuteOf(e.begin)
        val end = when {
            e.end <= e.begin -> 0
            e.end >= dayEnd -> 24 * 60
            else -> minuteOf(e.end)
        }
        CalendarDaySlice(e, start, end, allDay = false, dayIndex = dayIndex, dayCount = dayCount)
    }
}

/** 系统日历日程的颜色（ARGB），日程页和桌面小组件同一个。 */
const val SYSTEM_CALENDAR_COLOR = 0xFF26A69AL

/** 系统日历条目的课程号前缀：点开时据此区分，不当成课去查详情。 */
const val SYSTEM_CALENDAR_CODE_PREFIX = "syscal:"

val CourseItem.isSystemCalendar: Boolean get() = courseCode.startsWith(SYSTEM_CALENDAR_CODE_PREFIX)

/**
 * 画进周视图的系统日历：定时的画成格子（[slots]），全天的标在列头（[allDay]：日期 → 标题）。
 * [events] 按格子的课程号找回是哪一条日程。
 */
data class WeekCalendar(
    val slots: List<CourseItem>,
    val allDay: Map<LocalDate, List<String>>,
    val events: Map<String, SystemCalendarEvent> = emptyMap(),
)

/**
 * 把 [events] 落到第 [week] 周的 [weekDates]（周一到周日）上，供周视图叠在课表上画。
 * 定时的按当天的钟点画成格子（跨天的按天切开）；全天的、以及把一整天盖住的，只标在列头。
 */
fun weekCalendar(
    weekDates: List<LocalDate>,
    week: Int,
    events: List<SystemCalendarEvent>,
    zone: TimeZone = CampusTimeZone,
): WeekCalendar {
    if (week <= 0) return WeekCalendar(emptyList(), emptyMap())
    val bits = "0".repeat(week - 1) + "1"
    val allDay = linkedMapOf<LocalDate, MutableList<String>>()
    val byCode = linkedMapOf<String, SystemCalendarEvent>()
    val slots = weekDates.flatMapIndexed { i, day ->
        calendarSlicesOn(day, events, zone).mapIndexedNotNull { index, slice ->
            val event = slice.event
            if (slice.allDay) {
                allDay.getOrPut(day) { mutableListOf() } += event.title
                return@mapIndexedNotNull null
            }
            val eventCode = "$SYSTEM_CALENDAR_CODE_PREFIX$day:event:${event.eventId}:${event.begin}"
            val code = if (event.eventId == 0L || eventCode in byCode) "$SYSTEM_CALENDAR_CODE_PREFIX$day:row:$index" else eventCode
            val end = slice.drawnEndMinute
            fun section(minute: Int) = (minute / 60 - DAY_START_HOUR + 1).coerceIn(1, MAX_SECTIONS)
            CourseItem(
                courseName = slice.event.title,
                location = slice.event.location,
                weekBits = bits,
                dayOfWeek = i + 1,
                startSection = section(slice.startMinute),
                endSection = section(end - 1),
                courseCode = code,
                courseType = "系统日历",
                startMinuteOfDay = slice.startMinute,
                endMinuteOfDay = end,
            ).also { byCode[it.courseCode] = slice.event }
        }
    }
    return WeekCalendar(slots, allDay, byCode)
}

/** 整学期的系统日历（总览用）：每周同一格的同一件事合成一格，周次取并集；全天的不进总览。 */
fun termCalendar(
    startOfTerm: LocalDate,
    weeks: Int,
    events: List<SystemCalendarEvent>,
    zone: TimeZone = CampusTimeZone,
): WeekCalendar {
    val parts = (1..weeks).map { week ->
        weekCalendar((1..7).map { TermWeeks.dateOf(startOfTerm, week, it) }, week, events, zone)
    }
    val byCode = parts.flatMap { it.events.entries }.associate { it.key to it.value }
    val slots = parts.flatMap { it.slots }
        .groupBy { listOf(it.courseName, it.location, it.dayOfWeek, it.startMinuteOfDay, it.endMinuteOfDay) }
        .values
        .map { same ->
            val taught = same.flatMap { it.getWeeks() }.toSet()
            same.first().copy(weekBits = (1..weeks).joinToString("") { if (it in taught) "1" else "0" })
        }
    return WeekCalendar(slots, emptyMap(), byCode)
}

/** 去掉已经存成自建日程的那些（同名、同一天、同一开始时刻），免得同一件事显示两遍。 */
fun List<SystemCalendarEvent>.withoutSaved(
    saved: List<CustomCourse>,
    startOfTerm: LocalDate?,
    zone: TimeZone = CampusTimeZone,
): List<SystemCalendarEvent> = withoutSavedSlots(
    saved, startOfTerm, zone, { it.courseName }, { it.dayOfWeek }, { it.startMinuteOfDay }, { it.weekBits },
)

/** 课表已合入自建日程时，使用同一份快照去重。教务课即使同名同时也不算已导入。 */
fun List<SystemCalendarEvent>.withoutSavedCourses(
    courses: List<CourseItem>,
    startOfTerm: LocalDate?,
    zone: TimeZone = CampusTimeZone,
): List<SystemCalendarEvent> = withoutSavedSlots(
    courses.filter { it.isUserCreated }, startOfTerm, zone,
    { it.courseName }, { it.dayOfWeek }, { it.startMinuteOfDay }, { it.weekBits },
)

private inline fun <T> List<SystemCalendarEvent>.withoutSavedSlots(
    saved: List<T>,
    startOfTerm: LocalDate?,
    zone: TimeZone,
    name: (T) -> String,
    day: (T) -> Int,
    minute: (T) -> Int,
    weeks: (T) -> String,
): List<SystemCalendarEvent> {
    if (startOfTerm == null || saved.isEmpty()) return this
    return filterNot { e ->
        if (e.allDay) return@filterNot false
        val at = e.begin.toLocalDateTime(zone)
        val week = TermWeeks.weekOf(startOfTerm, at.date)
        saved.any {
            name(it) == e.title && day(it) == at.date.dayOfWeek.ordinal + 1 &&
                minute(it) == at.hour * 60 + at.minute && weeks(it).getOrNull(week - 1) == '1'
        }
    }
}

/**
 * 把一条定时日程换成本学期的自建日程；全天的、跨天的、不在学期内的返回 null。
 * 节次只用来给存储层按节粗筛冲突，画的时候按分钟。
 */
fun SystemCalendarEvent.toCustomCourse(
    accountId: String,
    termCode: String,
    startOfTerm: LocalDate,
    weeks: Int,
    zone: TimeZone = CampusTimeZone,
): CustomCourse? {
    if (allDay) return null
    val from = begin.toLocalDateTime(zone)
    val slice = calendarSlicesOn(from.date, listOf(this), zone).singleOrNull()?.takeIf { !it.allDay && it.dayCount == 1 } ?: return null
    val week = TermWeeks.weekOf(startOfTerm, from.date)
    if (week !in 1..weeks) return null
    val summer = XjtuTime.isSummerTime(from.date.monthNumber)
    val endMinute = slice.drawnEndMinute
    val startSection = kotlin.math.floor(XjtuTime.sectionScaleOf(slice.startMinute, summer)).toInt().coerceIn(1, MAX_SECTIONS)
    val endSection = (kotlin.math.ceil(XjtuTime.sectionScaleOf(endMinute, summer)).toInt() - 1).coerceIn(startSection, MAX_SECTIONS)
    return CustomCourse(
        accountId = accountId,
        courseName = title,
        location = location,
        weekBits = (1..weeks).joinToString("") { if (it == week) "1" else "0" },
        dayOfWeek = from.date.dayOfWeek.ordinal + 1,
        startSection = startSection,
        endSection = endSection,
        startMinuteOfDay = slice.startMinute,
        endMinuteOfDay = endMinute,
        termCode = termCode,
        note = encodeAgendaNote(""),
    )
}

/** 把若干条日程换成自建日程：同名同地同一格的合成一条，周次取并集。 */
fun List<SystemCalendarEvent>.toCustomCourses(
    accountId: String,
    termCode: String,
    startOfTerm: LocalDate,
    weeks: Int,
    zone: TimeZone = CampusTimeZone,
): List<CustomCourse> =
    mapNotNull { it.toCustomCourse(accountId, termCode, startOfTerm, weeks, zone) }
        .groupBy { listOf(it.courseName, it.location, it.dayOfWeek, it.startMinuteOfDay, it.endMinuteOfDay) }
        .values
        .map { same ->
            same.first().copy(weekBits = (0 until weeks).joinToString("") { i -> if (same.any { it.weekBits[i] == '1' }) "1" else "0" })
        }
