package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.calendarSlicesOn
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarRules
import kotlinx.coroutines.CancellationException
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** 宿主负责验权并提供当前账号的日程。仅按校园日期输出标题、时段和非空地点。 */
fun systemCalendarNote(
    from: LocalDate,
    days: Int,
    startDate: LocalDate,
    events: List<SystemCalendarEvent>,
    saved: List<CustomCourse>,
): String {
    val remaining = events.withoutSaved(saved, startDate)
    if (remaining.isEmpty()) return ""
    val lines = (0 until days).flatMap { offset ->
        val day = from.plus(offset, DateTimeUnit.DAY)
        calendarSlicesOn(day, remaining).map { slice ->
            val time = when {
                slice.allDay -> "全天"
                slice.endMinute > slice.startMinute -> "${minuteOfDayText(slice.startMinute)}–${minuteOfDayText(slice.endMinute)}"
                else -> minuteOfDayText(slice.startMinute)
            }
            listOfNotNull(slice.event.title, "$day $time", slice.event.location.ifBlank { null }).joinToString("｜")
        }
    }
    return if (lines.isEmpty()) "" else "系统日历：\n" + lines.joinToString("\n")
}

/** One schedule tool call, with no permission requests or persistent copy of calendar entries. */
class ReviewedCalendarNote(
    private val preferences: SystemCalendarPreferences,
    private val current: () -> Boolean,
    private val foreground: () -> Any?,
    private val revision: () -> Long,
    private val readScope: suspend () -> String?,
    private val events: suspend (Instant, Instant) -> List<SystemCalendarEvent>,
    private val custom: suspend (String) -> List<CustomCourse>,
) {
    private var guard: (suspend () -> Unit)? = null

    suspend fun read(from: LocalDate, days: Int, term: String, startDate: LocalDate): String {
        if (days != 1 && days != 7) return ""
        val session = foreground() ?: return ""
        val version = revision()
        fun enabled() = current() && foreground() === session && version == revision() &&
            preferences.enabled && preferences.shareWithAgent
        if (!enabled()) return ""
        val scope = readScope() ?: return ""
        fun checkActive() {
            if (!enabled()) throw CancellationException("日历设置或账号已变化")
        }
        checkActive()
        val (begin, end) = SystemCalendarRules.queryWindow(from, days)
        val rows = events(begin, end)
        checkActive()
        if (rows.isEmpty()) return ""
        val text = systemCalendarNote(from, days, startDate, rows, custom(term))
        checkActive()
        if (text.isNotEmpty()) {
            val validate: suspend () -> Unit = {
                checkActive()
                if (scope != readScope()) throw CancellationException("日历权限已变化")
                checkActive()
            }
            validate()
            guard = validate
        }
        return text
    }

    fun protect(result: ScheduleAgentResult): ScheduleAgentResult {
        val validate = guard ?: return result
        val prior = result.checkBeforeSend
        return result.copy(checkBeforeSend = { prior?.invoke(); validate() })
    }
}
