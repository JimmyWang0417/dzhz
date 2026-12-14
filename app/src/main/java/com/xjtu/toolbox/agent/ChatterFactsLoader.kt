package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx
import android.content.Context
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.HolidayApi
import java.time.LocalDate

/**
 * 从本地缓存拼出 [ChatterFacts]。学期与周次和桌面小组件同一口径（[com.xjtu.toolbox.schedule.LocalAgenda]），
 * 但只读磁盘、不读 Room：点一下屁岱就在主线程上要出气泡，不能等，所以自建日程不算在内——
 * 闲话说错一句「今天没课」的代价很小。任何一步读不到就返回对应字段为空，绝不抛异常。
 */
internal object ChatterFactsLoader {

    /** [loaded] 给了就用（屁岱首屏在后台线程已读过一份，含自建日程），不再读一遍。 */
    fun load(
        ctx: Context,
        today: LocalDate = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId),
        loaded: com.xjtu.toolbox.schedule.TermAgenda? = null,
    ): ChatterFacts = runCatching {
        val holidays = HolidayApi.peekCached(com.xjtu.toolbox.data.DataCache(ctx)).mapKeys { it.key.toJavaTime() }
        val nextHoliday = nextHoliday(holidays, today)

        val agenda = loaded ?: com.xjtu.toolbox.schedule.LocalAgenda.load(ctx, withCustom = false)

        fun coursesOn(date: LocalDate): List<CourseItem> =
            if (agenda?.start == null) emptyList() else agenda.coursesOn(date.toKx())

        ChatterFacts(
            today = coursesOn(today).map { ChatterFacts.Slot(it.courseName, it.startSection, it.endSection) },
            tomorrowFirstSection = coursesOn(today.plusDays(1)).firstOrNull()?.startSection,
            todayHoliday = holidays[today],
            nextHoliday = nextHoliday,
        )
    }.getOrDefault(ChatterFacts())

    /**
     * 两周内下一段假期的名字和距今天数。假期表是逐日展开的，只认每段假期的第一天，
     * 否则放假当中会算出「距中秋节 1 天」。
     */
    internal fun nextHoliday(holidays: Map<LocalDate, String>, today: LocalDate): Pair<String, Int>? =
        (1..14).firstNotNullOfOrNull { d ->
            val date = today.plusDays(d.toLong())
            val name = holidays[date] ?: return@firstNotNullOfOrNull null
            if (holidays[date.minusDays(1)] == name) null else name to d
        }
}
