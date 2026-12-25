package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.minuteOfDayText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * Pure-KMP planner for bounded exact-time HarmonyOS schedule proxy reminders.
 *
 * Notification IDs strictly stay within `0x810000..0x81000f`, disjoint from
 * plugins (`0x500000..0x6fffff`), local self-todo/study-seat (`0x700000..0x7fffff`),
 * and agent alarms (`0x800000..0x80ffff`).
 */
object ScheduleProxyReminderPlan {
    const val PROXY_BASE = 0x810000
    const val PROXY_MAX = 0x81000f
    const val MAX_PROXY_REMINDERS = 12
    const val HORIZON_MS = 72L * 3_600_000L
    const val MIN_LEAD_MS = 60_000L
    const val DEFAULT_COURSE_LEAD_MS = 15L * 60_000L
    const val DEFAULT_EXAM_LEAD_MS = 15L * 60_000L
    const val DEFAULT_CLICK_URI = "xjtu://schedule"
    private const val MAX_TITLE_LEN = 80
    private const val MAX_TEXT_LEN = 160
    private val CLICK_URI_PATTERN = Regex("^xjtu://[a-z_]{1,32}$")

    data class ScheduleProxyEvent(
        val triggerAtMs: Long,
        val title: String,
        val text: String,
        val key: String,
        val clickUri: String = DEFAULT_CLICK_URI,
    )

    data class PlannedProxyReminder(
        val id: Int,
        val key: String,
        val deadlineMs: Long,
        val title: String,
        val text: String,
        val clickUri: String,
    )

    fun planProxyReminders(
        events: List<ScheduleProxyEvent>,
        nowMs: Long,
    ): List<PlannedProxyReminder> {
        val minTrigger = nowMs + MIN_LEAD_MS
        val maxTrigger = nowMs + HORIZON_MS
        return events.asSequence()
            .filter { it.triggerAtMs in minTrigger..maxTrigger }
            .filter { it.title.isNotBlank() && it.clickUri.matches(CLICK_URI_PATTERN) }
            .sortedWith(compareBy<ScheduleProxyEvent> { it.triggerAtMs }.thenBy { it.key })
            .distinctBy { it.key }
            .take(MAX_PROXY_REMINDERS)
            .mapIndexed { index, event ->
                val id = PROXY_BASE + index
                check(id in PROXY_BASE..PROXY_MAX)
                PlannedProxyReminder(
                    id = id,
                    key = event.key,
                    deadlineMs = event.triggerAtMs,
                    title = event.title.trim().take(MAX_TITLE_LEN),
                    text = event.text.trim().take(MAX_TEXT_LEN),
                    clickUri = event.clickUri,
                )
            }
            .toList()
    }

    fun encodeProxyReminders(items: List<PlannedProxyReminder>): String = buildJsonArray {
        items.take(MAX_PROXY_REMINDERS).forEach { item ->
            addJsonObject {
                put("id", item.id)
                put("key", item.key)
                put("deadlineMs", item.deadlineMs)
                put("title", item.title.take(MAX_TITLE_LEN))
                put("text", item.text.take(MAX_TEXT_LEN))
                put("clickUri", item.clickUri)
            }
        }
    }.toString()

    fun eventsFromSchedule(
        courses: List<CourseItem>,
        termStart: LocalDate?,
        exams: List<ExamItem>,
        holidays: Set<LocalDate>,
        nowMs: Long,
        digest: (String) -> String,
        courseLeadMs: Long = DEFAULT_COURSE_LEAD_MS,
        examLeadMs: Long = DEFAULT_EXAM_LEAD_MS,
    ): List<ScheduleProxyEvent> {
        val minTrigger = nowMs + MIN_LEAD_MS
        val maxTrigger = nowMs + HORIZON_MS
        val startDate = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(CampusTimeZone).date
        val endDate = Instant.fromEpochMilliseconds(maxTrigger).toLocalDateTime(CampusTimeZone).date
        val events = mutableListOf<ScheduleProxyEvent>()

        var date = startDate
        while (date <= endDate) {
            val week = termStart?.let { TermWeeks.weekOf(it, date) }
            if (week != null) {
                val dayStartMs = date.atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()
                val summer = XjtuTime.isSummerTime(date.month.ordinal + 1)
                val dayOfWeek = date.dayOfWeek.isoDayNumber
                for (course in courses) {
                    if (course.courseName.isBlank() || course.isExam) continue
                    if (!course.isInWeek(week) || course.dayOfWeek != dayOfWeek) continue
                    if (date in holidays && !course.isUserCreated) continue
                    val (startMin, _) = course.clockMinutes(summer)
                    if (startMin !in 0 until CourseItem.MINUTES_PER_DAY) continue
                    val startAtMs = dayStartMs + startMin * 60_000L
                    val triggerAtMs = startAtMs - courseLeadMs
                    if (triggerAtMs !in minTrigger..maxTrigger) continue
                    val label = if (course.isAgenda) "日程提醒" else "上课提醒"
                    val title = "$label · ${course.courseName}".take(MAX_TITLE_LEN)
                    val text = listOfNotNull(
                        "${minuteOfDayText(startMin)} 开始",
                        course.location.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").take(MAX_TEXT_LEN)
                    val key = digest("sched-course|$date|${course.courseCode}|${course.courseName}|$startAtMs").lowercase()
                    events.add(ScheduleProxyEvent(triggerAtMs, title, text, key, DEFAULT_CLICK_URI))
                }
            }
            date = date.plus(1, DateTimeUnit.DAY)
        }

        for (exam in exams) {
            if (exam.courseName.isBlank()) continue
            val examDate = ExamCountdown.parseDate(exam.examDate) ?: continue
            if (examDate < startDate || examDate > endDate) continue
            val examStart = ExamCountdown.startTimeOf(exam) ?: continue
            val startAtMs = campusEpochMsOf(LocalDateTime(examDate, examStart))
            val triggerAtMs = startAtMs - examLeadMs
            if (triggerAtMs !in minTrigger..maxTrigger) continue
            val startMin = examStart.hour * 60 + examStart.minute
            val title = "考试提醒 · ${exam.courseName}".take(MAX_TITLE_LEN)
            val text = listOfNotNull(
                "${minuteOfDayText(startMin)} 开考",
                exam.location.takeIf { it.isNotBlank() },
                exam.seatNumber.takeIf { it.isNotBlank() }?.let { "${it}号" },
            ).joinToString(" · ").take(MAX_TEXT_LEN)
            val key = digest("sched-exam|$examDate|${exam.courseCode}|${exam.courseName}|$startAtMs").lowercase()
            events.add(ScheduleProxyEvent(triggerAtMs, title, text, key, DEFAULT_CLICK_URI))
        }

        return events
    }
}
