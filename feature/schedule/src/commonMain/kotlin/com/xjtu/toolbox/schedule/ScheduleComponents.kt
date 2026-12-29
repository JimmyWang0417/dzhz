package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.schedule.WeekSpan
import io.github.dzhz.ui.schedule.WeekShift
import io.github.dzhz.ui.schedule.WeekRow
import io.github.dzhz.ui.schedule.WeekItemMenu
import io.github.dzhz.ui.schedule.WeekItem
import io.github.dzhz.ui.schedule.WeekGrid
import io.github.dzhz.ui.schedule.WeekDay
import androidx.compose.foundation.ScrollState
import kotlinx.datetime.LocalDate


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import io.github.dzhz.ui.glass.GlassMenuScope

// 周表本身（排版、课格、翻页、长按、当前时间线）在组件库的 `WeekGrid`；这里只把课变成它认的样子。
//
// ⚠️ 小时常量与课程色在 schedule/CourseItems.kt、schedule/CourseColorMap.kt，别在本文件再声明一份。

val DAY_HEADERS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日") // l10n-ignore

/** 平时画到第几节。第 11 节（夏令 21:40–22:30）几乎不排课，有条目落到那里才加上。 */
private const val GRID_LAST_SECTION = 10

/** 叠加对比的好友课：包一层只为在排好的条目里认出它。节次课，起止按作息表查。 */
private class FriendSlot(val course: CourseItem) : ScheduleSlot by course

/**
 * 一格的身份：课程号 + 课名 + 星期 + 起止（节次和钟点）+ 周次。数据刷新后同一门课的格子还是这个键，
 * 课格的状态（锚点、按压）跟着课走，不会换到别的格子上（点开的详情弹层收起时缩回的还是它）。
 */
internal fun slotKey(slot: ScheduleSlot): String {
    val course = (slot as? FriendSlot)?.course ?: slot as? CourseItem
    return buildString {
        if (slot is FriendSlot) append("friend:")
        append(course?.courseCode.orEmpty()).append('|')
        append(slot.slotName).append('|')
        append(slot.slotDayOfWeek).append('|')
        append(slot.slotStartSection).append('-').append(slot.slotEndSection)
        if (course != null) {
            append('|').append(course.startMinuteOfDay).append('-').append(course.endMinuteOfDay)
            append('|').append(course.weekBits)
            append('|').append(course.courseType)
        }
    }
}

/** 一组格子各自的键；完全相同的两格（重复的数据）按出现次序补一个序号，键仍然两两不同（翻页要求唯一）。 */
internal fun slotKeys(slots: List<ScheduleSlot>): List<String> {
    val seen = HashMap<String, Int>()
    return slots.map { slot ->
        val key = slotKey(slot)
        val n = seen[key] ?: 0
        seen[key] = n + 1
        if (n == 0) key else "$key#$n"
    }
}

/** 某套作息的节次，一节一行。 */
internal fun sectionRows(summer: Boolean): List<WeekRow> = XjtuTime.getAllTimes(summer).map { (section, t) ->
    WeekRow("$section", t.start.hour * 60 + t.start.minute, t.end.hour * 60 + t.end.minute, optional = section > GRID_LAST_SECTION)
}

/**
 * 左轴标哪一套作息：默认跟这一周自己的令时；这一周跨了令时切换（5/1 起夏秋、10/1 起冬春）就按今天所在令时标，
 * 另一套当成换季的那几天。[weekDates] 为空是总览，按今天的。
 */
internal class WeekSeasons(weekDates: List<LocalDate>?, todaySummer: Boolean, strings: ScheduleStringsTable = ScheduleStrings.current) {
    private val days = weekDates?.map { XjtuTime.isSummerTime(it.monthNumber) }
    private val mixed = days != null && days.distinct().size > 1
    val summer: Boolean = if (mixed) todaySummer else days?.firstOrNull() ?: todaySummer
    val shift: WeekShift? = if (!mixed) null else
        WeekShift(sectionRows(!summer), days!!.indices.filter { days[it] != summer }.toSet(), mark = if (summer) strings.seasonWinterShort else strings.seasonSummerShort)

    /** 星期几（1–7）那天按哪套作息。 */
    fun summerOn(dayOfWeek: Int): Boolean = days?.getOrNull(dayOfWeek - 1) ?: summer
}

/** 起止钟点按它那天的作息换算，节次课才总是正好盖住对应的行。 */
internal fun ScheduleSlot.clockOn(summer: Boolean): Pair<Int, Int> =
    ((this as? FriendSlot)?.course ?: this as? CourseItem ?: CourseItem(startSection = slotStartSection, endSection = slotEndSection)).clockMinutes(summer)

@Composable
fun ScheduleGrid(
    slots: List<ScheduleSlot>,
    allCourseNames: List<String>,
    showWeeks: Boolean = false,
    /** 是不是这一周：是才标今天、画当前时间线。 */
    isCurrentWeek: Boolean = false,
    weekDates: List<LocalDate>? = null,
    holidayNames: Map<LocalDate, String> = emptyMap(),
    /** 系统日历的全天日程：标在列头下面。 */
    allDayEvents: Map<LocalDate, List<String>> = emptyMap(),
    bottomPadding: Dp = 0.dp,
    /** 顶部留白，放在纵向滚动里面：顶栏是玻璃时，星期头和网格要能从它下面滚过去。 */
    topPadding: Dp = 0.dp,
    /** 排在星期头上面、跟着网格一起滚的一段（页面的提示与入口）。 */
    header: (@Composable () -> Unit)? = null,
    /** 这一格右上角要不要点标记，null = 不点。它在组合里被调用，调用方必须保证纯读内存。 */
    slotBadge: (ScheduleSlot) -> SlotMark? = { null },
    /** 叠加对比的好友课：垫在自己的课下面，不参与冲突分组。 */
    overlaySlots: List<CourseItem> = emptyList(),
    onOverlayClick: (CourseItem) -> Unit = {},
    /** 纵向滚动位置。各周和全学期共用一份时，切周不会跳回顶上。 */
    scrollState: ScrollState = rememberScrollState(),
    /** 长按一格出的预览和菜单，null = 这一格不响应长按。 */
    slotMenu: (ScheduleSlot) -> SlotMenu? = { null },
    onSlotClick: (ScheduleSlot) -> Unit = {},
) {
    val scheme = DzhzTheme.colors
    val strings = ScheduleStrings.current
    val lang = AppLocale.current
    val courseColors = rememberCourseColors(allCourseNames)
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val todaySummer = XjtuTime.isSummerTime()
    val seasons = remember(weekDates, todaySummer, strings) { WeekSeasons(weekDates, todaySummer, strings) }
    val rows = remember(seasons) { sectionRows(seasons.summer) }

    // 按课认格子（不是按排在第几个）：数据刷新后按压、长出来的详情不会落到别的格子上
    val all = remember(slots, overlaySlots) { slots + overlaySlots.map(::FriendSlot) }
    val byKey = remember(all) { slotKeys(all).zip(all).toMap() }
    val items = byKey.map { (key, slot) ->
        val (from, to) = slot.clockOn(seasons.summerOn(slot.slotDayOfWeek))
        val course = slot as? CourseItem
        val friend = slot is FriendSlot
        val mark = if (friend) null else slotBadge(slot)
        WeekItem(
            key, slot.slotDayOfWeek - 1, from, to, slot.slotName,
            color = when {
                course?.isExam == true -> scheme.danger
                course?.isSystemCalendar == true -> SystemCalendarAccent
                else -> courseColors.colorOf(slot.slotName)
            },
            note = slot.slotLocation.let { if (it.isBlank() || friend) it else "@$it" },
            detail = formatWeekInfo(slot, showWeeks, strings),
            tag = slotTag(slot, strings).orEmpty(),
            // 没给颜色是正常出勤：跟着格子上的字走
            dot = mark?.let { it.color ?: Color.Unspecified },
            ghost = friend,
        )
    }

    val days = (1..7).map { isoDay ->
        val i = isoDay - 1
        val date = weekDates?.getOrNull(i)
        val holiday = date?.let(holidayNames::get)
        WeekDay(localizedWeekdayShort(isoDay, lang), holiday ?: date?.let { "${it.monthNumber}/${it.dayOfMonth}" }.orEmpty(), special = holiday != null)
    }
    val spans = remember(weekDates, allDayEvents, scheme.danger) {
        weekDates?.let { allDayBars(it, allDayEvents) }.orEmpty().map { bar ->
            WeekSpan(bar.title, bar.start, bar.end, if (bar.title.startsWith(ExamSchedule.ALL_DAY_EXAM_PREFIX)) scheme.danger else SystemCalendarAccent)
        }
    }
    WeekGrid(
        days, rows, items,
        onClick = { item -> byKey[item.key]?.let { if (it is FriendSlot) onOverlayClick(it.course) else onSlotClick(it) } },
        modifier = Modifier.fillMaxSize(),
        shift = seasons.shift,
        today = if (isCurrentWeek) campusNow.date.dayOfWeek.ordinal else -1,
        now = if (isCurrentWeek) campusNow.time.let { it.hour * 60 + it.minute } else -1,
        spans = spans,
        topPadding = topPadding, bottomPadding = bottomPadding, scrollState = scrollState,
        menu = { item -> byKey[item.key]?.let(slotMenu)?.let { menu -> WeekItemMenu({ menu.preview(item.color) }, menu.items) } },
        header = header,
    )
}

private fun formatWeekInfo(slot: ScheduleSlot, showWeeks: Boolean, strings: ScheduleStringsTable): String {
    if (!showWeeks) return ""
    val weeks = (slot as? CourseItem)?.getWeeks().orEmpty()
    return if (weeks.isEmpty()) "" else strings.weekRangeShort(TermWeeks.formatRanges(weeks))
}

private fun slotTag(slot: ScheduleSlot, strings: ScheduleStringsTable): String? = (slot as? CourseItem)?.let {
    if (it.isExam) strings.tagExam else if (it.isSystemCalendar) strings.tagCalendar else null
}

/**
 * 课格右上角的标记。[color] 为 null = 中性，由课格挑一个跟底色对比的颜色；
 * 给了颜色就是警示，按给的画。网格不知道点代表什么，含义由调用方定义。
 */
data class SlotMark(val color: Color? = null)

/**
 * 长按一格：[preview] 是浮起来的那张大一点的（参数是这一格的颜色），[items] 是菜单。
 * [items] 的参数等同于点这一格，详情照样从这一格长出来。
 */
class SlotMenu(val preview: @Composable (Color) -> Unit, val items: GlassMenuScope.(openDetail: () -> Unit) -> Unit)

/** 全天日程在周里的一根横条：[start]..[end] 是周内列号（含两端），[lane] 是第几行。 */
internal data class AllDayBar(val title: String, val start: Int, val end: Int, val lane: Int)

/** 同名事件连续几天并成一根横条，再按起始列贪心排行（不重叠的共用一行）。 */
internal fun allDayBars(weekDates: List<LocalDate>, events: Map<LocalDate, List<String>>): List<AllDayBar> {
    val spans = mutableListOf<Triple<String, Int, Int>>()
    weekDates.forEachIndexed { i, date ->
        for (title in events[date].orEmpty().distinct()) {
            val prev = weekDates.getOrNull(i - 1)
            if (prev != null && title in events[prev].orEmpty()) continue
            var end = i
            while (end + 1 < weekDates.size && title in events[weekDates[end + 1]].orEmpty()) end++
            spans += Triple(title, i, end)
        }
    }
    val laneEnds = mutableListOf<Int>()
    return spans.sortedWith(compareBy({ it.second }, { -it.third })).map { (title, start, end) ->
        val lane = laneEnds.indexOfFirst { it < start }.takeIf { it >= 0 } ?: laneEnds.size.also { laneEnds += -1 }
        laneEnds[lane] = end
        AllDayBar(title, start, end, lane)
    }
}
