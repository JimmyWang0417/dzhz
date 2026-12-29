package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.safeDocumentName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** 仅节假日读取可以回退；取消、切号和分享失败都不能触发第二次分享。 */
internal suspend fun shareScheduleIcs(
    host: ScheduleHost,
    courses: List<CourseItem>,
    start: LocalDate,
    term: String,
    current: () -> Boolean,
    warn: (String) -> Unit,
) {
    currentCoroutineContext().ensureActive()
    if (!current()) return
    val cache = host.cache(host.login.accountId.ifEmpty { null })
    val holidays = withContext(host.io) {
        if (host.isOnline()) {
            try {
                return@withContext host.holidays.refresh(cache).keys
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            }
        }
        try {
            host.holidays.peekCached(cache).keys
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptySet()
        }
    }
    if (!current()) return
    val ics = withContext(host.io) { ScheduleExport.generateIcs(courses, start, term, holidays) }
    currentCoroutineContext().ensureActive()
    if (!current()) return
    if (holidays.isEmpty()) warn(ScheduleStrings.current.scheduleExportHolidayDataUnavailableExportingCurrent)
    host.shareFile(ics, safeDocumentName(ScheduleStrings.current.icsExportFileName(term)), "text/calendar", current)
}

/** ICS 日历文件的文本生成（纯逻辑，不落盘、不分享）。 */
object ScheduleExport {

    // ════════════════════════════════════════════
    //  ICS 日历文件导出
    // ════════════════════════════════════════════

    /**
     * 生成 ICS 日历内容
     * @param courses 课程列表
     * @param startOfTerm 教务下发的学期开始日期（不必是周一，按所在周的周一算）
     * @param termName 学期名称（用于日历名）
     * @param holidayDates 忽略的节假日（若不忽略则传空或过滤为 null）
     */
    fun generateIcs(
        courses: List<CourseItem>,
        startOfTerm: LocalDate,
        termName: String,
        holidayDates: Set<LocalDate> = emptySet(),
        strings: ScheduleStringsTable = ScheduleStrings.current,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("BEGIN:VCALENDAR")
        sb.appendLine("VERSION:2.0")
        sb.appendLine("PRODID:-//XJTUToolBox//Schedule//CN")
        sb.appendLine("CALSCALE:GREGORIAN")
        sb.appendLine("X-WR-CALNAME:${escapeIcs(strings.icsCalName(termName))}")
        sb.appendLine("X-WR-TIMEZONE:Asia/Shanghai")

        // 嵌入时区定义
        sb.appendLine("BEGIN:VTIMEZONE")
        sb.appendLine("TZID:Asia/Shanghai")
        sb.appendLine("BEGIN:STANDARD")
        sb.appendLine("DTSTART:19700101T000000")
        sb.appendLine("TZOFFSETFROM:+0800")
        sb.appendLine("TZOFFSETTO:+0800")
        sb.appendLine("END:STANDARD")
        sb.appendLine("END:VTIMEZONE")

        for (course in courses) {
            val weeks = course.getWeeks()
            if (weeks.isEmpty()) continue

            for (week in weeks) {
                val courseDate = TermWeeks.dateOf(startOfTerm, week, course.dayOfWeek)

                // 节假日过滤：停的只是教务的课，自建日程照常导出
                if (!course.isUserCreated && holidayDates.contains(courseDate)) continue

                // 起止钟点和日程页画的是同一份（clockMinutes）：分钟级时间、老自建日程的整点、教务课的作息表
                val (startMinute, endMinute) = course.clockMinutes(XjtuTime.isSummerTime(courseDate.monthNumber))
                val startTime = startMinute / 60 to startMinute % 60
                val endTime = endMinute / 60 to endMinute % 60

                sb.appendLine("BEGIN:VEVENT")
                // UID 由课程和日期决定：重复导出、重复导入时日历软件能识别为同一个事件而不是叠加
                sb.appendLine("UID:${stableUid(course, courseDate)}@xjtu-toolbox")
                sb.appendLine("DTSTART;TZID=Asia/Shanghai:${icsStamp(courseDate, startTime.first, startTime.second)}")
                sb.appendLine("DTEND;TZID=Asia/Shanghai:${icsStamp(courseDate, endTime.first, endTime.second)}")
                sb.appendLine("SUMMARY:${escapeIcs(course.courseName)}")
                sb.appendLine("LOCATION:${escapeIcs(course.location)}")
                val desc = listOfNotNull(
                    course.teacher.takeIf { it.isNotBlank() }?.let { ScheduleStrings.current.icsDescTeacher(it) },
                    course.courseType.takeIf { it.isNotEmpty() }?.let { ScheduleStrings.current.icsDescType(it) },
                    if (course.isAgenda) null else ScheduleStrings.current.icsDescSections(course.startSection, course.endSection),
                    ScheduleStrings.current.icsDescWeek(week),
                ).joinToString("\n")
                sb.appendLine("DESCRIPTION:${escapeIcs(desc)}")
                // 课程和自建日程都提前 15 分钟提醒
                sb.appendLine("BEGIN:VALARM")
                sb.appendLine("ACTION:DISPLAY")
                val reminder = if (course.isAgenda) ScheduleStrings.current.heroEtaSoon else ScheduleStrings.current.scheduleExportClassStartsSoon
                sb.appendLine("DESCRIPTION:${escapeIcs(course.courseName)} $reminder")
                sb.appendLine("TRIGGER:-PT15M")
                sb.appendLine("END:VALARM")
                sb.appendLine("END:VEVENT")
            }
        }

        sb.appendLine("END:VCALENDAR")
        return sb.toString()
    }

    /**
     * 节次 → 时间映射（复用 XjtuTime，自动区分冬/夏时间）
     * @param courseDate 上课日期（用于判断冬夏时间）
     */
    /** `yyyyMMdd'T'HHmmss`（秒按 0 补）。 */
    /** 24:00 这类越界钟点进位到次日：RFC 5545 不认 `T240000`。 */
    private fun icsStamp(date: LocalDate, hour: Int, minute: Int): String {
        val d = date.plus(hour / 24, DateTimeUnit.DAY)
        return "${d.year}${formatTwoDigits(d.monthNumber)}${formatTwoDigits(d.dayOfMonth)}" +
            "T${formatTwoDigits(hour % 24)}${formatTwoDigits(minute)}00"
    }

    /**
     * 一条事件的稳定 ID：同一条课（同一课程号 + 课名 + 起始节次）在同一天必然得到同一个串。
     *
     * 只留下「字母/数字/`-._~`」：课名里可能有逗号、分号、括号，直接塞进 UID 会让某些
     * 日历软件在解析那一行时出错。
     */
    private fun stableUid(course: CourseItem, courseDate: LocalDate): String {
        val raw = "${course.courseCode}|${course.courseName}|$courseDate|${course.startSection}"
        return raw.map { if (it.isLetterOrDigit() || it in "-._~") it else '_' }.joinToString("")
    }

    private fun escapeIcs(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n').replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")
}
