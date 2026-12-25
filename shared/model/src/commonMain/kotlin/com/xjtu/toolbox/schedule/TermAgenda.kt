package com.xjtu.toolbox.schedule

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/**
 * 本学期「某天有什么课」的同一口径：桌面小组件、智能卡片、首页、屁岱都从这里取，和课表页对得上。
 *
 * 学期只认 [ScheduleCache.readCurrentTerm]（与课表页同一个键）。本学期教务没排课也是本学期，
 * 不会退回上一个有课的学期；自建日程跟着学期一起读。
 */
class TermAgenda(
    val termCode: String,
    /** 教务课 + 自建日程。 */
    val courses: List<CourseItem>,
    val start: LocalDate?,
    /** 学期周数，含排在教学周之后的考试周。 */
    val totalWeeks: Int,
    val holidays: Map<LocalDate, String> = emptyMap(),
    /** 教务课表落过盘（空表也算）；为 false 时「没课」说不准，应提示去同步而不是说没课。 */
    val synced: Boolean = true,
) {
    /** [date] 在第几周（不封顶，用来按周筛课）；没有开学日期为 null。 */
    fun rawWeekOf(date: LocalDate): Int? = start?.let { TermWeeks.weekOf(it, date) }

    /** 显示用的周次：只在学期内（第 1 周到 [totalWeeks]）给数字，否则 null。 */
    fun weekOf(date: LocalDate): Int? = rawWeekOf(date)?.takeIf { it in 1..totalWeeks }

    /** 周次那一格的文字：学期内「第 N 周」，开学前「未开学」，结束后「假期中」，算不出为空。 */
    fun weekLabel(date: LocalDate): String {
        val raw = rawWeekOf(date) ?: return ""
        return when {
            raw <= 0 -> "未开学"
            raw > totalWeeks -> "假期中"
            else -> "第${raw}周"
        }
    }

    /**
     * 那天的课（教务课与自建日程），按节次排（要精确钟点用 [CourseItem.clockMinutes]）。放假只滤掉教务课，自建日程照常；
     * 没有开学日期算不出周次时，给出同星期的全部课，总好过一片空白。
     */
    fun coursesOn(date: LocalDate): List<CourseItem> {
        val week = rawWeekOf(date)
        val holiday = date in holidays
        return courses
            .filter { it.dayOfWeek == date.dayOfWeek.isoDayNumber }
            .filter { !holiday || it.isUserCreated }
            .filter { week == null || it.isInWeek(week) }
            .sortedWith(compareBy({ it.startSection }, { it.startMinuteOfDay }))
    }

    companion object {
        /** 读本地缓存拼出本学期；还没同步过学期返回 null。[custom] 为 null 时不含自建日程。 */
        suspend fun load(
            cache: ScheduleCacheStore,
            custom: CustomCourseStore?,
            accountId: String?,
            holidays: Map<LocalDate, String> = emptyMap(),
            rememberCourseNames: Boolean = true,
        ): TermAgenda? {
            val term = ScheduleCache.readCurrentTerm(cache) ?: return null
            val own = if (custom == null || accountId.isNullOrBlank()) emptyList()
            else try {
                custom.getByTerm(accountId, term).map { it.toCourseItem() }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            return fromCache(cache, term, own, holidays, rememberCourseNames)
        }

        /** 已订阅自建课程的页面可直接传入当前快照，避免再查询一次。 */
        fun fromCache(
            cache: ScheduleCacheStore,
            term: String,
            own: List<CourseItem>,
            holidays: Map<LocalDate, String>,
            rememberCourseNames: Boolean = true,
        ): TermAgenda {
            val school = ScheduleCache.readCourses(cache, term, rememberCourseNames)
            val courses = school.orEmpty() + own
            val start = ScheduleCache.readStartDate(cache, term)
            // 考试周常排在最后一个教学周之后：算进学期，考试那几天不写成「假期中」
            val examWeeks = ExamSchedule.maxWeekOf(ScheduleCache.readExams(cache, term).orEmpty(), start)
            val weeks = maxOf(ScheduleCache.totalWeeks(cache, term, courses), examWeeks)
            return TermAgenda(
                termCode = term,
                courses = courses,
                start = start,
                totalWeeks = weeks.takeIf { it > 0 } ?: TermWeeks.DEFAULT_TOTAL_WEEKS,
                holidays = holidays,
                synced = school != null,
            )
        }
    }
}
