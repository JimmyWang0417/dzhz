package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable

/** 冲突提示里用的周次描述：连续的周合并成区间，如「第 3–5、8 周」。 */
fun CustomCourseConflicts.describeWeeks(weeks: List<Int>, strings: ScheduleStringsTable = ScheduleStrings.current): String {
    if (weeks.isEmpty()) return ""
    val ranges = TermWeeks.formatRanges(weeks, sep = strings.weeksListSep, dash = "–")
    return if (weeks.size == 1) strings.weekSingle(ranges) else strings.weeksList(ranges)
}
