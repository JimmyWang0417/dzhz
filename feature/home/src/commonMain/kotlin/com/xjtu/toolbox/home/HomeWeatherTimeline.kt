package com.xjtu.toolbox.home

import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.schedule.isSystemCalendar
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.rainDuring
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** 各端沿用首页已有的课表和节假日缓存，不把系统日历、考试或普通待办当成课程。 */
data class HomeWeatherDay(
    val date: LocalDate,
    val courses: List<CourseItem>,
    /** 课、自建日程和排进课表的考试占着的时段，分钟。 */
    val busy: List<IntRange> = emptyList(),
) {
    /** 把只占时间、不算课的也算进来（安卓的系统日历）；[extra] 按 [startOfTerm] 起的周次取今天的。 */
    fun alsoBusy(extra: List<CourseItem>, startOfTerm: LocalDate): HomeWeatherDay {
        val week = TermWeeks.weekOf(startOfTerm, date)
        val summer = XjtuTime.isSummerTime(date.month.ordinal + 1)
        val today = extra.filter { it.dayOfWeek == date.dayOfWeek.ordinal + 1 && it.isInWeek(week) }
        return copy(busy = busy + today.mapNotNull { item -> item.lesson(summer)?.let { it.start until it.end } })
    }

    companion object {
        fun from(
            date: LocalDate,
            startOfTerm: LocalDate?,
            courses: List<CourseItem>,
            holidays: Set<LocalDate>,
        ): HomeWeatherDay? {
            val week = TermWeeks.weekOf(startOfTerm ?: return null, date)
            if (week <= 0) return null
            val today = courses.filter {
                it.dayOfWeek == date.dayOfWeek.ordinal + 1 && it.isInWeek(week) && !it.isSystemCalendar && (date !in holidays || it.isUserCreated)
            }
            val summer = XjtuTime.isSummerTime(date.month.ordinal + 1)
            return HomeWeatherDay(
                date, today.filter { !it.isExam && !it.isAgenda },
                busy = today.mapNotNull { item -> item.lesson(summer)?.let { it.start until it.end } },
            )
        }
    }
}

internal data class WeatherMoment(
    val date: LocalDate,
    val minute: Int,
    val kind: Kind,
    val title: String,
    val detail: String = "",
    val rain: Boolean = false,
) {
    enum class Kind { FORECAST, END, WALK, START }
}

/** 有课程但没有可展示的逐时预报时，仍保留课程并明确提示降雨信息缺失。 */
internal fun List<WeatherMoment>.coursesWithoutForecast(): Boolean =
    isNotEmpty() && none { it.kind == WeatherMoment.Kind.FORECAST }

private data class Lesson(val course: CourseItem, val start: Int, val end: Int)

private fun CourseItem.lesson(summer: Boolean): Lesson? {
    val timed = startMinuteOfDay in 0 until CourseItem.MINUTES_PER_DAY &&
        endMinuteOfDay in (startMinuteOfDay + 1)..CourseItem.MINUTES_PER_DAY
    if (!timed) {
        // 旧版自定义课程用每小时一格的作息，不能用学校第 11 节截断。
        val lastSection = if (isUserCreated) MAX_SECTIONS else XjtuTime.getAllTimes(summer).last().first
        if (startSection !in 1..lastSection || endSection !in startSection..lastSection) return null
    }
    val (start, end) = clockMinutes(summer)
    return Lesson(this, start, end)
}

/** 同校区跨楼沿用「该出发」的步行估算和三分钟余量，最早从下课起算。 */
private fun walk(previous: Lesson, next: Lesson, weather: CampusWeather, date: LocalDate, now: Instant): WeatherMoment? {
    if (previous.end >= next.start) return null
    val from = previous.course.location.takeIf { it.isNotBlank() }?.let { CampusMaps.find(it) } ?: return null
    val to = next.course.location.takeIf { it.isNotBlank() }?.let { CampusMaps.find(it) } ?: return null
    if (from.first.campus != to.first.campus || from.second == to.second) return null
    val strings = HomeStrings.current
    val minutes = CampusMaps.walkMinutes(from.second, to.second)
    val leave = maxOf(previous.end, next.start - minutes - 3)
    return WeatherMoment(
        date, leave, WeatherMoment.Kind.WALK, strings.weatherWalkTo(to.second.name),
        strings.weatherWalkFromDetail(from.second.name, minutes),
        weather.rainDuring(date, leave, next.start, now),
    )
}

/** 逐时预报保留后续日期，课程只叠加今天。降雨时段由公共天气规则解释，避免整点错一小时。 */
internal fun weatherTimeline(weather: CampusWeather, day: HomeWeatherDay?, now: Instant): List<WeatherMoment> {
    if (!weather.isUsable(now)) return emptyList()
    val today = now.toLocalDateTime(CampusTimeZone).date
    val rows = mutableListOf<WeatherMoment>()
    for (reading in weather.hourly) {
        val time = reading.campusTime
        if (time.date < today) continue
        rows += WeatherMoment(time.date, time.hour * 60 + time.minute, WeatherMoment.Kind.FORECAST,
            reading.shownLabel ?: continue)
    }
    if (day != null && day.date == today) {
        val strings = HomeStrings.current
        val summer = XjtuTime.isSummerTime(today.month.ordinal + 1)
        val lessons = day.courses.mapNotNull { it.lesson(summer) }.sortedBy { it.start }
        var latest: Lesson? = null
        for (lesson in lessons) {
            val (course, start, end) = lesson
            // 上课前和下课后各看十分钟，不把整堂课中途的雨算成出行提醒。
            rows += WeatherMoment(today, start, WeatherMoment.Kind.START, strings.weatherClassStart(course.courseName),
                course.location, weather.rainDuring(today, maxOf(0, start - 10), start, now))
            rows += WeatherMoment(today, end, WeatherMoment.Kind.END, strings.weatherClassEnd(course.courseName),
                course.location, weather.rainDuring(today, end, minOf(1440, end + 10), now))
            // 课表可能有重叠，出发点取此前最晚下课的教室。
            val previous = latest
            if (previous != null) walk(previous, lesson, weather, today, now)?.let { rows += it }
            if (previous == null || end >= previous.end) latest = lesson
        }
    }
    return rows.sortedWith(compareBy({ it.date }, { it.minute }, { it.kind.ordinal }))
}
