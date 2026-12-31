package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 首页用到的本学期课表：教务课加自建日程。各端共用这一次读取，只读本机缓存，不发请求。 */
class HomeSchedule private constructor(
    private val now: LocalDateTime,
    /** 开学日期；没同步过课表、或缓存里缺这一项时为 null。 */
    val start: LocalDate?,
    /** 教务课和自建日程。 */
    val courses: List<CourseItem>,
    val custom: List<CustomCourse>,
    val holidays: Set<LocalDate>,
) {
    /** 课表还没同步过，与「接下来真没课」不是一回事，首页的说法不同。 */
    val missing: Boolean get() = start == null

    /** 教学周；0 = 算不出来。 */
    val weekNumber: Int = HomeHero.weekNumber(start, now.date)

    val weatherDay: HomeWeatherDay? = HomeWeatherDay.from(now.date, start, courses, holidays)

    /** 下一项安排。[extra] 是只参与这一格的日程（安卓的系统日历）。 */
    fun nextUp(extra: List<CourseItem> = emptyList()): HomeNextUp? = HomeHero.find(
        courses = courses + extra,
        startOfTerm = start,
        holidayDates = holidays,
        now = now,
        route = AppRoute.Schedule,
    )

    companion object {
        /** [readCustom] 按学期取这个账号的自建日程；读不出来时照样给教务课。 */
        suspend fun read(
            cache: ScheduleCacheStore,
            now: LocalDateTime,
            readHolidays: (ScheduleCacheStore) -> Set<LocalDate>,
            rememberCourseNames: Boolean = true,
            readCustom: suspend (termCode: String) -> List<CustomCourse>,
        ): HomeSchedule {
            // 本学期统一认 readCurrentTerm：学期列表第一个可能是教务已挂出的下学期
            val schedule = ScheduleCache.readCurrentTermSchedule(cache, rememberCourseNames)
            val start = schedule?.start ?: return HomeSchedule(now, null, emptyList(), emptyList(), emptySet())
            val custom = try {
                readCustom(schedule.code)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            return HomeSchedule(now, start, schedule.courses + custom.map { it.toCourseItem() }, custom, readHolidays(cache))
        }
    }
}
