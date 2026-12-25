package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.schedule.encodeAgendaNote
import com.xjtu.toolbox.schedule.parseWeeksString
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlin.math.ceil
import kotlin.math.floor

/** 仅计算当前学期的候选条目。确认、冲突处理和写入仍由宿主负责。 */
sealed interface AgentScheduleEventPlan {
    class Invalid(val reply: String) : AgentScheduleEventPlan

    class Ready internal constructor(
        val event: CustomCourse,
        val weeks: List<Int>,
        private val summerOnDate: Boolean,
    ) : AgentScheduleEventPlan {
        /** 正式课用目标日期的冬夏作息。首尾相接不冲突，周次交集由日程模块判断。 */
        fun overlapsOfficialTime(course: CourseItem): Boolean {
            if (course.dayOfWeek != event.dayOfWeek) return false
            val (start, end) = course.clockMinutes(summerOnDate)
            return event.startMinuteOfDay < end && start < event.endMinuteOfDay
        }
    }
}

/** 输入已经过工具的标题、日期和钟点校验。与原日程编辑器一致，落库节次按当前作息换算。 */
fun agentScheduleEventPlan(
    accountId: String, termCode: String, termStart: LocalDate, day: LocalDate,
    title: String, startMinute: Int, endMinute: Int, location: String?, note: String?, weeks: String?,
    summerNow: Boolean, createdAt: Long,
): AgentScheduleEventPlan {
    val maxWeeks = 20
    val week = TermWeeks.weekOf(termStart, day)
    if (week !in 1..maxWeeks) {
        return AgentScheduleEventPlan.Invalid(
            ToolReply.outOfRange("date", "current term $termCode, weeks 1-$maxWeeks (from $termStart)"),
        )
    }
    val selected = weeks?.takeIf { it.isNotBlank() }
        ?.let { parseWeeksString(it).filter { w -> w in 1..maxWeeks } }
        ?.ifEmpty { return AgentScheduleEventPlan.Invalid(ToolReply.badFormat("weeks", "如 3-5,8，范围 1-$maxWeeks")) }
        ?: listOf(week)

    val first = floor(XjtuTime.sectionScaleOf(startMinute, summerNow)).toInt().coerceIn(1, MAX_SECTIONS)
    val last = (ceil(XjtuTime.sectionScaleOf(endMinute, summerNow)).toInt() - 1).coerceIn(first, MAX_SECTIONS)
    val event = CustomCourse(
        accountId = accountId, courseName = title, location = location?.trim().orEmpty(),
        weekBits = (1..maxWeeks).joinToString("") { if (it in selected) "1" else "0" },
        dayOfWeek = day.dayOfWeek.isoDayNumber, startSection = first, endSection = last,
        startMinuteOfDay = startMinute, endMinuteOfDay = endMinute,
        termCode = termCode, note = encodeAgendaNote(note.orEmpty()), createdAt = createdAt,
    )
    return AgentScheduleEventPlan.Ready(event, selected, XjtuTime.isSummerTime(day.month.number))
}
