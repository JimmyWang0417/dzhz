package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * 考试提醒的时刻和文字，安卓和 iOS 共用：考前三天 9:00、前一晚 20:00、开考前 1 小时。
 *
 * 只有日期没有钟点的没有最后一次；同一天的考试早晚两次合成一条。文字写日期和时刻，远近只说「几天内、几小时内」，
 * 发晚了、看晚了也不会说错。时刻一律是 epoch 毫秒，钟点按北京时间。
 */
object ExamReminderPlan {
    private val MORNING = LocalTime(9, 0)
    private val EVENING = LocalTime(20, 0)

    /** 23 点到 7 点不响。 */
    private val QUIET_FROM = LocalTime(23, 0)
    private val QUIET_UNTIL = LocalTime(7, 0)

    /** 等到早上 7 点就来不及的，提前到头天晚上这一刻。 */
    private val LATE_EVENING = LocalTime(22, 0)
    private const val HOUR_MS = 60 * 60_000L
    private const val HALF_HOUR_MS = 30 * 60_000L
    private const val DAY_MS = 24 * HOUR_MS

    /** 到点了却没发出去，隔这么久再试。 */
    const val RETRY_MS = 15 * 60_000L

    /** 要响的一次。[keys] 是其中每场考试这一次的编号，改期后编号不同，算新的一场。 */
    data class Ring(val date: LocalDate, val at: Long, val keys: Set<String>)

    /**
     * 某一天的考试此刻该显示的那条通知。[due] 是到点还没响过的编号，为空时只更新文字、不响；
     * [until] 是其中最早一场的开考时刻，到时撤掉。
     */
    data class Notice(val date: LocalDate, val message: ReminderMessage, val until: Long, val due: Set<String>)

    private class Exam(val date: LocalDate, val item: ExamItem) {
        private val time = ExamCountdown.startTimeOf(item)
        val start: Long? = time?.let { msOf(date, it) }
        val clock: String? = time?.let { "${it.hour}:${formatTwoDigits(it.minute)}" }
        val name: String = item.courseName.ifEmpty { item.courseCode }

        /** 过了这一刻就不再提醒：开考，没写钟点的是当天结束。 */
        val until: Long = start ?: msOf(date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))

        fun key(days: Int) = "$days|$date|$name" + if (days == 0) "|$clock" else ""
    }

    private fun msOf(date: LocalDate, time: LocalTime): Long = campusEpochMsOf(LocalDateTime(date, time))

    /** 日程页和后台写下的考试表写法不完全一样，先统一，免得同一场被当成两场。 */
    private fun parsed(items: List<ExamItem>): List<Exam> = items.map { ExamCountdown.normalized(it) }.distinct()
        .mapNotNull { item -> ExamCountdown.parseDate(item.examDate)?.let { Exam(it, item) } }
        .filter { it.name.isNotEmpty() }
        .sortedWith(compareBy<Exam> { it.date }.thenBy { it.until })

    /** 全部要响的时刻，按先后。 */
    fun rings(exams: List<ExamItem>): List<Ring> = ringsOf(parsed(exams))

    private fun ringsOf(exams: List<Exam>): List<Ring> = exams.groupBy { it.date }.flatMap { (date, day) ->
        fun early(days: Int, time: LocalTime) =
            Ring(date, msOf(date.minus(days, DateTimeUnit.DAY), time), day.map { it.key(days) }.toSet())
        val last = day.mapNotNull { exam -> exam.start?.let { Ring(date, awake(it - HOUR_MS, it), setOf(exam.key(0))) } }
        (last + early(ReminderRules.EXAM_AHEAD_DAYS, MORNING) + early(1, EVENING))
            .groupBy { it.at }.map { (at, same) -> Ring(date, at, same.flatMap { it.keys }.toSet()) }
    }.sortedBy { it.at }

    private fun isQuiet(time: LocalTime) = time >= QUIET_FROM || time < QUIET_UNTIL

    /** [at] 落在深夜时，开考前半小时赶得上就顺延到早上 7 点，否则提前到头天晚上。 */
    private fun awake(at: Long, start: Long): Long {
        if (!isQuiet(campusDateTimeOf(at).time)) return at
        val morning = quietEnd(at)
        if (morning <= start - HALF_HOUR_MS) return morning
        return msOf(campusDateTimeOf(morning).date.minus(1, DateTimeUnit.DAY), LATE_EVENING)
    }

    /** 深夜 [at] 之后最近的早上 7 点。 */
    private fun quietEnd(at: Long): Long {
        val time = campusDateTimeOf(at)
        return msOf(if (time.time >= QUIET_FROM) time.date.plus(1, DateTimeUnit.DAY) else time.date, QUIET_UNTIL)
    }

    /** 还没开考的每一天各一条。[rung] 是已经响过的编号；深夜不响，留到早上。 */
    fun notices(exams: List<ExamItem>, rung: Set<String>, now: Long): List<Notice> =
        upcoming(exams, now).groupBy { it.date }.map { (date, day) ->
            val shown = shownAt(day, now)
            val due = if (isQuiet(campusDateTimeOf(now).time)) emptySet<String>()
                else ringsOf(day).filter { it.at <= now }.flatMap { it.keys }.toSet() - rung
            Notice(date, messageOf(shown, now), shown.minOf { it.until }, due)
        }

    /** [date] 那天的考试在 [now] 这一刻的文字；都开考了是 null。 */
    fun messageOn(exams: List<ExamItem>, date: LocalDate, now: Long): ReminderMessage? =
        upcoming(exams, now).filter { it.date == date }.takeIf { it.isNotEmpty() }?.let { messageOf(shownAt(it, now), now) }

    /** 任意几场合成一条；都开考了是 null。 */
    fun message(exams: List<ExamItem>, now: Long): ReminderMessage? =
        upcoming(exams, now).takeIf { it.isNotEmpty() }?.let { messageOf(it, now) }

    /** 下次要响、要换成「半小时内」、或者没发出去要再试的时刻。 */
    fun nextAt(exams: List<ExamItem>, rung: Set<String>, now: Long, retryMs: Long = RETRY_MS): Long? {
        val day = upcoming(exams, now)
        val rings = ringsOf(day).filterNot { rung.containsAll(it.keys) }.map {
            when {
                it.at > now -> it.at
                isQuiet(campusDateTimeOf(now).time) -> quietEnd(now)
                else -> now + retryMs
            }
        }
        return (rings + day.mapNotNull { it.start?.minus(HALF_HOUR_MS) }).filter { it > now }.minOrNull()
    }

    /** 旧版每场只提醒一次，[seen] 是提醒过的（见 [ReminderRules.examId]）。到 [now] 为止的早晚两次算响过，不补。 */
    internal fun rungBefore(exams: List<ExamItem>, seen: Set<String>, now: Long): Set<String> {
        if (seen.isEmpty()) return emptySet()
        val reminded = parsed(seen.map { ExamItem(courseName = it.substringBeforeLast('|'), examDate = it.substringAfterLast('|')) })
            .mapTo(HashSet()) { it.date to it.name }
        return ringsOf(parsed(exams).filter { (it.date to it.name) in reminded })
            .filter { it.at <= now }.flatMap { it.keys }.filterNot { it.startsWith("0|") }.toSet()
    }

    /** 编号里的考试日期已经过去，不用再记。 */
    internal fun isPast(key: String, now: Long): Boolean = key.split('|')[1] < campusDateTimeOf(now).date.toString()

    private fun upcoming(exams: List<ExamItem>, now: Long) = parsed(exams).filter { it.until > now }

    /** 一天里有快开考的，只说快开考的。 */
    private fun shownAt(day: List<Exam>, now: Long): List<Exam> =
        day.filter { exam -> exam.start?.let { it - now <= HOUR_MS } == true }.ifEmpty { day }

    private fun messageOf(exams: List<Exam>, now: Long): ReminderMessage {
        val strings = DataStrings.current
        val first = exams.first()
        // 当天也写日期：通知可能隔天才看到
        val title = strings.examReminderTitle(listOfNotNull(L10nFormat.monthDay(first.date), first.clock).joinToString(" "), first.name)
        if (exams.size == 1) {
            return ReminderMessage(ReminderMessage.EXAM, title, detail(L10nFormat.monthDay(first.date), first, now), AppRoute.Schedule)
        }
        val lines = exams.map { detail(listOfNotNull(L10nFormat.monthDay(it.date), it.clock, it.name).joinToString(" "), it, now) }
        return ReminderMessage(ReminderMessage.EXAM, strings.examReminderMultiTitle(title, exams.size), lines.first(), AppRoute.Schedule, lines = lines)
    }

    private fun detail(head: String, exam: Exam, now: Long): String = listOfNotNull(
        head,
        exam.item.location.takeIf { it.isNotEmpty() },
        exam.item.seatNumber.takeIf { it.isNotEmpty() }?.let { DataStrings.current.examReminderSeat(it) },
        within(exam, now),
    ).joinToString(" · ")

    /** 按实际剩余的时间说，超过三天的不说。没写钟点的按当天结束算，只说到天。 */
    private fun within(exam: Exam, now: Long): String? {
        val strings = DataStrings.current
        val left = exam.until - now
        return when {
            exam.start != null && left <= HALF_HOUR_MS -> strings.examReminderWithinHalfHour
            exam.start != null && left <= HOUR_MS -> strings.examReminderWithinHour
            left <= DAY_MS -> strings.examReminderWithinDay
            left <= ReminderRules.EXAM_AHEAD_DAYS * DAY_MS -> strings.examReminderWithinDays(ReminderRules.EXAM_AHEAD_DAYS)
            else -> null
        }
    }
}
