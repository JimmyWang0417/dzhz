package com.xjtu.toolbox.widget.smart

import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.widget.LocalSwipe
import com.xjtu.toolbox.widget.WidgetCourse
import kotlinx.datetime.LocalDate

/**
 * 「下课前还没查到刷卡记录」的判定，纯函数。
 *
 * 宁可不提醒也不误报：只有学校明确答了、今天这段时间里一条刷卡都没有、也没有考勤记录，
 * 并且这门课以前确实是刷卡考勤的，才提醒。其余（没问到、放假、考试、认不准）一律不出声。
 */
object SwipeReminderRules {
    /** 下课前几分钟问学校、提醒。 */
    const val LEAD_MIN = 10

    /** 那一次没问到，下课前几分钟再试最后一次。 */
    const val RETRY_LEAD_MIN = 5

    /** 往回看多少天，认这门课是不是刷卡考勤。 */
    const val EVIDENCE_DAYS = 28

    /** 相邻两节隔得不超过这么久算连着上；午休、晚饭隔开的不算。 */
    private const val MAX_BREAK_MIN = 30

    /** 考试没写结束时间时按两小时算。 */
    private const val EXAM_MIN = 120

    /** 连着上的同一门课，合成一次。 */
    data class Block(
        val date: String,
        val name: String,
        val courseCode: String,
        val startSection: Int,
        val endSection: Int,
        val startMinute: Int,
        val endMinute: Int,
    ) {
        val id: String get() = "$date|$courseCode|$startSection"

        fun covers(minuteOfDay: Int): Boolean =
            minuteOfDay in (startMinute - SmartArbiter.SWIPE_WINDOW_BEFORE_MIN)..endMinute

        /** 该去问的时刻；[retried] = 已经问过一次、没问到。 */
        fun askMinute(retried: Boolean): Int =
            (endMinute - if (retried) RETRY_LEAD_MIN else LEAD_MIN).coerceAtLeast(startMinute)
    }

    enum class Verdict {
        /** 刷上了（无效的刷卡也算，那就不能说「没查到」）。 */
        SWIPED,

        /** 今天这几节已经有考勤记录：正常、迟到、请假、老师补录，都轮不到提醒。 */
        RECORDED,

        /** 看不出这门课是刷卡考勤的。 */
        NOT_TRACKED,

        /** 没问到，或者返回的东西认不准。 */
        UNKNOWN,

        /** 已经下课。 */
        TOO_LATE,

        REMIND,
    }

    /**
     * [date] 那天要看的课。放假、学期外、没有开学日期、没同步过课表的都是空；自建日程不算；
     * 和考试撞上的跳过（当天有考试但没写时间的，整天跳过）。
     */
    fun blocksOn(agenda: TermAgenda, date: LocalDate, exams: List<WidgetCourse>): List<Block> {
        // 算不出周次时 coursesOn 会给出同星期的全部课，那是给界面看的，这里不能用
        if (!agenda.synced || agenda.weekOf(date) == null) return emptyList()
        val summer = XjtuTime.isSummerTime(date.month.ordinal + 1)
        return agenda.coursesOn(date)
            .filter { !it.isUserCreated && !it.isExam && it.courseCode.isNotBlank() && it.startSection > 0 && it.endSection >= it.startSection }
            .distinctBy { Triple(it.courseCode, it.startSection, it.endSection) }
            .groupBy { it.courseCode }.values
            .flatMap { merge(it, date, summer) }
            .filter { block -> exams.none { it.clashes(block) } }
            .sortedBy { it.endMinute }
    }

    /** 这份假期表管不管得到 [date]：刷新失败时会退回旧缓存，里面可能还没有新一年的，那就分不清今天放不放假。 */
    fun coversYear(holidays: Set<LocalDate>, date: LocalDate): Boolean = holidays.any { it.year == date.year }

    private fun merge(courses: List<CourseItem>, date: LocalDate, summer: Boolean): List<Block> {
        val out = mutableListOf<Block>()
        courses.sortedBy { it.startSection }.forEach { course ->
            val (start, end) = course.clockMinutes(summer)
            val last = out.lastOrNull()
            if (last != null && start - last.endMinute <= MAX_BREAK_MIN) {
                out[out.lastIndex] = last.copy(
                    endSection = maxOf(last.endSection, course.endSection), endMinute = maxOf(last.endMinute, end),
                )
            } else {
                out += Block(date.toString(), course.courseName, course.courseCode, course.startSection, course.endSection, start, end)
            }
        }
        return out
    }

    private fun WidgetCourse.clashes(block: Block): Boolean {
        if (!isExam) return false
        if (startMinute >= CourseItem.MINUTES_PER_DAY) return true
        val examEnd = if (endMinute > startMinute) endMinute else startMinute + EXAM_MIN
        return startMinute < block.endMinute && examEnd > block.startMinute
    }

    /** 学校答了之后怎么办。[streams]、[records] 是最近 [EVIDENCE_DAYS] 天的刷卡流水和考勤记录（含今天）；null = 没问到。 */
    fun judge(
        block: Block,
        nowMinute: Int,
        streams: List<AttendanceStream>?,
        records: List<AttendanceWaterRecord>?,
    ): Verdict {
        if (nowMinute >= block.endMinute) return Verdict.TOO_LATE
        if (streams == null) return Verdict.UNKNOWN
        val swipes = streams.mapNotNull { row ->
            // 今天的（或连日期都没有的）认不出时刻，就不能说没刷；以前的认不出只是少一条参考
            swipeAt(row) ?: if (row.collectTime.trim().take(10).let { isDay(it) && it < block.date }) null else return Verdict.UNKNOWN
        }
        if (swipes.any { (day, minute) -> day == block.date && block.covers(minute) }) return Verdict.SWIPED
        if (records == null) return Verdict.UNKNOWN
        // 不认是哪门课：同一时间的记录已经写下来了，再说「没查到」就可能是错的
        if (records.any { it.date.take(10) == block.date && it.startTime <= block.endSection && maxOf(it.endTime, it.startTime) >= block.startSection }) {
            return Verdict.RECORDED
        }
        return if (records.any { it.swipedFor(block, swipes) }) Verdict.REMIND else Verdict.NOT_TRACKED
    }

    /** 「2026-12-24 14:05:00」→（日期，第几分钟）；认不出为 null。 */
    private fun swipeAt(stream: AttendanceStream): Pair<String, Int>? {
        val day = stream.collectTime.trim().take(10)
        if (!isDay(day)) return null
        return LocalSwipe.minuteOfDay(stream.collectTime.trim().replace('T', ' '))?.let { day to it }
    }

    private fun isDay(text: String) = runCatching { LocalDate.parse(text) }.isSuccess

    /** 这条是同一门课以前的到课记录，而且当时有对得上的刷卡：说明它靠刷卡考勤。 */
    private fun AttendanceWaterRecord.swipedFor(block: Block, swipes: List<Pair<String, Int>>): Boolean {
        val day = date.take(10)
        if (day >= block.date || courseCode.trim() != block.courseCode.trim()) return false
        if (status != WaterType.NORMAL && status != WaterType.LATE) return false
        val month = runCatching { LocalDate.parse(day) }.getOrNull()?.let { it.month.ordinal + 1 } ?: return false
        val summer = XjtuTime.isSummerTime(month)
        val start = XjtuTime.getClassTime(startTime, summer)?.start ?: return false
        val end = (XjtuTime.getClassTime(endTime, summer) ?: XjtuTime.getClassTime(startTime, summer))?.end ?: return false
        val window = (start.hour * 60 + start.minute - SmartArbiter.SWIPE_WINDOW_BEFORE_MIN)..(end.hour * 60 + end.minute)
        return swipes.any { (d, minute) -> d == day && minute in window }
    }

    /** 通知的标题和正文。 */
    fun text(block: Block): Pair<String, String> =
        NavigationStrings.current.swipeReminderTitle(block.name) to NavigationStrings.current.swipeReminderBody(minuteOfDayText(block.endMinute))
}
